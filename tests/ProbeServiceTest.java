package io.github.csadow.brainrotfilter;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.accessibility.AccessibilityEvent;

public final class ProbeServiceTest {
    private static long wallNow = 1_900_000_000_000L;

    public static void main(String[] args) {
        ProbeService first = new ProbeService();
        first.onServiceConnected();
        expectArmed(first, false, "a connection with no opt-in remains passive");
        ProbeService.toggleBlocking();
        expectArmed(first, true, "explicit opt-in arms live events and windows");
        first.onUnbind(null);
        first.onDestroy();

        ProbeService replacement = new ProbeService(() -> wallNow);
        replacement.onServiceConnected();
        expectArmed(replacement, true, "saved opt-in rearms a freshly created service");
        expectStatus("armed");
        if (!ProbeService.blockingStatus().contains("no target check yet")) {
            throw new AssertionError("A fresh binding should distinguish armed from having received a target");
        }
        testPauseRecreation(replacement);
        testPauseAfterBoot();
        AccessibilityService.acceptDynamicInfo = false;
        ProbeService rejected = reconnect(null);
        expectArmed(rejected, false, "a rejected live configuration is not armed");
        expectStatus("not armed (opt-in saved; live Accessibility configuration unavailable)");
        rejected.onDestroy();
        AccessibilityService.acceptDynamicInfo = true;
        Settings.Secure.enabledServices = "example.other/.Service";
        ProbeService revoked = reconnect(null);
        expectArmed(revoked, false, "saved opt-in cannot override missing permission");
        Settings.Secure.enabledServices = "io.github.csadow.brainrotfilter/.ProbeService";
        ProbeService restored = reconnect(revoked);
        ProbeService.toggleBlocking();
        expectArmed(restored, false, "explicit opt-out disarms the service");
        ProbeService disabled = reconnect(restored);
        expectArmed(disabled, false, "opt-out survives recreation");
        expectStatus("off");
        disabled.onDestroy();
        expectStatus("not armed (Accessibility service disconnected)");
        System.out.println("Probe service recreation checks passed.");
    }

    private static void testPauseRecreation(ProbeService service) {
        SystemClock.now = 50_000;
        ProbeService.togglePause();
        SystemClock.now = 70_000;
        service = reconnect(service);
        expectPause(false, 10_000, "pending pause keeps its original start on recreation");
        expectStatus("armed (pause pending)");
        SystemClock.now = 80_000;
        expectPause(true, 300_000, "pause starts exactly 30 seconds after request");
        expectStatus("paused");
        SystemClock.now = 90_000;
        service = reconnect(service);
        expectPause(true, 290_000, "active pause keeps its original expiry on recreation");
        SystemClock.now = 380_000;
        service = reconnect(service);
        expectPause(false, 0, "expired pause does not restart on recreation");
        ProbeService.arm(ProbePolicy.YOUTUBE);
        expectStatus("suspended for manual diagnostic");
        ProbeService.discard();
        expectStatus("armed");
        ProbeService.togglePause();
        ProbeService.togglePause();
        service = reconnect(service);
        expectPause(false, 0, "cancelling a pending pause persists");
        ProbeService.togglePause();
        SystemClock.now += 30_000;
        ProbeService.togglePause();
        service = reconnect(service);
        expectPause(false, 0, "resuming early persists");
        ProbeService.togglePause();
        ProbeService.toggleBlocking();
        ProbeService.toggleBlocking();
        service = reconnect(service);
        expectPause(false, 0, "opting out clears any pause before opting back in");
        service.onDestroy();
    }

    private static void testPauseAfterBoot() {
        ProbeService service = reconnect(null);
        SystemClock.now = 500_000;
        ProbeService.togglePause();
        wallNow += 60_000;
        SystemClock.now = 5_000;
        Settings.Global.bootCount++;
        service = reconnect(service);
        expectPause(true, 270_000, "new boot restores the active pause without restarting its timer");
        wallNow += 600_000;
        SystemClock.now += 10_000;
        service = reconnect(service);
        expectPause(true, 260_000, "post-boot reconnect uses elapsed time despite a wall clock change");
        Settings.Global.bootCount++;
        SystemClock.now = 7_000;
        service = reconnect(service);
        expectPause(false, 0, "new boot after wall deadline does not revive an expired pause");
        ProbeService.togglePause();
        wallNow -= 60_000;
        Settings.Global.bootCount++;
        service = reconnect(service);
        expectPause(false, 0, "wall clock earlier than the request cannot extend a pause");
        service.onDestroy();
    }

    private static ProbeService reconnect(ProbeService previous) {
        if (previous != null) previous.onDestroy();
        ProbeService next = new ProbeService(() -> wallNow);
        next.onServiceConnected();
        return next;
    }

    private static void expectStatus(String state) {
        String actual = ProbeService.blockingStatus().split("\n", 2)[0];
        if (!actual.equals("Viewer blocking: " + state + ".")) throw new AssertionError(actual);
    }

    private static void expectPause(boolean paused, long remaining, String label) {
        if (ProbeService.isPaused() != paused || ProbeService.pauseRemaining() != remaining) {
            throw new AssertionError(label + ": paused=" + ProbeService.isPaused()
                    + ", remaining=" + ProbeService.pauseRemaining());
        }
    }

    private static void expectArmed(ProbeService service, boolean expected, String label) {
        AccessibilityServiceInfo info = service.getServiceInfo();
        int liveTypes = AccessibilityEvent.TYPE_WINDOWS_CHANGED
                | AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED;
        int liveFlag = AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
        if (ProbeService.blockingEnabled() != expected
                || (info.eventTypes & liveTypes) != (expected ? liveTypes : 0)
                || (info.flags & liveFlag) != (expected ? liveFlag : 0)) {
            throw new AssertionError(label + ": events=" + info.eventTypes + ", flags=" + info.flags);
        }
    }
}
