package io.github.csadow.brainrotfilter;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.LongSupplier;

/** Main-thread state for opt-in and at-most-once Back attempts on a viewer screen. */
final class ViewerBlocker {
    private static final long RECHECK_MS = 500;
    private static final long ORDINARY_EVIDENCE_MS = 1_500;
    static final long SCAN_MAX_AGE_MS = 1_000;
    private static final long BACK_COOLDOWN_MS = 800;
    private static final long BURST_RECHECK_MS = 250;
    private static final long BURST_EVIDENCE_MS = 1_250;
    private static final long PAUSE_DELAY_MS = 30_000;
    private static final long PAUSE_TOTAL_MS = PAUSE_DELAY_MS + 300_000;
    private static final int MAX_LATCHES = 16;
    private final Map<Integer, Entry> attempted = new LinkedHashMap<>();
    private boolean enabled;
    private long pauseStarts = -1;
    private long pauseEnds = -1;
    private long lastBack = -BACK_COOLDOWN_MS;
    private String deferredTarget;
    private int deferredWindow;
    private long deferredUntil;

    private static final class Entry {
        final String target;
        final Integer attemptedContainer;
        long ordinarySince = -1;
        Integer burstContainer;
        long burstSince;

        Entry(String target, Integer attemptedContainer) {
            this.target = target;
            this.attemptedContainer = attemptedContainer;
        }

        void clearDeparture() {
            ordinarySince = -1;
            burstContainer = null;
        }
    }

    void setEnabled(boolean value) {
        enabled = value;
        if (!value) {
            cancelPause();
            interrupted();
        }
    }
    boolean isEnabled() { return enabled; }

    boolean requestPause(long now) {
        if (!enabled || nextPauseChange(now) > 0) return false;
        return restorePause(now, 0);
    }

    boolean restorePause(long now, long age) {
        cancelPause();
        if (!enabled || age < 0 || age >= PAUSE_TOTAL_MS) return false;
        pauseStarts = now + PAUSE_DELAY_MS - age;
        pauseEnds = now + PAUSE_TOTAL_MS - age;
        return true;
    }

    void cancelPause() { pauseStarts = pauseEnds = -1; }

    boolean isPaused(long now) { return now >= pauseStarts && now < pauseEnds; }

    long nextPauseChange(long now) {
        if (now < pauseStarts) return pauseStarts - now;
        return Math.max(0, pauseEnds - now);
    }

    void interrupted() {
        deferredTarget = null;
        for (Entry entry : attempted.values()) entry.clearDeparture();
    }

    boolean observe(long now, String target, int window, ProbePolicy.Surface surface) {
        return observe(now, target, window, surface, null, () -> now);
    }

    boolean observe(long now, String target, int window, ProbePolicy.Surface surface, Integer container,
                    LongSupplier verifiedAt) {
        if (!enabled || isPaused(now) || !ProbePolicy.supports(target) || window < 1) return false;
        Entry entry = attempted.get(window);
        if (entry != null && !target.equals(entry.target)) entry = null;
        // An unavailable read cannot prove departure or contradict a recent complete read.
        if (surface == null) return false;
        if (!surface.isViewer() && matchesDeferred(target, window)) deferredTarget = null;
        if (surface == ProbePolicy.Surface.ORDINARY) {
            if (entry != null) {
                entry.burstContainer = null;
                // Stable ordinary content can release the latch without a source identity.
                if (!hasOrdinaryEvidence(entry, now)) entry.ordinarySince = now;
                else if (now - entry.ordinarySince >= RECHECK_MS) attempted.remove(window);
            }
            return false;
        }
        if (entry != null) {
            if (!surface.isViewer() || container == null || entry.attemptedContainer == null
                    || container.equals(entry.attemptedContainer)) {
                entry.clearDeparture();
                return false;
            }
            if (hasOrdinaryEvidence(entry, now)) {
                // One complete absence isn't enough by itself. The outer viewer node must
                // change (not just the player), then be confirmed again before we can act.
                entry.ordinarySince = -1;
                entry.burstContainer = container;
                entry.burstSince = now;
                return false;
            }
            if (!container.equals(entry.burstContainer) || now - entry.burstSince > BURST_EVIDENCE_MS) {
                entry.clearDeparture();
                return false;
            }
            if (now - entry.burstSince < BURST_RECHECK_MS) return false;
        }
        if (!surface.isViewer()) return false;
        if (retryAfterBack(now) > 0) {
            if (entry == null && !matchesDeferred(target, window)) {
                deferredTarget = target;
                deferredWindow = window;
                deferredUntil = now + BURST_EVIDENCE_MS;
            }
            return false;
        }
        long actionTime = verifiedAt.getAsLong();
        if (actionTime < now || (entry != null && actionTime - entry.burstSince > BURST_EVIDENCE_MS)) {
            return false;
        }

        if (!attempted.containsKey(window) && attempted.size() >= MAX_LATCHES) {
            attempted.remove(attempted.keySet().iterator().next());
        }
        attempted.put(window, new Entry(target, container)); // Latch even if Android rejects Back.
        deferredTarget = null;
        lastBack = actionTime;
        return true;
    }

    private long retryAfterBack(long now) { return Math.max(0, BACK_COOLDOWN_MS - (now - lastBack)); }

    static boolean canUseScan(long now, long started, long scanGeneration, long generation,
                              boolean currentWindow) {
        return currentWindow && scanGeneration == generation && now - started <= SCAN_MAX_AGE_MS;
    }

    private static boolean hasOrdinaryEvidence(Entry entry, long now) {
        return entry.ordinarySince >= 0 && now - entry.ordinarySince <= ORDINARY_EVIDENCE_MS;
    }

    long ordinaryRecheckDelay(long now, String target, int window, long minimumDelay) {
        Entry entry = attempted.get(window);
        if (entry == null || !target.equals(entry.target) || !hasOrdinaryEvidence(entry, now)) return -1;
        long delay = Math.max(minimumDelay, entry.ordinarySince + RECHECK_MS - now);
        return now + delay <= entry.ordinarySince + ORDINARY_EVIDENCE_MS ? delay : -1;
    }

    long burstRecheckDelay(long now, String target, int window, long minimumDelay) {
        long delay = Math.max(minimumDelay, BURST_RECHECK_MS);
        if (matchesDeferred(target, window)) {
            delay = Math.max(delay, retryAfterBack(now));
            return now + delay <= deferredUntil ? delay : -1;
        }
        Entry entry = attempted.get(window);
        if (entry == null || !target.equals(entry.target) || entry.burstContainer == null) return -1;
        return now + delay <= entry.burstSince + BURST_EVIDENCE_MS ? delay : -1;
    }

    private boolean matchesDeferred(String target, int window) {
        return window == deferredWindow && target.equals(deferredTarget);
    }
}
