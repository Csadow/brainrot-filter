package io.github.csadow.brainrotfilter;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

public final class ProbePolicyTest {
    private static final String YT = "com.google.android.youtube";
    private static final String IG = "com.instagram.android";

    private record Node(String owner, String id, boolean visible, Node... children)
            implements ProbePolicy.Node {
        public int childCount() { return children.length; }
        public Node childAt(int index) { return children[index]; }
    }

    private static void expect(ProbePolicy.Result result, boolean inspected, boolean truncated,
                               String... ids) {
        if (result.inspected() != inspected || result.truncated() != truncated
                || !result.ids().equals(List.of(ids))) {
            throw new AssertionError(result);
        }
    }

    private static void stopsRequestingChildrenAfterCancellation() {
        AtomicBoolean cancelled = new AtomicBoolean();
        int[] requests = {0};
        ProbePolicy.Node root = new ProbePolicy.Node() {
            public String owner() { return YT; }
            public String id() { return YT + ":id/root"; }
            public boolean visible() { return true; }
            public int childCount() { return 2; }
            public ProbePolicy.Node childAt(int index) {
                requests[0]++;
                cancelled.set(true);  // Simulate Clear while this request is in flight.
                return new Node(YT, YT + ":id/child", true);
            }
        };
        ProbePolicy.Result result = ProbePolicy.inspect(YT, root, 20, cancelled);
        if (requests[0] != 1) {
            throw new AssertionError("Expected one child request total, got " + requests[0]);
        }
        expect(result, false, false);
    }

    public static void main(String[] args) {
        Node tree = new Node(YT, YT + ":id/z", true,
                new Node(YT, YT + ":id/a", true),
                new Node(YT, YT + ":id/z", true),
                new Node(YT, YT + ":id/bad value", true),
                new Node(YT, IG + ":id/not_owned", true),
                new Node(IG, YT + ":id/foreign_node", true),
                new Node(YT, YT + ":id/hidden", false,
                        new Node(YT, YT + ":id/hidden_descendant", true)));
        AtomicBoolean cancelled = new AtomicBoolean();
        expect(ProbePolicy.inspect(YT, tree, 20, cancelled), true, false, YT + ":id/a", YT + ":id/z");
        expect(ProbePolicy.inspect(IG, tree, 20, cancelled), false, false);
        expect(ProbePolicy.inspect("other", new Node("other", "other:id/value", true), 20, cancelled),
                false, false);
        expect(ProbePolicy.inspect(YT, null, 20, cancelled), false, false);
        expect(ProbePolicy.inspect(YT, tree, 1, cancelled), true, true, YT + ":id/z");
        expect(ProbePolicy.inspect(YT, new Node(YT, null, true), 1, cancelled), true, false);
        expect(ProbePolicy.inspect(YT, new Node(YT, null, true, (Node) null), 2, cancelled),
                true, false);
        expect(ProbePolicy.inspect(IG, new Node(IG, IG + ":id/reel", true), 1, cancelled),
                true, false, IG + ":id/reel");
        stopsRequestingChildrenAfterCancellation();
        System.out.println("9 probe policy cases passed.");
    }
}
