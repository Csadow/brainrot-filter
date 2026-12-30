package io.github.csadow.brainrotfilter;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

final class ProbePolicy {
    static final String YOUTUBE = "com.google.android.youtube";
    static final String INSTAGRAM = "com.instagram.android";
    private static final Pattern ID_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,127}");
    private static final Result NOT_INSPECTED = new Result(false, false, Collections.emptyList());

    interface Node {
        String owner();
        String id();
        boolean visible();
        int childCount();
        Node childAt(int index);
    }

    static final class Result {
        private final boolean inspected;
        private final boolean truncated;
        private final List<String> ids;

        Result(boolean inspected, boolean truncated, List<String> ids) {
            this.inspected = inspected;
            this.truncated = truncated;
            this.ids = Collections.unmodifiableList(new ArrayList<>(ids));
        }

        boolean inspected() { return inspected; }
        boolean truncated() { return truncated; }
        List<String> ids() { return ids; }
    }

    private static final class Frame {
        final Node node;
        final int count;
        int next;
        Frame(Node node) {
            this.node = node;
            count = node.childCount();
        }
    }

    private ProbePolicy() {}

    static Result inspect(String target, Node root, int budget, AtomicBoolean cancelled) {
        if (cancelled.get() || !(YOUTUBE.equals(target) || INSTAGRAM.equals(target)) || root == null
                || !target.equals(root.owner()) || !root.visible() || budget < 1) {
            return NOT_INSPECTED;
        }
        String prefix = target + ":id/";
        TreeSet<String> ids = new TreeSet<>();
        Deque<Frame> stack = new ArrayDeque<>();
        Node current = root;
        int count = 1;
        while (!cancelled.get()) {
            if (current != null && target.equals(current.owner()) && current.visible()) {
                String id = current.id();
                if (id != null && id.startsWith(prefix)
                        && id.length() <= prefix.length() + 128
                        && ID_NAME.matcher(id.substring(prefix.length())).matches()) {
                    ids.add(id);
                }
                stack.push(new Frame(current));
            }
            while (!stack.isEmpty() && stack.peek().next >= stack.peek().count) {
                stack.pop();
            }
            if (stack.isEmpty() || count >= budget) {
                return new Result(true, !stack.isEmpty(), new ArrayList<>(ids));
            }
            Frame parent = stack.peek();
            if (cancelled.get()) break;
            current = parent.node.childAt(parent.next++);
            count++;
        }
        return NOT_INSPECTED;
    }
}
