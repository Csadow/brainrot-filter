package io.github.csadow.brainrotfilter;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public final class ProbeService extends AccessibilityService {
    private static final long DELAY_MS = 12_000;
    private static final int NODE_BUDGET = 300;
    private static ProbeService connected;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private Runnable pending;
    private AtomicBoolean activeCancellation;
    private long generation;
    private String status = "Ready. No sample taken.";

    static boolean isConnected() { return connected != null; }

    static String status() {
        return connected == null ? "Enable Brainrot Probe in Accessibility settings."
                : connected.status;
    }

    static void arm(String target) {
        if (connected == null) return;
        if (!ProbePolicy.YOUTUBE.equals(target) && !ProbePolicy.INSTAGRAM.equals(target)) return;
        ProbeService service = connected;
        service.clear();
        if (service.activeCancellation != null) {
            service.status = "Previous read still finishing. Try again shortly.";
            return;
        }
        service.status = "Switch to the selected app within 12 seconds and leave the test screen open.";
        long deadline = SystemClock.elapsedRealtime() + DELAY_MS;
        service.pending = () -> {
            service.pending = null;
            if (SystemClock.elapsedRealtime() - deadline > 2_000) {
                service.status = "Sample expired. Try again with the screen awake.";
                return;
            }
            AtomicBoolean cancelled = new AtomicBoolean();
            service.activeCancellation = cancelled;
            service.status = "Reading sample…";
            long sample = service.generation;
            service.worker.execute(() -> {
                String update;
                try {
                    update = service.capture(target, cancelled);
                } catch (IllegalStateException | SecurityException unavailable) {
                    update = "Window unavailable. Try again.";
                }
                String result = update;
                service.handler.post(() -> {
                    service.activeCancellation = null;
                    if (!cancelled.get() && service.generation == sample) service.status = result;
                });
            });
        };
        service.handler.postDelayed(service.pending, DELAY_MS);
    }

    static void discard() {
        if (connected != null) connected.clear();
    }

    private void clear() {
        generation++;
        if (activeCancellation != null) activeCancellation.set(true);
        if (pending != null) handler.removeCallbacks(pending);
        pending = null;
        status = "Ready. No sample taken.";
    }

    private String capture(String target, AtomicBoolean cancelled) {
        // Merely being enabled, or receiving accessibility events, does not trigger a read.
        // Request unprefetched nodes. Do not read text or content descriptions.
        if (cancelled.get()) return null;
        AccessibilityNodeInfo root = getRootInActiveWindow(0);
        ProbePolicy.Result result = ProbePolicy.inspect(target, wrap(root), NODE_BUDGET, cancelled);
        if (!result.inspected()) {
            return "No sample: the chosen app did not expose an active window. Try again.";
        } else {
            String title = "Sample: " + target + (result.truncated() ? " (truncated)" : "");
            String match = result.truncated() ? "Inconclusive: truncated sample"
                    : (result.viewer().isEmpty() ? "No viewer rule matched" : result.viewer());
            return title + "\nViewer check: " + match + "\n\n"
                    + "Row Parent Resource ID [left,top,right,bottom]\n"
                    + String.join("\n", result.rows());
        }
    }

    @Override protected void onServiceConnected() { connected = this; }
    @Override public void onAccessibilityEvent(AccessibilityEvent event) { /* No event collection. */ }
    @Override public void onInterrupt() { clear(); }
    @Override public boolean onUnbind(Intent intent) {
        disconnect();
        return super.onUnbind(intent);
    }
    @Override public void onDestroy() {
        disconnect();
        worker.shutdownNow();
        super.onDestroy();
    }

    private void disconnect() {
        clear();
        if (connected == this) connected = null;
    }

    private static ProbePolicy.Node wrap(AccessibilityNodeInfo node) {
        if (node == null) return null;
        return new ProbePolicy.Node() {
            public String owner() {
                CharSequence owner = node.getPackageName();
                return owner == null ? null : owner.toString();
            }
            public String id() { return node.getViewIdResourceName(); }
            public String bounds() {
                Rect frame = new Rect();
                node.getBoundsInScreen(frame);
                return "[" + frame.left + "," + frame.top + "," + frame.right + "," + frame.bottom + "]";
            }
            public boolean visible() { return node.isVisibleToUser(); }
            public int childCount() { return node.getChildCount(); }
            public ProbePolicy.Node childAt(int index) { return wrap(node.getChild(index, 0)); }
        };
    }
}
