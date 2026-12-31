package io.github.csadow.brainrotfilter;

import android.accessibilityservice.AccessibilityService;
import android.os.Handler;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.List;

public final class ProbeServiceScanTest {
    private static final String YOUTUBE = ProbePolicy.YOUTUBE;
    private static final int WINDOW = 7;
    private static final AccessibilityWindowInfo FOCUSED = new AccessibilityWindowInfo(
            WINDOW, AccessibilityWindowInfo.TYPE_APPLICATION, true, true);
    private static final AccessibilityNodeInfo VIEWER = node("reel_recycler",
            node("reel_player_page_container"));
    private static final AccessibilityNodeInfo ORDINARY = node("watch_panel", node("watch_while_time_bar_view"));

    public static void main(String[] args) throws InterruptedException {
        SystemClock.now = 10_000;
        ProbeService service = new ProbeService();
        service.onServiceConnected();
        try {
            ProbeService.toggleBlocking();
            AccessibilityService.windows = List.of(FOCUSED);
            if (args.length == 0) {
                checksBeforeFirstBack(service);
                repeatedViewerEntries(service);
                rejectedBackIsNotRepeated(service);
            }
            if (args.length == 0 || "late".equals(args[0])) rapidReentry(service, YOUTUBE, 21, false);
            if (args.length == 0 || "early".equals(args[0])) {
                rapidReentry(service, ProbePolicy.INSTAGRAM, 22, true);
            }
            if (args.length == 0 || "stale".equals(args[0])) viewerClosesBeforeConfirmationApplies(service);
            if (args.length == 0 || "mixed".equals(args[0])) mixedWindowFloodDoesNotDebounce(service);
            if (args.length == 0 || "burst".equals(args[0])) sixRapidEntries(service);
            if (args.length == 0 || "distinct".equals(args[0])) distinctWindowMissDuringCooldown(service);
            System.out.println("Live service scan checks passed.");
        } finally {
            service.onDestroy();
        }
    }

    private static void distinctWindowMissDuringCooldown(ProbeService service) throws InterruptedException {
        int startingBacks = AccessibilityService.backCalls;
        int oldWindow = 26;
        int newWindow = 27;
        SystemClock.now += 3_000;
        AccessibilityService.windows = List.of(new AccessibilityWindowInfo(
                oldWindow, AccessibilityWindowInfo.TYPE_APPLICATION, true, true));
        AccessibilityService.root = node(YOUTUBE, oldWindow, "reel_recycler",
                node(YOUTUBE, oldWindow, "reel_player_page_container"));
        emit(service, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, YOUTUBE, oldWindow);
        scanBy(SystemClock.now + 100, "initial viewer before window switch");
        long back = SystemClock.now;
        AccessibilityService.windows = List.of(new AccessibilityWindowInfo(
                newWindow, AccessibilityWindowInfo.TYPE_APPLICATION, true, true));
        AccessibilityNodeInfo viewer = node(YOUTUBE, newWindow, "reel_recycler",
                node(YOUTUBE, newWindow, "reel_player_page_container"));
        AccessibilityService.root = viewer;
        emit(service, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, YOUTUBE, newWindow);
        scanBy(back + 250, "new window confirmed in cooldown");
        backCount(startingBacks + 1, "no Back in new window during cooldown");
        AccessibilityService.root = null;
        scanBy(back + 800, "unavailable follow-up for distinct window");
        AccessibilityService.root = viewer;
        scanBy(back + 1_300, "retry missed distinct window without new events");
        backCount(startingBacks + 2, "new foreground window blocked once after retry");
    }

    private static void sixRapidEntries(ProbeService service) throws InterruptedException {
        int startingBacks = AccessibilityService.backCalls;
        int window = 25;
        AccessibilityService.windows = List.of(new AccessibilityWindowInfo(
                window, AccessibilityWindowInfo.TYPE_APPLICATION, true, true));
        SystemClock.now += 3_000;
        for (int attempt = 1; attempt <= 6; attempt++) {
            AccessibilityService.root = node(YOUTUBE, window, "reel_recycler",
                    node(YOUTUBE, window, "reel_player_page_container"));
            emit(service, AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED, YOUTUBE, window);
            if (attempt == 1) {
                scanBy(SystemClock.now + 100, "first viewer in repeated burst");
            } else {
                scanBy(SystemClock.now + 250, "reopened viewer in repeated burst");
                scanBy(SystemClock.now + 250, "confirmation before cooldown ends");
                backCount(startingBacks + attempt - 1, "cooldown still applies in repeated burst");
                scanBy(SystemClock.now + 250, "confirmation after cooldown ends");
            }
            backCount(startingBacks + attempt, "one Back per rapid entry");
            AccessibilityService.root = node(YOUTUBE, window, "control_screen");
            scanBy(SystemClock.now + 250, "brief ordinary screen in repeated burst");
        }
        long stop = SystemClock.now + 2_500;
        while (Handler.runNextBefore(stop)) Handler.applyWorkerResult();
        if (Handler.runNextBefore(stop + 2_000)) throw new AssertionError("Unbounded burst rechecks");
        backCount(startingBacks + 6, "nothing repeats after repeated burst");
    }

