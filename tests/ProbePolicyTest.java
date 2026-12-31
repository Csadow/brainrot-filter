package io.github.csadow.brainrotfilter;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

public final class ProbePolicyTest {
    private static final String YT = "com.google.android.youtube";
    private static final String IG = "com.instagram.android";

    private record Node(String owner, String id, boolean visible, Node... children)
            implements ProbePolicy.Node {
        public String bounds() { return "[0,0,20,40]"; }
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
        Node reels = new Node(IG, IG + ":id/clips_viewer_view_pager", true,
                new Node(IG, null, true,
                        new Node(IG, IG + ":id/clips_viewer_video_layout", true)),
                new Node(IG, IG + ":id/clips_tab", true));
        ProbePolicy.Result reelSample = ProbePolicy.inspect(IG, reels, 20, cancelled);
        List<String> expectedRows = List.of("0 -1 clips_viewer_view_pager [0,0,20,40]",
                "1 0 - [0,0,20,40]", "2 1 clips_viewer_video_layout [0,0,20,40]",
                "3 0 clips_tab [0,0,20,40]");
        if (!reelSample.rows().equals(expectedRows)) throw new AssertionError(reelSample.rows());
        if (!reelSample.viewer().equals("Instagram Reels")) throw new AssertionError(reelSample.viewer());
        Node feed = new Node(IG, IG + ":id/feed_tab", true,
                new Node(IG, IG + ":id/clips_tab", true),
                new Node(IG, IG + ":id/video_container", true),
                new Node(YT, IG + ":id/clips_viewer_view_pager", true),
                new Node(IG, IG + ":id/clips_viewer_video_layout", false));
        ProbePolicy.Result feedSample = ProbePolicy.inspect(IG, feed, 20, cancelled);
        if (!feedSample.viewer().isEmpty() || feedSample.rows().size() != 3) {
            throw new AssertionError(feedSample.rows());
        }
        Node shorts = new Node(YT, YT + ":id/reel_recycler", true,
                new Node(YT, YT + ":id/reel_player_page_container", true),
                new Node(YT, YT + ":id/reel_time_bar", true));
        if (!ProbePolicy.inspect(YT, shorts, 20, cancelled).viewer().equals("YouTube Shorts")) {
            throw new AssertionError("Shorts viewer not recognized");
        }
        if (!ProbePolicy.inspect(YT, shorts, 2, cancelled).viewer().isEmpty()) {
            throw new AssertionError("Truncated sample must not match");
        }
        Node watch = new Node(YT, YT + ":id/watch_panel", true,
                new Node(YT, YT + ":id/watch_while_time_bar_view", true));
        if (!ProbePolicy.inspect(YT, watch, 20, cancelled).viewer().isEmpty()) {
            throw new AssertionError("Regular video must not match");
        }
        ProbePolicy.Node viewerWithoutBounds = new ProbePolicy.Node() {
            public String owner() { return YT; }
            public String id() { return YT + ":id/reel_recycler"; }
            public String bounds() { throw new AssertionError("Live scan read bounds"); }
            public boolean visible() { return true; }
            public int childCount() { return 1; }
            public ProbePolicy.Node childAt(int index) { return shorts.children()[0]; }
        };
        if (ProbePolicy.classify(YT, viewerWithoutBounds, 20, cancelled) != ProbePolicy.Surface.SHORTS
                || ProbePolicy.classify(IG, reels, 20, cancelled) != ProbePolicy.Surface.REELS
                || ProbePolicy.classify(YT, watch, 20, cancelled) != ProbePolicy.Surface.ORDINARY
                || ProbePolicy.classify(IG, feed, 20, cancelled) != ProbePolicy.Surface.ORDINARY
                || ProbePolicy.classify(IG, shorts, 20, cancelled) != null
                || ProbePolicy.classify(YT, shorts, 2, cancelled) != ProbePolicy.Surface.PARTIAL_VIEWER
                || ProbePolicy.classify(YT, new Node(YT, null, true, (Node) null), 20, cancelled) != null
                || ProbePolicy.classify(YT, shorts, 20, new AtomicBoolean(true)) != null) {
            throw new AssertionError("Live classifier did not distinguish confirmed, ordinary, and unknown");
        }
        ProbePolicy.Node staleSignal = new ProbePolicy.Node() {
            public String owner() { return YT; }
            public String id() { return YT + ":id/reel_recycler"; }
            public boolean visible() { return true; }
            public boolean refresh() { return false; }
            public int childCount() { return 1; }
            public ProbePolicy.Node childAt(int index) { return shorts.children()[0]; }
        };
        if (ProbePolicy.classify(YT, staleSignal, 20, cancelled) != ProbePolicy.Surface.PARTIAL_VIEWER) {
            throw new AssertionError("Stale evidence must fail open");
        }
        ViewerBlocker blocker = new ViewerBlocker();
        blocker.setEnabled(true);
        if (!blocker.observe(0, YT, 7, ProbePolicy.classify(YT, shorts, 20, cancelled))) {
            throw new AssertionError("Expected initial Back");
        }
        Node partial = new Node(YT, YT + ":id/reel_recycler", true);
        blocker.observe(1_000, YT, 7, ProbePolicy.classify(YT, watch, 20, cancelled));
        if (blocker.observe(1_500, YT, 7, ProbePolicy.classify(YT, partial, 20, cancelled))
                || blocker.observe(2_000, YT, 7, ProbePolicy.classify(YT, shorts, 20, cancelled))) {
            throw new AssertionError("A partial viewer must neither trigger Back nor rearm it");
        }
        System.out.println("Probe policy and live classifier checks passed.");
    }
}