package io.github.csadow.brainrotfilter;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.Toast;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public final class ProbeService extends AccessibilityService {
    private static final long DELAY_MS = 12_000;
    private static final int NODE_BUDGET = 300;
    private static final long SCAN_INTERVAL_MS = 250;
    private static final long SCAN_SETTLE_MS = 100;
    private static final int WINDOW_CHANGES = AccessibilityEvent.WINDOWS_CHANGE_ACTIVE
            | AccessibilityEvent.WINDOWS_CHANGE_FOCUSED | AccessibilityEvent.WINDOWS_CHANGE_ADDED
            | AccessibilityEvent.WINDOWS_CHANGE_REMOVED | AccessibilityEvent.WINDOWS_CHANGE_LAYER
            | AccessibilityEvent.WINDOWS_CHANGE_PIP;
    private static ProbeService connected;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private Runnable pending;
    private AtomicBoolean activeCancellation;
    private long generation;
    private String status = "Ready. No sample taken.";
    private final ViewerBlocker blocker = new ViewerBlocker();
    private final Runnable scan = this::startScan;
    private final Runnable pauseBoundary = this::updatePause;
    private final BroadcastReceiver screenState = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) invalidateScan();
            else updatePause();
        }
    };
    private boolean screenReceiverRegistered;
    private String targetPackage;
    private int targetWindow = -1;
    private long windowGeneration;
    private long nextScan;
    private boolean scanQueued;
    private boolean scanAgain;
    private AtomicBoolean scanCancellation;

    static boolean isConnected() { return connected != null; }

    static boolean blockingEnabled() { return connected != null && connected.blocker.isEnabled(); }

    static void toggleBlocking() {
        if (connected != null) connected.setBlocking(!blockingEnabled());
    }

    static long pauseRemaining() {
        return connected == null ? 0 : connected.blocker.nextPauseChange(SystemClock.elapsedRealtime());
    }

    static boolean isPaused() {
        return connected != null && connected.blocker.isPaused(SystemClock.elapsedRealtime());
    }

    static void togglePause() {
        if (!blockingEnabled()) return;
        if (pauseRemaining() > 0) connected.blocker.cancelPause();
        else connected.blocker.requestPause(SystemClock.elapsedRealtime());
        connected.updatePause();
    }

    static String status() {
        return connected == null ? "Enable Brainrot Probe in Accessibility settings."
                : connected.status;
    }

    static void arm(String target) {
        if (connected == null) return;
        if (!ProbePolicy.supports(target)) return;
        ProbeService service = connected;
        service.clear();
        if (service.activeCancellation != null) {
            service.status = "Previous read still finishing. Try again shortly.";
            return;
        }
        service.status = "Switch to the selected app within 12 seconds and leave the test screen open.";
        service.invalidateScan();
        long deadline = SystemClock.elapsedRealtime() + DELAY_MS;
        service.pending = () -> {
            service.pending = null;
            if (SystemClock.elapsedRealtime() - deadline > 2_000) {
                service.status = "Sample expired. Try again with the screen awake.";
                service.queueScan(SCAN_SETTLE_MS);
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
                    service.queueScan(SCAN_SETTLE_MS);
                });
            });
        };
        service.handler.postDelayed(service.pending, DELAY_MS);
    }

    static void discard() {
        if (connected != null) {
            connected.clear();
            connected.queueScan(SCAN_SETTLE_MS);
        }
    }

    private void clear() {
        generation++;
        if (activeCancellation != null) activeCancellation.set(true);
        if (pending != null) handler.removeCallbacks(pending);
        pending = null;
        status = "Ready. No sample taken.";
    }

    private String capture(String target, AtomicBoolean cancelled) {
        // Diagnostic only: request unprefetched nodes; do not read text or descriptions.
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

    private void setBlocking(boolean enabled) {
        blocker.setEnabled(enabled);
        targetPackage = null;
        targetWindow = -1;
        invalidateScan();
        handler.removeCallbacks(pauseBoundary);
        AccessibilityServiceInfo info = getServiceInfo();
        if (info == null) {
            blocker.setEnabled(false);
            unregisterScreenReceiver();
            return;
        }
        int liveEvents = AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
                | AccessibilityEvent.TYPE_WINDOWS_CHANGED;
        int liveFlag = AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
        info.eventTypes = enabled ? info.eventTypes | liveEvents : info.eventTypes & ~liveEvents;
        info.flags = enabled ? info.flags | liveFlag : info.flags & ~liveFlag;
        setServiceInfo(info);
        if (enabled && !screenReceiverRegistered) {
            IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
            filter.addAction(Intent.ACTION_SCREEN_ON);
            filter.addAction(Intent.ACTION_USER_PRESENT);
            registerReceiver(screenState, filter, Context.RECEIVER_NOT_EXPORTED);
            screenReceiverRegistered = true;
        } else if (!enabled) {
            unregisterScreenReceiver();
        }
    }

    private void unregisterScreenReceiver() {
        if (screenReceiverRegistered) {
            unregisterReceiver(screenState);
            screenReceiverRegistered = false;
        }
    }

    private void updatePause() {
        handler.removeCallbacks(pauseBoundary);
        long now = SystemClock.elapsedRealtime();
        long delay = blocker.nextPauseChange(now);
        if (delay > 0) handler.postDelayed(pauseBoundary, delay);
        if (blocker.isPaused(now)) invalidateScan();
        else queueScan(SCAN_SETTLE_MS);
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (!blocker.isEnabled()) return;
        int type = event.getEventType();
        if (type == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            if ((event.getWindowChanges() & WINDOW_CHANGES) != 0) {
                invalidateScan();
                queueScan(SCAN_SETTLE_MS);
            }
            return;
        }
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && type != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) return;
        CharSequence owner = event.getPackageName();
        String target = owner == null ? null : owner.toString();
        int window = event.getWindowId();
        if (!ProbePolicy.supports(target) || window < 1) return;
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                || !target.equals(targetPackage) || window != targetWindow) invalidateScan();
        targetPackage = target;
        targetWindow = window;
        queueScan(SCAN_SETTLE_MS);
    }

    private boolean mayScan() {
        return connected == this && blocker.isEnabled()
                && !blocker.isPaused(SystemClock.elapsedRealtime())
                && pending == null && activeCancellation == null && targetPackage != null;
    }

    private void invalidateScan() {
        windowGeneration++;
        blocker.interrupted();
        if (scanCancellation != null) scanCancellation.set(true);
        handler.removeCallbacks(scan);
        scanQueued = false;
        scanAgain = false;
    }

    private void queueScan(long delay) {
        if (!mayScan() || scanQueued) return;
        if (scanCancellation != null) {
            scanAgain = true;
            return;
        }
        scanQueued = true;
        handler.postDelayed(scan, Math.max(delay, nextScan - SystemClock.elapsedRealtime()));
    }

    private void startScan() {
        scanQueued = false;
        if (!mayScan()) return;
        String target = targetPackage;
        int window = targetWindow;
        long token = windowGeneration;
        long started = SystemClock.elapsedRealtime();
        nextScan = started + SCAN_INTERVAL_MS;
        AtomicBoolean cancelled = new AtomicBoolean();
        scanCancellation = cancelled;
        Runnable expire = () -> cancelled.set(true);
        handler.postDelayed(expire, ViewerBlocker.SCAN_MAX_AGE_MS);
        worker.execute(() -> {
            String viewer = null;
            try {
                if (!cancelled.get() && isForegroundWindow(window)) {
                    clearCache(); // Don't classify nodes cached before the newest events.
                    AccessibilityNodeInfo root = cancelled.get() ? null : getRootInActiveWindow(0);
                    if (ownsRoot(root, target, window)) {
                        viewer = ProbePolicy.classify(target, wrap(root), NODE_BUDGET, cancelled);
                    }
                }
            } catch (IllegalStateException | SecurityException unavailable) {
                // A disappearing or inaccessible window is inconclusive.
            }
            String result = viewer;
            handler.post(() -> {
                handler.removeCallbacks(expire);
                scanCancellation = null;
                boolean again = scanAgain;
                scanAgain = false;
                if (!cancelled.get()) applyScan(target, window, token, started, result);
                if (again) queueScan(SCAN_SETTLE_MS);
            });
        });
    }

    private void applyScan(String target, int window, long token, long started, String viewer) {
        long now = SystemClock.elapsedRealtime();
        if (!mayScan() || !ViewerBlocker.canUseScan(now, started, token, windowGeneration, true)) return;
        if (viewer == null) {
            blocker.observe(now, target, window, null);
            return;
        }
        try {
            // Back is global, not addressed to a package. Recheck current focus and ownership
            // after traversal, immediately before considering an action.
            AccessibilityNodeInfo current = getRootInActiveWindow(0);
            boolean foreground = ownsRoot(current, target, window) && current.refresh()
                    && ownsRoot(current, target, window) && isForegroundWindow(window);
            now = SystemClock.elapsedRealtime();
            if (!ViewerBlocker.canUseScan(now, started, token, windowGeneration, foreground)) return;
            if (blocker.observe(now, target, window, viewer)) {
                if (performGlobalAction(GLOBAL_ACTION_BACK)) {
                    Toast.makeText(this, viewer + " blocked", Toast.LENGTH_SHORT).show();
                }
                queueScan(SCAN_INTERVAL_MS);
            } else if (blocker.needsOrdinaryRecheck(target, window)) {
                queueScan(ViewerBlocker.RECHECK_MS);
            } else if (!viewer.isEmpty() && blocker.retryAfterBack(now) > 0) {
                queueScan(blocker.retryAfterBack(now));
            }
        } catch (IllegalStateException | SecurityException unavailable) {
            // Leave the current screen alone.
        }
    }

    private static boolean ownsRoot(AccessibilityNodeInfo root, String target, int window) {
        if (root == null || root.getWindowId() != window || !root.isVisibleToUser()) return false;
        CharSequence owner = root.getPackageName();
        return owner != null && target.contentEquals(owner);
    }

    private boolean isForegroundWindow(int id) {
        PowerManager power = getSystemService(PowerManager.class);
        KeyguardManager keyguard = getSystemService(KeyguardManager.class);
        if (power == null || !power.isInteractive() || keyguard == null || keyguard.isKeyguardLocked()) {
            return false;
        }
        int targetLayer = -1;
        int otherAppLayer = -1;
        for (AccessibilityWindowInfo window : getWindows()) {
            if (window.getId() == id) {
                if (window.getType() != AccessibilityWindowInfo.TYPE_APPLICATION || !window.isActive()
                        || !window.isFocused() || window.isInPictureInPictureMode()) return false;
                targetLayer = window.getLayer();
            } else if (window.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD
                    || window.isActive() || window.isFocused()) {
                return false;
            } else if (window.getType() == AccessibilityWindowInfo.TYPE_APPLICATION) {
                otherAppLayer = Math.max(otherAppLayer, window.getLayer());
            }
        }
        return targetLayer > otherAppLayer;
    }

    @Override public void onInterrupt() {
        clear();
        invalidateScan();
    }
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
        unregisterScreenReceiver();
        blocker.setEnabled(false);
        invalidateScan();
        handler.removeCallbacks(pauseBoundary);
        targetPackage = null;
        targetWindow = -1;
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
            public boolean refresh() { return node.refresh(); }
            public int childCount() { return node.getChildCount(); }
            public ProbePolicy.Node childAt(int index) { return wrap(node.getChild(index, 0)); }
        };
    }
}
