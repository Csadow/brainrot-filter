# Brainrot Filter

An Android project to block YouTube Shorts and Instagram Reels inside the official apps without blocking regular videos, posts, or messages. The first pilot is a manually installed APK tested on a Samsung Galaxy A35. Browser filtering and iPhone are out of scope.

See the [development plan](docs/DEVELOPMENT.md) for milestones and release criteria.

## Current build: diagnostics only

Brainrot Probe does not change or block anything. It samples visible resource IDs, parent relationships, and screen bounds in the app you select, on demand. It labels experimental Shorts and Reels matches based on resource-ID pairs from the Galaxy A35 samples. It does not read captions, messages, descriptions, URLs, or screenshots and has no network permission. Results are displayed locally and not written to disk by the app.

### Build and install

With JDK 17 and Android SDK Platform 33 / Build Tools 35.0.0 (with `ANDROID_HOME` set):

```sh
./scripts/test-probe.sh
./scripts/build-probe.sh
adb install -r build/brainrot-probe-debug.apk
```

For builders using system build tools, `ANDROID_JAR` can supply the platform jar and `ANDROID_D8_JAR` can supply a standalone D8 jar. The generated key and APK stay under the ignored `build/` directory. This is a debug-signed APK, not a release.

### Test on a phone

1. Install the APK on Android 13 or newer. Open **Brainrot Probe**, then enable its service in Accessibility settings. If Android restricts sideloaded accessibility services, review the permission before allowing it from Brainrot Probe’s App info menu. Disable the service when finished.
2. Start a sample for YouTube or Instagram, switch to the test screen within 12 seconds, leave it open until the timer elapses, then return to the probe. A blank or truncated result is useful to report.
3. Take separate samples of YouTube Home with a Shorts shelf, a Shorts viewer, and a regular video. On Instagram, sample a feed with a Reel preview, a Reels viewer, a regular post, and the inbox.
4. Copy the result as text before taking another sample. `Row` and `Parent` show nesting (`-1` is the root); bounds are in screen pixels. `-` means the node has no usable app-owned ID. Note whether the viewer rule matched. Include the surface label and Android/One UI and app versions, not screenshots or account names. Clear the samples after recording them.