    private static void mixedWindowFloodDoesNotDebounce(ProbeService service) throws InterruptedException {
        int startingBacks = AccessibilityService.backCalls;
        int window = 24;
        AccessibilityService.windows = List.of(new AccessibilityWindowInfo(
                window, AccessibilityWindowInfo.TYPE_APPLICATION, true, true));
        AccessibilityService.root = node(YOUTUBE, window, "reel_recycler",
                node(YOUTUBE, window, "reel_player_page_container"));
        long start = SystemClock.now + 3_000;
        SystemClock.now = start;
        emit(service, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, YOUTUBE, window);
        for (int i = 0; i < 8; i++) {
            SystemClock.now += 10;
            emit(service, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, YOUTUBE,
                    i % 2 == 0 ? window + 1 : window);
        }
        scanBy(start + 100, "queued read keeps its deadline during mixed-window events");
        backCount(startingBacks + 1, "only the fresh, focused viewer triggers Back");
    }

    private static void viewerClosesBeforeConfirmationApplies(ProbeService service) throws InterruptedException {
        int startingBacks = AccessibilityService.backCalls;
        int window = 23;
        String container = "reel_recycler";
        String player = "reel_player_page_container";
        boolean[] open = {true};
        AccessibilityNodeInfo ordinary = node(YOUTUBE, window, "control_screen");
        AccessibilityNodeInfo first = node(YOUTUBE, window, container, node(YOUTUBE, window, player));
        AccessibilityNodeInfo reopened = new AccessibilityNodeInfo(window, YOUTUBE,
                YOUTUBE + ":id/" + container, 10_000, () -> open[0], node(YOUTUBE, window, player));
        AccessibilityService.windows = List.of(new AccessibilityWindowInfo(
                window, AccessibilityWindowInfo.TYPE_APPLICATION, true, true));
        SystemClock.now += 3_000;
        AccessibilityService.root = first;
        emit(service, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, YOUTUBE, window);
        scanBy(SystemClock.now + 100, "initial viewer before close race");
        backCount(startingBacks + 1, "initial viewer before close race");
        long back = SystemClock.now;
        while (Handler.runNextBefore(back + 2_000)) Handler.applyWorkerResult();
        AccessibilityService.root = ordinary;
        emit(service, AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED, YOUTUBE, window);
        scanBy(SystemClock.now + 250, "brief departure before close race");
        AccessibilityService.root = reopened;
        emit(service, AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED, YOUTUBE, window);
        scanBy(SystemClock.now + 250, "reopened viewer before close race");
        requireScanBy(SystemClock.now + 250, "confirmation before close race");
        Runnable confirmation = Handler.takeWorkerResult();
        open[0] = false;
        AccessibilityService.root = ordinary; // Same focused app/window, event not delivered yet.
        confirmation.run();
        backCount(startingBacks + 1, "do not Back out of ordinary screen after viewer closes");
        long stop = SystemClock.now + 2_000;
        while (Handler.runNextBefore(stop)) Handler.applyWorkerResult();
    }

    private static void rapidReentry(ProbeService service, String target, int window,
                                     boolean duringCooldown) throws InterruptedException {
        int initialBacks = AccessibilityService.backCalls;
        String container = duringCooldown ? "clips_viewer_view_pager" : "reel_recycler";
        String player = duringCooldown ? "clips_viewer_video_layout" : "reel_player_page_container";
        AccessibilityNodeInfo first = node(target, window, container, node(target, window, player));
        AccessibilityNodeInfo reopened = node(target, window, container, node(target, window, player));
        AccessibilityNodeInfo ordinary = node(target, window, "control_screen");
        AccessibilityService.acceptBack = true;
        AccessibilityService.windows = List.of(new AccessibilityWindowInfo(
                window, AccessibilityWindowInfo.TYPE_APPLICATION, true, true));
        AccessibilityService.root = first;
        SystemClock.now += 3_000;
        emit(service, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, target, window);
        scanBy(SystemClock.now + 100, "initial burst viewer");
        long back = SystemClock.now;
        backCount(initialBacks + 1, "initial burst viewer");

        if (!duringCooldown) {
            while (Handler.runNextBefore(back + 2_000)) Handler.applyWorkerResult();
            SystemClock.now = back + 2_100; // Isolate the retry from post-Back polling.
        }
        AccessibilityService.root = ordinary;
        emit(service, AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED, target, window);
        scanBy(SystemClock.now + 250, "only complete ordinary scan between entries");
        long departure = SystemClock.now;
        AccessibilityService.root = reopened;
        emit(service, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, target, window);
        scanBy(departure + 250, "first reopened viewer scan");
        long seen = SystemClock.now;
        backCount(initialBacks + 1, "one brief departure does not justify immediate Back");

        // First follow-up misses; the next tree is invalidated in flight by a state event.
        AccessibilityService.root = null;
        long retry = seen + 250;
        scanBy(retry, "unavailable first confirmation");
        AccessibilityService.root = reopened;
        if (duringCooldown) {
            requireScanBy(retry + 500, "follow-up started");
            Runnable stale = Handler.takeWorkerResult();
            emit(service, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, target, window);
            stale.run();
            backCount(initialBacks + 1, "generation-invalidated viewer cannot trigger Back");
            long queued = SystemClock.now;
            for (int i = 0; i < 16; i++) {
                SystemClock.now += 15;
                emit(service, i % 2 == 0 ? AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                        : AccessibilityEvent.TYPE_WINDOWS_CHANGED, target, window);
            }
            scanBy(queued + 250, "fresh scan despite non-quiet event stream");
        } else {
            scanBy(retry + 500, "fresh scan after the miss without any further events");
        }
        backCount(initialBacks + 2, "rapid same-window re-entry after missed confirmation");

        long stop = SystemClock.now + 2_100;
        while (Handler.runNextBefore(stop)) Handler.applyWorkerResult();
        backCount(initialBacks + 2, "no repeat on continuously visible reopened viewer");
    }

