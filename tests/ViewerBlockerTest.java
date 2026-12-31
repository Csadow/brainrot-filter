package io.github.csadow.brainrotfilter;

public final class ViewerBlockerTest {
    private static final String YT = ProbePolicy.YOUTUBE;
    private static final ProbePolicy.Surface SHORTS = ProbePolicy.Surface.SHORTS;

    public static void main(String[] args) {
        ViewerBlocker blocker = new ViewerBlocker();
        expect(false, blocker.observe(0, YT, 7, SHORTS), "off by default");
        blocker.setEnabled(true);
        expect(false, blocker.observe(0, YT, 7, ProbePolicy.Surface.ORDINARY), "ordinary video");
        expect(false, blocker.observe(0, YT, 7, null), "unknown tree");
        expect(true, blocker.observe(0, YT, 7, SHORTS), "first viewer");
        expect(false, blocker.observe(200, YT, 7, SHORTS), "repeated events");
        expect(false, blocker.observe(2_000, YT, 7, SHORTS), "no time-based retry on same viewer");
        blocker.observe(2_100, YT, 7, null);
        expect(false, blocker.observe(2_700, YT, 7, SHORTS), "unknown does not rearm");
        blocker.observe(2_800, YT, 7, ProbePolicy.Surface.ORDINARY);
        expect(false, blocker.observe(3_400, YT, 7, SHORTS), "brief non-match does not rearm");
        expect(false, blocker.observe(3_500, YT, 7, ProbePolicy.Surface.ORDINARY), "left viewer");
        expect(false, blocker.observe(4_100, YT, 7, ProbePolicy.Surface.ORDINARY), "stable ordinary content");
        expect(true, blocker.observe(4_200, YT, 7, SHORTS), "same-window re-entry");
        expect(false, blocker.observe(4_300, ProbePolicy.INSTAGRAM, 8, ProbePolicy.Surface.REELS), "global debounce");
        expect(true, blocker.observe(5_100, ProbePolicy.INSTAGRAM, 8, ProbePolicy.Surface.REELS), "other app viewer");
        expect(false, blocker.observe(6_000, YT, 7, SHORTS), "other app doesn't clear latch");
        expect(true, blocker.observe(6_100, YT, 9, SHORTS), "new window entry");
        expect(false, blocker.observe(7_000, YT, 0, SHORTS), "invalid window");
        expect(false, blocker.observe(7_100, YT, 11, ProbePolicy.Surface.ORDINARY), "another app window with no match");
        expect(false, blocker.observe(8_000, YT, 9, SHORTS), "dialog/window round trip cannot rearm viewer");
        reentersSameWindowDespiteInconclusiveReads();
        cannotCombineOrdinaryEvidenceAcrossHardInterruptionsOrLongGaps();
        verifyPause();
        expect(true, ViewerBlocker.canUseScan(1_000, 0, 2, 2, true), "fresh matching window");
        expect(false, ViewerBlocker.canUseScan(1_001, 0, 2, 2, true), "expired scan");
        expect(false, ViewerBlocker.canUseScan(200, 0, 2, 3, true), "invalidated by window change");
        expect(false, ViewerBlocker.canUseScan(200, 0, 2, 2, false), "active window no longer matches");
        System.out.println("Viewer blocking and pause checks passed.");
    }

    private static void reentersSameWindowDespiteInconclusiveReads() {
        ViewerBlocker blocker = new ViewerBlocker();
        blocker.setEnabled(true);
        for (int attempt = 1; attempt <= 12; attempt++) {
            long now = 3_000L * attempt;
            expect(true, blocker.observe(now, YT, 7, SHORTS), "viewer entry " + attempt);
            expect(false, blocker.observe(now + 850, YT, 7, SHORTS), "one Back per viewer");
            expect(false, blocker.observe(now + 1_000, YT, 7, ProbePolicy.Surface.ORDINARY), "first complete ordinary scan");
            if (attempt >= 3) {
                expect(false, blocker.observe(now + 1_300, YT, 7, null), "unavailable root");
            }
            expect(false, blocker.observe(now + 1_600, YT, 7, ProbePolicy.Surface.ORDINARY), "second complete ordinary scan");
        }
    }

    private static void cannotCombineOrdinaryEvidenceAcrossHardInterruptionsOrLongGaps() {
        ViewerBlocker blocker = new ViewerBlocker();
        blocker.setEnabled(true);
        expect(true, blocker.observe(0, YT, 7, SHORTS), "initial entry");
        blocker.observe(1_000, YT, 7, ProbePolicy.Surface.ORDINARY);
        blocker.observe(1_499, YT, 7, ProbePolicy.Surface.ORDINARY);
        expect(false, blocker.observe(1_500, YT, 7, SHORTS), "reads too close cannot rearm");
        blocker.observe(2_000, YT, 7, ProbePolicy.Surface.ORDINARY);
        blocker.observe(3_501, YT, 7, ProbePolicy.Surface.ORDINARY);
        expect(false, blocker.observe(3_502, YT, 7, SHORTS), "expired evidence cannot rearm");
        blocker.observe(4_000, YT, 7, ProbePolicy.Surface.ORDINARY);
        blocker.interrupted();
        blocker.observe(4_600, YT, 7, ProbePolicy.Surface.ORDINARY);
        expect(false, blocker.observe(4_700, YT, 7, SHORTS), "hard interruption drops departure evidence");
    }

    private static void verifyPause() {
        ViewerBlocker blocker = new ViewerBlocker();
        expect(false, blocker.requestPause(0), "disabled cannot request pause");
        blocker.setEnabled(true);
        expect(true, blocker.requestPause(100), "request accepted");
        expect(false, blocker.requestPause(200), "repeated request cannot extend pause");
        expect(true, blocker.observe(30_099, YT, 7, SHORTS), "still blocks just before delay");
        expect(false, blocker.observe(30_100, YT, 8, SHORTS), "starts pause at 30 seconds");
        expect(false, blocker.observe(330_099, YT, 8, SHORTS), "still paused just before expiry");
        expect(true, blocker.observe(330_100, YT, 8, SHORTS), "resumes at five minutes");
        expect(true, blocker.requestPause(340_000), "can request another pause");
        blocker.cancelPause();
        expect(true, blocker.observe(370_000, YT, 9, SHORTS), "cancelling request keeps blocking");
        expect(true, blocker.requestPause(380_000), "request before disable");
        blocker.setEnabled(false);
        blocker.setEnabled(true);
        expect(true, blocker.observe(410_000, YT, 10, SHORTS), "disable clears timers");
    }

    private static void expect(boolean expected, boolean actual, String label) {
        if (expected != actual) throw new AssertionError(label + ": " + actual);
    }
}