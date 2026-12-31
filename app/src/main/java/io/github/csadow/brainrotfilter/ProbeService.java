package io.github.csadow.brainrotfilter;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.database.ContentObserver;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.Toast;

import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

public final class ProbeService extends AccessibilityService {
    private static final String PREFERENCES = "viewer_blocking";
    private static final String OPTED_IN = "viewer_blocking_opt_in";
    private static final String PAUSE_BOOT = "pause_boot_count";
    private static final String PAUSE_ELAPSED = "pause_requested_elapsed";
    private static final String PAUSE_WALL = "pause_requested_wall";
    private static final long DELAY_MS = 12_000;
    private static final int NODE_BUDGET = 300;
    private static final long SCAN_INTERVAL_MS = 250;
    private static final long SCAN_SETTLE_MS = 100;
    private static final long POST_BACK_RECHECK_MS = 2_000;
    private static final long READ_RETRY_WINDOW_MS = 2_000;
    private static final long TARGET_WATCH_MS = 1_100;
    private static final long IDLE_WATCH_MS = 2_500;
    private static final int LIVE_EVENTS = AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
            | AccessibilityEvent.TYPE_WINDOWS_CHANGED;
    private static final int LIVE_FLAG = AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
    private static final int WINDOW_CHANGES = AccessibilityEvent.WINDOWS_CHANGE_ACTIVE
            | AccessibilityEvent.WINDOWS_CHANGE_FOCUSED | AccessibilityEvent.WINDOWS_CHANGE_ADDED
            | AccessibilityEvent.WINDOWS_CHANGE_REMOVED | AccessibilityEvent.WINDOWS_CHANGE_LAYER
            | AccessibilityEvent.WINDOWS_CHANGE_PIP;
    private static ProbeService connected;

    private enum Decision {
        STALE("stale", true), UNAVAILABLE("unavailable", true), AMBIGUOUS("ambiguous", true),
        NOT_FOREGROUND("not foreground", false), ORDINARY("ordinary", false),
        HELD("held by entry guard/cooldown", false), BACK_SENT("Back sent", false),
        BACK_REJECTED("Back rejected", false);

        final String label;
        final boolean retryable;

        Decision(String label, boolean retryable) {
            this.label = label;
            this.retryable = retryable;
        }
    }