    private static void checksBeforeFirstBack(ProbeService service) throws InterruptedException {
        AccessibilityService.root = ORDINARY;
        emit(service, AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
        scanBy(SystemClock.now + 100, "ordinary screen");
        AccessibilityService.root = node("reel_recycler");
        emit(service, AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
        scanBy(SystemClock.now + 250, "partial viewer");
        backCount(0, "ordinary and partial trees");

        AccessibilityService.root = VIEWER;
        emit(service, AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
        requireScanBy(SystemClock.now + 250, "viewer before focus loss");
        Runnable result = Handler.takeWorkerResult();
        AccessibilityService.windows = List.of(FOCUSED, new AccessibilityWindowInfo(
                8, AccessibilityWindowInfo.TYPE_INPUT_METHOD, false, false));
        result.run();
        backCount(0, "keyboard opened before Back");
        AccessibilityService.windows = List.of(FOCUSED);
    }

    private static void repeatedViewerEntries(ProbeService service) throws InterruptedException {
        for (int attempt = 1; attempt <= 12; attempt++) {
            long entry = SystemClock.now + 3_000;
            SystemClock.now = entry;
            AccessibilityService.root = VIEWER;
            // Keep the same window ID. Repeated state events used to push the scan past its due time.
            emit(service, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
            SystemClock.now += 40;
            emit(service, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
            SystemClock.now += 40;
            emit(service, AccessibilityEvent.TYPE_WINDOWS_CHANGED);
            scanBy(entry + 100, "entry " + attempt + " despite event burst");
            backCount(attempt, "viewer entry " + attempt);

            scanBy(entry + 350, "viewer still present after Back");
            AccessibilityService.root = null;
            scanBy(entry + 600, "transient unavailable window without event");
            AccessibilityService.root = ORDINARY;
            scanBy(entry + 850, "first ordinary scan without event");
            AccessibilityService.root = null;
            emit(service, AccessibilityEvent.TYPE_WINDOWS_CHANGED);
            scanBy(entry + 1_100, "transient event between ordinary scans");
            AccessibilityService.root = ORDINARY;
            scanBy(entry + 1_350, "second ordinary scan without event");
            while (Handler.runNextBefore(entry + 2_100)) Handler.applyWorkerResult();
            if (Handler.runNextBefore(entry + 2_800)) throw new AssertionError("Unbounded post-Back polling");
            backCount(attempt, "no second Back on same viewer or ordinary content");
        }
    }

    private static void rejectedBackIsNotRepeated(ProbeService service) throws InterruptedException {
        long entry = SystemClock.now + 3_000;
        SystemClock.now = entry;
        AccessibilityService.root = VIEWER;
        AccessibilityService.acceptBack = false;
        emit(service, AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
        scanBy(entry + 100, "rejected Back attempt");
        backCount(13, "Android gets one Back attempt even if it rejects it");
        while (Handler.runNextBefore(entry + 2_800)) Handler.applyWorkerResult();
        backCount(13, "Back rejection does not release latch");
    }

    private static AccessibilityNodeInfo node(String id, AccessibilityNodeInfo... children) {
        return node(YOUTUBE, WINDOW, id, children);
    }

    private static AccessibilityNodeInfo node(String target, int window, String id,
                                               AccessibilityNodeInfo... children) {
        return new AccessibilityNodeInfo(window, target, target + ":id/" + id, children);
    }

    private static void emit(ProbeService service, int type) {
        emit(service, type, YOUTUBE, WINDOW);
    }

    private static void emit(ProbeService service, int type, String target, int window) {
        service.onAccessibilityEvent(new AccessibilityEvent(type, target, window,
                AccessibilityEvent.WINDOWS_CHANGE_ACTIVE));
    }

    private static void requireScanBy(long deadline, String reason) {
        if (!Handler.runNextBefore(deadline)) throw new AssertionError("Missing scan: " + reason);
    }

    private static void scanBy(long deadline, String reason) throws InterruptedException {
        requireScanBy(deadline, reason);
        Handler.applyWorkerResult();
    }

    private static void backCount(int expected, String reason) {
        if (AccessibilityService.backCalls != expected) {
            throw new AssertionError(reason + ": expected " + expected + " Back calls, got "
                    + AccessibilityService.backCalls);
        }
    }
}
