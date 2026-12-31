package io.github.csadow.brainrotfilter;

import java.util.LinkedHashMap;
import java.util.Map;

/** Main-thread state for opt-in and at-most-once Back attempts on a viewer screen. */
final class ViewerBlocker {
    private static final long RECHECK_MS = 500;
    private static final long ORDINARY_EVIDENCE_MS = 1_500;
    static final long SCAN_MAX_AGE_MS = 1_000;
    private static final long BACK_COOLDOWN_MS = 800;
    private static final long PAUSE_DELAY_MS = 30_000;
    private static final long PAUSE_TOTAL_MS = PAUSE_DELAY_MS + 300_000;
    private static final int MAX_LATCHES = 16;
    private final Map<Integer, Entry> attempted = new LinkedHashMap<>();
    private boolean enabled;
    private long pauseStarts = -1;
    private long pauseEnds = -1;
    private long lastBack = -BACK_COOLDOWN_MS;

    private static final class Entry {
        final String target;
        long ordinarySince = -1;

        Entry(String target) { this.target = target; }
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
        for (Entry entry : attempted.values()) entry.ordinarySince = -1;
    }

    boolean observe(long now, String target, int window, ProbePolicy.Surface surface) {
        if (!enabled || isPaused(now) || !ProbePolicy.supports(target) || window < 1) return false;
        Entry entry = attempted.get(window);
        if (entry != null && !target.equals(entry.target)) entry = null;
        // An unavailable read cannot prove departure or contradict a recent complete read.
        if (surface == null) return false;
        if (surface == ProbePolicy.Surface.ORDINARY) {
            if (entry != null) {
                // Only a second complete read without either viewer marker can release the latch.
                if (!hasOrdinaryEvidence(entry, now)) entry.ordinarySince = now;
                else if (now - entry.ordinarySince >= RECHECK_MS) attempted.remove(window);
            }
            return false;
        }
        if (entry != null) {
            entry.ordinarySince = -1;
            return false;
        }
        if (!surface.isViewer() || retryAfterBack(now) > 0) return false;
        if (attempted.size() >= MAX_LATCHES) attempted.remove(attempted.keySet().iterator().next());
        attempted.put(window, new Entry(target)); // Latch even if Android rejects Back.
        lastBack = now;
        return true;
    }

    long retryAfterBack(long now) { return Math.max(0, BACK_COOLDOWN_MS - (now - lastBack)); }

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
}
