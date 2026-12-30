# Brainrot Filter

Block YouTube Shorts and Instagram Reels inside the official mobile apps without blocking regular videos, posts, or messages. Browser extensions are out of scope.

## First milestone: Android prototype

- Test whether an opt-in [Android AccessibilityService](https://developer.android.com/reference/android/accessibilityservice/AccessibilityService) can reliably recognize the Shorts and Reels viewers and cover them or send the user back without blocking the whole app.
- Verify on a real device: in-app tabs, feed entries, shared links, and regular videos, posts, and messages. Check what can be blocked before playback and document surfaces that cannot reliably be filtered, such as previews in mixed feeds.
- Scope the service to YouTube and Instagram. Process UI signals on-device without storing or transmitting screen content, and let users disable the service at any time.
- Review [Google Play AccessibilityService requirements](https://support.google.com/googleplay/android-developer/answer/10964491) before planning distribution.

## iPhone

Not in the first milestone. Apple's [Screen Time shielding APIs](https://developer.apple.com/documentation/managedsettings/shieldsettings) can shield whole apps, not individual tabs or feeds inside the official YouTube or Instagram apps. Whole-app blocking would not meet this project's goal.

## Status

Project setup only. The filter is not implemented or tested on a phone yet.
