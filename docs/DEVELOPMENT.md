# Development plan

**Target:** a manually installed Android APK for two testers, starting on a Samsung Galaxy A35. Filter inside the official YouTube and Instagram apps, without root or modified clients. Browser extensions, iOS and store distribution are outside the pilot.

## 1. Measure what the apps expose

Build an opt-in accessibility probe. For each test surface, collect only visible, app-owned Android resource IDs for the selected app, in memory for one timed sample. Do not collect node text, content descriptions, screenshots, URLs, or account information. The probe takes no action in other apps and has no network permission.

On the Galaxy A35, record Android/One UI version and the app versions. Sample each surface separately, including ordinary screens as controls. Repeat after cold start and after returning from the background; check the other tester's device before freezing rules. Treat absent or ambiguous IDs as inconclusive, not a match. If IDs alone are insufficient, evaluate narrowly scoped structural signals on-device. Do not infer a viewer from a generic tab or feed label.

## 2. Block confirmed viewers

Create per-app classifiers from confirmed signals. Fail open on unknown trees and act only for a confirmed foreground window. Send Back once per viewer entry and show a brief explanation. Verify taps, shared links, and in-app navigation. Check that prompts, keyboards, and ordinary playback do not trigger Back. Record any visible or audible playback before detection.

## 3. Hide or cover entry points

Test the native tabs and mixed-feed previews separately. Prefer targeted accessibility overlays for stable, correctly bounded controls; Android does not let this app remove another app's views. Recompute bounds as the UI moves, and remove covers immediately when the window, layout, or filter state changes. Do not cover adjacent posts or controls. If the feed cannot be covered safely, stop and report the gap rather than call viewer-only blocking ready.

## 4. Add the pause and package the pilot

Require 30 seconds before granting a five-minute pause. Cancel pending requests cleanly and resume automatically, including after the screen is locked. Test expiration and process restarts. Explain permissions during onboarding and leave Android's normal service-disable control available. Package a test APK and document installation and verification.

## Release gate

Both official apps must pass on the test devices: their short-video tabs and feed previews are hidden or covered, opening a viewer sends the user back, and ordinary YouTube videos and Instagram posts and messages still work. Also test scrolling, rotation, direct links, pause expiry, and disabling the service. Unknown app versions are unsupported until checked. The diagnostic APK is not the filter.
