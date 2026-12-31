# Brainrot Filter

An Android project to block YouTube Shorts and Instagram Reels inside the official apps without blocking regular videos, posts, or messages. The first pilot is a manually installed APK tested on a Samsung Galaxy A35. Browser filtering and iPhone are out of scope.

See the [development plan](docs/DEVELOPMENT.md) for milestones and release criteria.

## Current build: viewer-blocking prototype (0.3)

Blocking is off by default. When opted in, Brainrot Probe uses experimental resource-ID pairs from Galaxy A35 samples to recognize open Shorts and Reels viewers and attempt one Back per confirmed entry. Unknown, truncated, stale, or obscured windows are left alone. Tabs and feed previews are untouched. This is not the pilot release.

Live checks use package, window and visible resource-ID signals, not node text, descriptions, or screenshots. The original timed diagnostic still reports IDs, parent relationships and bounds for the selected app and suspends blocking until the sample finishes or is cancelled. There are no network or storage permissions, and no results or settings are written to disk by the app.

### Build and install

With JDK 17 and Android SDK Platform 33 / Build Tools 35.0.0 (with `ANDROID_HOME` set):

```sh
./scripts/test-probe.sh
./scripts/build-probe.sh
adb install -r build/brainrot-probe-debug.apk
```

For builders using system build tools, `ANDROID_JAR` can supply the platform jar and `ANDROID_D8_JAR` can supply a standalone D8 jar. The generated key and APK stay under the ignored `build/` directory. To update a previously installed probe, point `PROBE_DEBUG_KEYSTORE` at the original probe debug key when building. If it is unavailable, a newly signed APK cannot replace the old install: uninstall the old probe before installing the new one, then enable its Accessibility service again. This is a debug-signed APK, not a release.

### Test on a phone

1. Install the APK on Android 13 or newer. Open **Brainrot Probe**, then enable its service in Accessibility settings. If Android restricts sideloaded accessibility services, review the permission before allowing it from Brainrot Probe’s App info menu. Disable the service when finished.
2. With blocking off, confirm both viewers open normally. Return to Brainrot Probe and tap **Turn on viewer blocking**. Try both viewers from a tab, a feed entry, and a shared link. Expect one Back and a short toast when a match is acted on. Wait on the destination screen before reopening; check no second Back occurs without reopening. Note any playback before detection.
3. Check that a regular YouTube video, Instagram post and inbox, the keyboard, and dialogs are not backed out of. Rapidly switch away from a viewer and check the new app is not backed out of either.
4. Tap **Request 5-minute pause (30-second wait)**. Blocking should continue during the wait, allow viewers for five minutes, then resume. Repeat with the phone locked across expiry, and verify cancelling a request, resuming early, and disabling the service. Reconnecting the service starts with blocking off.
5. To diagnose a miss, start a sample for YouTube or Instagram, switch within 12 seconds, leave the screen open until the timer elapses, then return to the probe. Copy the result before sampling again. `Row` and `Parent` show nesting (`-1` is the root); bounds are in screen pixels; `-` means no usable app-owned ID. Report viewer/control surface, Android/One UI and app versions, and whether the rule matched, not screenshots or account names. Clear the sample afterwards.
