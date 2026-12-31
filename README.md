# Brainrot Filter

An Android project to block YouTube Shorts and Instagram Reels inside the official apps without blocking regular videos, posts, or messages. The first pilot is a manually installed APK tested on a Samsung Galaxy A35. Browser filtering and iPhone are out of scope.

See the [development plan](docs/DEVELOPMENT.md) for milestones and release criteria.

## Current build: viewer-blocking prototype (0.8)

Blocking is off by default. When opted in, Brainrot Probe uses experimental resource-ID pairs from Galaxy A35 samples to recognize open Shorts and Reels viewers and attempt one Back per confirmed entry. Unknown, truncated, stale, or obscured windows are left alone. Tabs and feed previews are untouched. This is not the pilot release.

Version 0.8 keeps the existing explicit opt-in and pause settings. Upgrading from 0.3 still requires opting in. Brainrot Probe saves that choice and pause timing in private on-device settings. When Android reconnects the service and the Accessibility permission is still granted, it restores the choice and any remaining pause. The pause uses elapsed time within a boot, including sleep, and the device clock to account for time across a reboot. A pause is discarded if the rebooted clock is earlier than the request. The app status distinguishes armed, off, paused, sampling, and not armed.

After Back, the service briefly rechecks the foreground window without relying on more events. Two complete ordinary reads at least 500 ms apart can rearm a same-window viewer. A faster re-entry can also qualify if one complete ordinary read is followed by a confirmed viewer with a different outer accessibility node, and a fresh check confirms that viewer again. Retries are bounded, and the 800 ms minimum between Back attempts is unchanged. An unavailable read cannot rearm; a partial viewer match clears departure evidence and never triggers Back. If Android exposes no intervening ordinary screen or reuses the same node after a brief departure, a rapid reopen may be indistinguishable and is left alone. This change has local regression coverage; it has not been verified on a phone.

If a target event is delivered but the live read is stale, incomplete, or unavailable, the service can make one additional fresh read within two seconds of that event's delivery when no other read is already scheduled. The retry still needs current foreground and viewer evidence, and never retries a rejected Back. An independent foreground watcher covers missing events: when the service is armed, the screen is awake and unlocked, and no pause or diagnostic is active, it checks about every 2.5 seconds outside a recognized target and 1.1 seconds in one when no faster accessibility check is running. Other apps get only a foreground window and root ownership check, with no tree traversal. This is a fallback, not an instant block; a brief transition can go unseen between checks. **Live checks** shows the latest decision and in-memory counts for this service session, with no screen text, resource IDs, or other UI data. Open Brainrot Probe after a miss to read those counts without starting a manual sample.

Live checks use package, window and visible resource-ID signals, not node text, descriptions, or screenshots. The original timed diagnostic still reports IDs, parent relationships and bounds for the selected app and suspends blocking until the sample finishes or is cancelled. There are no network or storage permissions. Diagnostic results are held in memory only.

### Build and install

With JDK 17 and Android SDK Platform 33 / Build Tools 35.0.0 (with `ANDROID_HOME` set):

```sh
./scripts/test-probe.sh
./scripts/test-service.sh
./scripts/build-probe.sh
adb install -r build/brainrot-probe-debug.apk
```

For builders using system build tools, `ANDROID_JAR` can supply the platform jar and `ANDROID_D8_JAR` can supply a standalone D8 jar. The generated key and APK stay under the ignored `build/` directory. To update a previously installed probe, point `PROBE_DEBUG_KEYSTORE` at the original probe debug key when building. If it is unavailable, a newly signed APK cannot replace the old install: uninstall the old probe before installing the new one, then enable its Accessibility service again. This is a debug-signed APK, not a release.

### Test on a phone

1. Install the APK on Android 13 or newer. Open **Brainrot Probe**, then enable its service in Accessibility settings. If Android restricts sideloaded accessibility services, review the permission before allowing it from Brainrot Probe’s App info menu. Disable the service when finished.
2. With blocking off, confirm both viewers open normally. Return to Brainrot Probe and tap **Turn on viewer blocking**. Try both viewers from a tab, a feed entry, and a shared link. Expect one Back and a short toast when a match is acted on. Wait on the destination screen before reopening; repeat from each tab at least six times and check no second Back occurs without reopening. Note any playback before detection.
3. Try six rapid reopens in each app, including reopening as soon as Back lands. Record misses and any extra Back. Check that a regular YouTube video, Instagram post and inbox, the keyboard, and dialogs are not backed out of. Rapidly switch away from a viewer and check the new app is not backed out of either.
4. Tap **Request 5-minute pause (30-second wait)**. Blocking should continue during the wait, allow viewers for five minutes, then resume. Check cancelling a request and resuming early. Repeat with the phone locked across expiry.
5. Recreate the service or reboot and unlock the phone without changing its Accessibility setting. Confirm **Armed** returns for an explicit opt-in, a pending or active pause keeps its original timing, and explicit opt-out stays off. With the Accessibility service disabled in Android settings, the status must not show armed and neither app should be blocked.
6. To diagnose a miss, start a sample for YouTube or Instagram, switch within 12 seconds, leave the screen open until the timer elapses, then return to the probe. Copy the result before sampling again. `Row` and `Parent` show nesting (`-1` is the root); bounds are in screen pixels; `-` means no usable app-owned ID. Report viewer/control surface, Android/One UI and app versions, and whether the rule matched, not screenshots or account names. Clear the sample afterwards.