    private final LongSupplier wallClock;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private Runnable pending;
    private AtomicBoolean activeCancellation;
    private long generation;
    private String status = "Ready. No sample taken.";
    private String blockingNotice = "";
    private final ViewerBlocker blocker = new ViewerBlocker();
    private final Runnable scan = () -> startScan(-1, false);
    private final Runnable foregroundWatch = () -> startScan(-1, true);
    private final Runnable readRetry = this::startReadRetry;
    private final Runnable pauseBoundary = this::updatePause;
    private final BroadcastReceiver screenState = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) invalidateScan();
            else updatePause();
        }
    };
    private final ContentObserver permissionState = new ContentObserver(handler) {
        @Override public void onChange(boolean selfChange) {
            if (blocker.isEnabled() && !permissionGranted()) setBlocking(false);
        }
    };
    private boolean liveObserversRegistered;
    private String targetPackage;
    private int targetWindow = -1;
    private long windowGeneration;
    private long nextScan;
    private long scanDue = -1;
    private boolean scanAgain;
    private long postBackUntil = -1;
    private long readRetryUntil = -1;
    private AtomicBoolean scanCancellation;
    private Runnable scanExpiry;
    private final long[] decisionCounts = new long[Decision.values().length];
    private Decision lastDecision;

    public ProbeService() { this(System::currentTimeMillis); }

    ProbeService(LongSupplier wallClock) { this.wallClock = wallClock; }

    static boolean isConnected() { return connected != null; }

    static boolean blockingEnabled() { return connected != null && connected.blocker.isEnabled(); }

    static boolean blockingOptedIn() {
        return connected != null && connected.preferences().getBoolean(OPTED_IN, false);
    }

    static void toggleBlocking() {
        if (connected == null) return;
        ProbeService service = connected;
        SharedPreferences preferences = service.preferences();
        boolean enabled = !preferences.getBoolean(OPTED_IN, false);
        if (enabled && !service.permissionGranted()) return;
        service.blockingNotice = "";
        if (!clearPause(preferences.edit().putBoolean(OPTED_IN, enabled)).commit()) {
            // A failed commit can still change the cached preference in this process.
            if (enabled) preferences.edit().putBoolean(OPTED_IN, false).commit();
            service.setBlocking(false);
            service.blockingNotice = " Could not save the change. Use Android Accessibility "
                    + "settings to disable the service if needed.";
            return;
        }
        service.setBlocking(enabled);
    }

    static long pauseRemaining() {
        return connected == null ? 0 : connected.blocker.nextPauseChange(SystemClock.elapsedRealtime());
    }

    static boolean isPaused() {
        return connected != null && connected.blocker.isPaused(SystemClock.elapsedRealtime());
    }

    static void togglePause() {
        if (!blockingEnabled()) return;
        ProbeService service = connected;
        service.blockingNotice = "";
        long now = SystemClock.elapsedRealtime();
        SharedPreferences.Editor edit = service.preferences().edit();
        if (service.blocker.nextPauseChange(now) > 0) {
            if (!clearPause(edit).commit()) {
                service.blockingNotice = " Could not save the pause change.";
                return;
            }
            service.blocker.cancelPause();
        } else {
            if (!edit.putInt(PAUSE_BOOT, service.bootCount())
                    .putLong(PAUSE_ELAPSED, now).putLong(PAUSE_WALL, service.wallClock.getAsLong())
                    .commit()) {
                service.blockingNotice = " Could not save the pause change.";
                return;
            }
            service.blocker.requestPause(now);
        }
        service.updatePause();
    }

    static String status() {
        return connected == null ? "Enable Brainrot Probe in Accessibility settings."
                : connected.status;
    }

    static String blockingStatus() {
        ProbeService service = connected;
        if (service == null) return "Viewer blocking: not armed (Accessibility service disconnected).";
        String state;
        if (!blockingOptedIn()) state = "off";
        else if (!blockingEnabled() || !hasLiveInfo(service.getServiceInfo())) {
            state = "not armed (opt-in saved; live Accessibility configuration unavailable)";
        } else if (service.pending != null || service.activeCancellation != null) {
            state = "suspended for manual diagnostic";
        } else if (isPaused()) state = "paused";
        else if (pauseRemaining() > 0) state = "armed (pause pending)";
        else state = "armed";
        return "Viewer blocking: " + state + "." + service.blockingNotice + service.liveSummary();
    }

    private String liveSummary() {
        StringBuilder summary = new StringBuilder("\nLive checks (this service session): last: ");
        if (lastDecision == null) {
            return summary.append(targetPackage == null ? "no target check yet" : "no result yet").toString();
        }
        summary.append(lastDecision.label).append(". Totals:");
        for (Decision decision : Decision.values()) {
            long count = decisionCounts[decision.ordinal()];
            if (count > 0) summary.append(' ').append(decision.label).append('=').append(count).append(';');
        }
        return summary.toString();
    }

    private void record(Decision decision) {
        lastDecision = decision;
        decisionCounts[decision.ordinal()]++;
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
                service.resumeLiveChecks();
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
                    service.resumeLiveChecks();
                });
            });
        };
        service.handler.postDelayed(service.pending, DELAY_MS);
    }

    static void discard() {
        if (connected != null) {
            connected.clear();
            connected.resumeLiveChecks();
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

    private SharedPreferences preferences() {
        return getSharedPreferences(PREFERENCES, MODE_PRIVATE);
    }

    private static SharedPreferences.Editor clearPause(SharedPreferences.Editor edit) {
        return edit.remove(PAUSE_BOOT).remove(PAUSE_ELAPSED).remove(PAUSE_WALL);
    }

    private int bootCount() {
        return Settings.Global.getInt(getContentResolver(), Settings.Global.BOOT_COUNT, -1);
    }

    private void restorePause() {
        SharedPreferences preferences = preferences();
        long wallRequest = preferences.getLong(PAUSE_WALL, -1);
        blocker.cancelPause();
        if (wallRequest < 0) return;
        long now = SystemClock.elapsedRealtime();
        int boot = bootCount();
        long elapsedRequest = preferences.getLong(PAUSE_ELAPSED, Long.MIN_VALUE);
        boolean sameBoot = boot >= 0 && boot == preferences.getInt(PAUSE_BOOT, -1)
                && elapsedRequest != Long.MIN_VALUE;
        // Elapsed time includes sleep but resets at reboot. Use civil time only to bridge boots,
        // then re-anchor to the new boot's monotonic clock. Never restart the full countdown.
        long age = sameBoot ? now - elapsedRequest : wallClock.getAsLong() - wallRequest;
        if (!blocker.restorePause(now, age)) {
            clearPause(preferences.edit()).commit();
        } else if (!sameBoot && boot >= 0) {
            preferences.edit().putInt(PAUSE_BOOT, boot).putLong(PAUSE_ELAPSED, now - age).commit();
        }
    }

    private boolean permissionGranted() {
        String services = Settings.Secure.getString(getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (services == null) return false;
        ComponentName own = new ComponentName(this, ProbeService.class);
        for (String service : services.split(":")) {
            if (own.equals(ComponentName.unflattenFromString(service))) return true;
        }
        return false;
    }

    @Override protected void onServiceConnected() {
        connected = this;
        setBlocking(preferences().getBoolean(OPTED_IN, false) && permissionGranted());
        if (blocker.isEnabled()) {
            restorePause();
            updatePause();
        }
    }

    private void setBlocking(boolean enabled) {
        blocker.setEnabled(false);
        targetPackage = null;
        targetWindow = -1;
        invalidateScan();
        handler.removeCallbacks(pauseBoundary);
        AccessibilityServiceInfo info = getServiceInfo();
        if (info == null) {
            unregisterLiveObservers();
            return;
        }
        info.eventTypes = enabled ? info.eventTypes | LIVE_EVENTS : info.eventTypes & ~LIVE_EVENTS;
        info.flags = enabled ? info.flags | LIVE_FLAG : info.flags & ~LIVE_FLAG;
        setServiceInfo(info);
        boolean armed = enabled && hasLiveInfo(getServiceInfo());
        blocker.setEnabled(armed);
        if (armed && !liveObserversRegistered) {
            IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
            filter.addAction(Intent.ACTION_SCREEN_ON);
            filter.addAction(Intent.ACTION_USER_PRESENT);
            registerReceiver(screenState, filter, Context.RECEIVER_NOT_EXPORTED);
            getContentResolver().registerContentObserver(Settings.Secure.getUriFor(
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES), false, permissionState);
            liveObserversRegistered = true;
        } else if (!armed) {
            unregisterLiveObservers();
        }
        scheduleWatch();
    }

    private static boolean hasLiveInfo(AccessibilityServiceInfo info) {
        int events = LIVE_EVENTS | AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED;
        return info != null && (info.eventTypes & events) == events && (info.flags & LIVE_FLAG) != 0;
    }

    private void unregisterLiveObservers() {
        if (liveObserversRegistered) {
            unregisterReceiver(screenState);
            getContentResolver().unregisterContentObserver(permissionState);
            liveObserversRegistered = false;
        }
    }

    private void updatePause() {
        handler.removeCallbacks(pauseBoundary);
        if (!blocker.isEnabled()) return;
        long now = SystemClock.elapsedRealtime();
        long delay = blocker.nextPauseChange(now);
        if (delay > 0) handler.postDelayed(pauseBoundary, delay);
        else if (preferences().getLong(PAUSE_WALL, -1) >= 0) clearPause(preferences().edit()).commit();
        if (blocker.isPaused(now)) invalidateScan();
        else resumeLiveChecks();
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (!blocker.isEnabled()) return;
        int type = event.getEventType();
        if (type == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            if ((event.getWindowChanges() & WINDOW_CHANGES) != 0) {
                invalidateInFlightScan();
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
        if (target.equals(targetPackage) && window == targetWindow) {
            if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) invalidateInFlightScan();
        } else {
            selectTarget(target, window);
        }
        readRetryUntil = SystemClock.elapsedRealtime() + READ_RETRY_WINDOW_MS;
        queueScan(SCAN_SETTLE_MS);
    }

    private boolean mayMonitor() {
        return connected == this && blocker.isEnabled()
                && !blocker.isPaused(SystemClock.elapsedRealtime())
                && pending == null && activeCancellation == null && screenAvailable();
    }

    private boolean mayScan() {
        return mayMonitor() && targetPackage != null;
    }

    private void resumeLiveChecks() {
        queueScan(SCAN_SETTLE_MS);
        scheduleWatch();
    }

    private void scheduleWatch() {
        handler.removeCallbacks(foregroundWatch);
        if (!mayMonitor() || scanCancellation != null || scanDue >= 0) return;
        // One idle callback only. Active event/recheck work takes priority; the
        // completion callback schedules the next poll rather than replaying ticks.
        handler.postDelayed(foregroundWatch, targetPackage == null ? IDLE_WATCH_MS : TARGET_WATCH_MS);
    }

    private void invalidateScan() {
        resetScanEvidence();
        handler.removeCallbacks(scan);
        handler.removeCallbacks(foregroundWatch);
        scanDue = -1;
        scanAgain = false;
    }

    private void selectTarget(String target, int window) {
        int id = target == null ? -1 : window;
        if (Objects.equals(targetPackage, target) && targetWindow == id) return;
        resetScanEvidence();
        targetPackage = target;
        targetWindow = id;
    }

    private void resetScanEvidence() {
        // A queued callback captures only when it runs. Preserve its earliest deadline
        // on retargeting, while discarding evidence and results tied to the old target.
        invalidateInFlightScan();
        blocker.interrupted();
        postBackUntil = -1;
        clearReadRetry();
    }

    private void invalidateInFlightScan() {
        // An event invalidates an old tree, not a queued fresh read or two complete scans'
        // departure evidence. A continuous event stream must not move a queued read later.
        windowGeneration++;
        if (scanCancellation != null) {
            scanCancellation.set(true);
            handler.removeCallbacks(scanExpiry);
        }
    }

    private void queueScan(long delay) {
        if (!mayScan()) return;
        handler.removeCallbacks(readRetry); // Normal work supersedes a pending recovery read.
        if (scanCancellation != null) {
            scanAgain = true;
            return;
        }
        long now = SystemClock.elapsedRealtime();
        long due = Math.max(now + delay, nextScan);
        if (scanDue >= 0 && scanDue <= due) return;
        handler.removeCallbacks(scan);
        scanDue = due;
        handler.removeCallbacks(foregroundWatch);
        handler.postDelayed(scan, due - now);
    }

    private void clearReadRetry() {
        handler.removeCallbacks(readRetry);
        readRetryUntil = -1;
    }

    private void startReadRetry() {
        long deadline = readRetryUntil;
        clearReadRetry(); // This callback cannot replenish its own allowance.
        if (SystemClock.elapsedRealtime() < deadline) startScan(deadline, false);
    }

    private void scheduleReadRetry() {
        if (!mayScan() || scanDue >= 0) return;
        long now = SystemClock.elapsedRealtime();
        long due = Math.max(now + SCAN_SETTLE_MS, nextScan);
        if (due >= readRetryUntil) return;
        handler.postDelayed(readRetry, due - now);
    }

    private void startScan(long retryDeadline, boolean discover) {
        if (!discover) scanDue = -1;
        if (scanCancellation != null || (discover ? !mayMonitor() : !mayScan())) return;
        if (!permissionGranted() || !hasLiveInfo(getServiceInfo())) {
            setBlocking(false);
            return;
        }
        handler.removeCallbacks(foregroundWatch);
        String target = targetPackage;
        int window = targetWindow;
        long token = windowGeneration;
        long started = SystemClock.elapsedRealtime();
        long deadline = retryDeadline < 0 ? started + ViewerBlocker.SCAN_MAX_AGE_MS
                : Math.min(retryDeadline, started + ViewerBlocker.SCAN_MAX_AGE_MS);
        nextScan = started + SCAN_INTERVAL_MS;
        AtomicBoolean cancelled = new AtomicBoolean();
        scanCancellation = cancelled;
        Runnable expire = () -> cancelled.set(true);
        scanExpiry = expire;
        handler.postDelayed(expire, deadline - started);
        worker.execute(() -> {
            ProbePolicy.Result classification = null;
            boolean lostForeground = false;
            boolean anotherWindow = false;
            String owner = discover ? null : target;
            int candidate = discover ? -1 : window;
            try {
                if (!cancelled.get() && screenAvailable()) {
                    // Window and node caches can both be stale if no event was delivered.
                    clearCache();
                    int foreground = cancelled.get() ? -1 : foregroundWindow();
                    if (discover) candidate = foreground;
                    lostForeground = foreground < 1 || foreground != candidate;
                    anotherWindow = !discover && foreground > 0 && foreground != candidate;
                    if (!cancelled.get() && !lostForeground) {
                        AccessibilityNodeInfo root = getRootInActiveWindow(0);
                        // A non-target is checked by root metadata only, with no prefetch.
                        if (discover) owner = supportedRootOwner(root, candidate);
                        if (owner != null && ownsRoot(root, owner, candidate)) {
                            classification = ProbePolicy.classifyLive(owner, wrap(root), NODE_BUDGET, cancelled);
                        }
                    }
                }
            } catch (IllegalStateException | SecurityException unavailable) {
                // A disappearing or inaccessible window is inconclusive.
            }
            ProbePolicy.Result result = classification;
            boolean noForeground = lostForeground;
            boolean confirmedDifferentWindow = anotherWindow;
            String observedTarget = owner;
            int observedWindow = candidate;
            handler.post(() -> {
                handler.removeCallbacks(expire);
                scanCancellation = null;
                scanExpiry = null;
                boolean again = scanAgain;
                scanAgain = false;
                boolean retry = false;
                if (mayMonitor()) {
                    if (discover) {
                        if (!cancelled.get() && token == windowGeneration
                                && SystemClock.elapsedRealtime() <= deadline) {
                            selectTarget(observedTarget, observedWindow);
                            if (observedTarget != null) {
                                record(applyScan(observedTarget, observedWindow, windowGeneration,
                                        started, deadline, result, noForeground, cancelled));
                            }
                        }
                    } else if (targetPackage != null) {
                        Decision decision = cancelled.get() || token != windowGeneration ? Decision.STALE
                                : applyScan(target, window, token, started, deadline, result, noForeground, cancelled);
                        record(decision);
                        if (confirmedDifferentWindow && decision == Decision.NOT_FOREGROUND && !again) {
                            // Drop the old event hint rather than repeatedly reading it after a silent switch.
                            selectTarget(null, -1);
                        }
                        retry = decision.retryable && token == windowGeneration;
                        if (!retry && !again) clearReadRetry();
                    }
                }
                if (again) queueScan(SCAN_SETTLE_MS);
                scheduleRecheck();
                if (retry) scheduleReadRetry();
                scheduleWatch();
            });
        });
    }

    private void scheduleRecheck() {
        if (!mayScan()) return;
        long now = SystemClock.elapsedRealtime();
        long minimumDelay = Math.max(SCAN_SETTLE_MS, nextScan - now);
        if (now + minimumDelay <= postBackUntil) queueScan(minimumDelay);
        long ordinary = blocker.ordinaryRecheckDelay(now, targetPackage, targetWindow, minimumDelay);
        if (ordinary >= 0) queueScan(ordinary);
        long burst = blocker.burstRecheckDelay(now, targetPackage, targetWindow, minimumDelay);
        if (burst >= 0) queueScan(burst);
    }

    private Decision applyScan(String target, int window, long token, long started, long deadline,
                           ProbePolicy.Result result, boolean lostForeground, AtomicBoolean cancelled) {
        long now = SystemClock.elapsedRealtime();
        if (now > deadline) return Decision.STALE;
        if (lostForeground) {
            postBackUntil = -1;
            blocker.interrupted();
            return Decision.NOT_FOREGROUND;
        }
        ProbePolicy.Surface surface = result == null ? null : result.surface();
        if (surface == null) return Decision.UNAVAILABLE;
        Decision[] verificationFailure = {null};
        try {
            // Back is global, not addressed to a package. Recheck current focus and ownership
            // after traversal, immediately before considering an action.
            AccessibilityNodeInfo current = getRootInActiveWindow(0);
            boolean ownsCurrent = ownsRoot(current, target, window) && current.refresh()
                    && ownsRoot(current, target, window);
            boolean foreground = isForegroundWindow(window);
            now = SystemClock.elapsedRealtime();
            if (now > deadline || !ViewerBlocker.canUseScan(now, started, token, windowGeneration, true)) {
                return Decision.STALE;
            }
            if (!foreground) {
                blocker.interrupted();
                return Decision.NOT_FOREGROUND;
            }
            if (!ownsCurrent) return Decision.UNAVAILABLE;
            if (blocker.observe(now, target, window, surface, result.containerKey, () -> {
                // The root can still belong to the same window after the viewer is gone.
                if (!result.viewerStillVisible(target, cancelled)) {
                    verificationFailure[0] = Decision.STALE;
                    return -1;
                }
                clearCache(); // Re-query window focus even when no new event cleared the cache.
                boolean stillForeground = isForegroundWindow(window);
                if (!stillForeground) {
                    blocker.interrupted();
                    verificationFailure[0] = Decision.NOT_FOREGROUND;
                    return -1;
                }
                if (!ownsRoot(getRootInActiveWindow(0), target, window)
                        || !permissionGranted() || !hasLiveInfo(getServiceInfo()) || !mayScan()) {
                    verificationFailure[0] = Decision.STALE;
                    return -1;
                }
                long verifiedAt = SystemClock.elapsedRealtime();
                if (verifiedAt > deadline || !ViewerBlocker.canUseScan(verifiedAt,
                        started, token, windowGeneration, stillForeground)) {
                    verificationFailure[0] = Decision.STALE;
                    return -1;
                }
                return verifiedAt;
            })) {
                boolean sent = performGlobalAction(GLOBAL_ACTION_BACK);
                if (sent) {
                    Toast.makeText(this, surface.viewer + " blocked", Toast.LENGTH_SHORT).show();
                }
                postBackUntil = SystemClock.elapsedRealtime() + POST_BACK_RECHECK_MS;
                return sent ? Decision.BACK_SENT : Decision.BACK_REJECTED;
            }
        } catch (IllegalStateException | SecurityException unavailable) {
            // Leave the current screen alone.
            return Decision.UNAVAILABLE;
        }
        if (verificationFailure[0] != null) return verificationFailure[0];
        if (surface == ProbePolicy.Surface.PARTIAL_VIEWER) return Decision.AMBIGUOUS;
        return surface.isViewer() ? Decision.HELD : Decision.ORDINARY;
    }

    private static boolean ownsRoot(AccessibilityNodeInfo root, String target, int window) {
        if (root == null || root.getWindowId() != window || !root.isVisibleToUser()) return false;
        CharSequence owner = root.getPackageName();
        return owner != null && target.contentEquals(owner);
    }

    private static String supportedRootOwner(AccessibilityNodeInfo root, int window) {
        if (root == null || root.getWindowId() != window || !root.isVisibleToUser()) return null;
        CharSequence owner = root.getPackageName();
        String name = owner == null ? null : owner.toString();
        return ProbePolicy.supports(name) ? name : null;
    }

    private boolean screenAvailable() {
        PowerManager power = getSystemService(PowerManager.class);
        KeyguardManager keyguard = getSystemService(KeyguardManager.class);
        return power != null && power.isInteractive() && keyguard != null && !keyguard.isKeyguardLocked();
    }

    private boolean isForegroundWindow(int id) {
        return id > 0 && foregroundWindow() == id;
    }

    private int foregroundWindow() {
        if (!screenAvailable()) return -1;
        int target = -1;
        int targetLayer = -1;
        int otherAppLayer = -1;
        for (AccessibilityWindowInfo window : getWindows()) {
            if (window.getType() == AccessibilityWindowInfo.TYPE_APPLICATION && window.isActive()
                    && window.isFocused() && !window.isInPictureInPictureMode() && target < 0) {
                target = window.getId();
                targetLayer = window.getLayer();
            } else if (window.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD
                    || window.isActive() || window.isFocused()) {
                return -1;
            } else if (window.getType() == AccessibilityWindowInfo.TYPE_APPLICATION) {
                otherAppLayer = Math.max(otherAppLayer, window.getLayer());
            }
        }
        return targetLayer > otherAppLayer ? target : -1;
    }

    @Override public void onInterrupt() {
        clear();
        invalidateScan();
        scheduleWatch();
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
        unregisterLiveObservers();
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
            // Android node hashes are based on source and window, not the Java snapshot.
            // A collision with the attempted source only suppresses this optional path.
            public Integer sourceKey() { return node.hashCode(); }
            public int childCount() { return node.getChildCount(); }
            public ProbePolicy.Node childAt(int index) { return wrap(node.getChild(index, 0)); }
        };
    }
}
