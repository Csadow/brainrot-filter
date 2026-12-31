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
    private static final Rule SHORTS = new Rule(YOUTUBE, "YouTube Shorts", "reel_recycler",
            "reel_player_page_container");
    private static final Rule REELS = new Rule(INSTAGRAM, "Instagram Reels", "clips_viewer_view_pager",
            "clips_viewer_video_layout");
    private static final Result NOT_INSPECTED = new Result(false, false, Collections.emptyList(),
            Collections.emptyList(), "");

    interface Node {
        String owner();
        String id();
        boolean visible();
        default boolean refresh() { return true; }
        default String bounds() { return "-"; }
        int childCount();
        Node childAt(int index);
    }

    static final class Result {
        private final boolean inspected;
        private final boolean truncated;
        private final List<String> ids;
        private final List<String> rows;
        private final String viewer;

        Result(boolean inspected, boolean truncated, List<String> ids, List<String> rows,
               String viewer) {
            this.inspected = inspected;
            this.truncated = truncated;
            this.ids = Collections.unmodifiableList(new ArrayList<>(ids));
            this.rows = Collections.unmodifiableList(new ArrayList<>(rows));
            this.viewer = viewer;
        }

        boolean inspected() { return inspected; }
        boolean truncated() { return truncated; }
        List<String> ids() { return ids; }
        List<String> rows() { return rows; }
        String viewer() { return viewer; }
    }

    private static final class Frame {
        final Node node;
        final int count;
        final int row;
        int next;
        Frame(Node node, int row) {
            this.node = node;
            this.row = row;
            count = node.childCount();
        }
    }

    private ProbePolicy() {}

    private static final class Rule {
        final String label;
        final String first;
        final String second;

        Rule(String target, String label, String first, String second) {
            this.label = label;
            this.first = target + ":id/" + first;
            this.second = target + ":id/" + second;
        }
    }

    static boolean supports(String target) { return YOUTUBE.equals(target) || INSTAGRAM.equals(target); }

    static Result inspect(String target, Node root, int budget, AtomicBoolean cancelled) {
        return inspect(target, root, budget, cancelled, true);
    }

    // Live checks do not collect diagnostic IDs, bounds, or rows. null means fail open.
    static String classify(String target, Node root, int budget, AtomicBoolean cancelled) {
        Result scan = inspect(target, root, budget, cancelled, false);
        return scan.inspected() && !scan.truncated() ? scan.viewer() : null;
    }

    private static Result inspect(String target, Node root, int budget, AtomicBoolean cancelled,
                                  boolean diagnostic) {
        if (cancelled.get() || !supports(target) || root == null
                || !target.equals(root.owner()) || !root.visible() || budget < 1) {
            return NOT_INSPECTED;
        }
        String prefix = target + ":id/";
        Rule rule = YOUTUBE.equals(target) ? SHORTS : REELS;
        Node first = null;
        Node second = null;
        TreeSet<String> ids = new TreeSet<>();
        List<String> rows = new ArrayList<>();
        Deque<Frame> stack = new ArrayDeque<>();
        Node current = root;
        int count = 1;
        while (!cancelled.get()) {
            if (current == null && !diagnostic) return NOT_INSPECTED;
            if (current != null && target.equals(current.owner()) && current.visible()) {
                String id = current.id();
                if (rule.first.equals(id)) first = current;
                if (rule.second.equals(id)) second = current;
                int row = -1;
                if (diagnostic) {
                    String name = "-";
                    if (id != null && id.startsWith(prefix)
                            && id.length() <= prefix.length() + 128
                            && ID_NAME.matcher(id.substring(prefix.length())).matches()) {
                        ids.add(id);
                        name = id.substring(prefix.length());
                    }
                    row = rows.size();
                    int parent = stack.isEmpty() ? -1 : stack.peek().row;
                    rows.add(row + " " + parent + " " + name + " " + current.bounds());
                }
                stack.push(new Frame(current, row));
            }
            while (!stack.isEmpty() && stack.peek().next >= stack.peek().count) {
                stack.pop();
            }
            if (stack.isEmpty() || count >= budget) {
                if (cancelled.get()) break;
                boolean truncated = !stack.isEmpty();
                boolean matched = !truncated && first != null && second != null;
                if (matched && !diagnostic && (!confirm(first, target, rule.first, cancelled)
                        || !confirm(second, target, rule.second, cancelled))) return NOT_INSPECTED;
                return new Result(true, truncated, new ArrayList<>(ids), rows,
                        matched ? rule.label : "");
            }
            Frame parent = stack.peek();
            if (cancelled.get()) break;
            current = parent.node.childAt(parent.next++);
            count++;
        }
        return NOT_INSPECTED;
    }

    private static boolean confirm(Node node, String target, String id, AtomicBoolean cancelled) {
        return !cancelled.get() && node.refresh() && target.equals(node.owner())
                && node.visible() && id.equals(node.id()) && !cancelled.get();
    }
}
