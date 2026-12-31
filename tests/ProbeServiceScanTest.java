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
            checksBeforeFirstBack(service);
            repeatedViewerEntries(service);
            rejectedBackIsNotRepeated(service);
            System.out.println("Live service scan checks passed (12 same-window entries, one Back each).");
        } finally {
            service.onDestroy();
        }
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
        return new AccessibilityNodeInfo(WINDOW, YOUTUBE, YOUTUBE + ":id/" + id, children);
    }

    private static void emit(ProbeService service, int type) {
        service.onAccessibilityEvent(new AccessibilityEvent(type, YOUTUBE, WINDOW,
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
