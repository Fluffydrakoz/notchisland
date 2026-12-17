# Notch Island 2.1

A Dynamic-Island-style overlay for Android camera cut-outs.

**What changed from 1.0**
- No more Accessibility service. The island now needs only *Display over other apps* (one switch, opened for you).
- Guided setup screen that detects what's done and opens the exact settings page.
- Spring-physics island: morphs, overshoots, squishes on press, swipe up to dismiss.
- Polished motion: staggered pop-in of icons/text, light comet racing round the border, ripples, charging sparks, count-up numbers, shimmer sweep, auto-dismiss hairline, rubber-band swipe, idle "alive" wiggle, long-press the island for a multilingual "hello".
- Live activities: charging bolt, low battery, notifications, now-playing with equalizer (stays compact while music plays).
- 5 colour themes, auto-detect notch, live preview in the app.
- No internet permission, no third-party libraries.

## Build the APK
**A. GitHub (no Android Studio):** push this folder to a GitHub repo -> Actions -> *Build APK* -> download the `NotchIsland-apk` artifact.

**B. Android Studio:** File -> Open this folder -> Build -> Build APK(s).

**C. Terminal (JDK 17 + Android SDK + Gradle 8.7):** `gradle :app:assembleDebug` -> `app/build/outputs/apk/debug/`.

## Install
Uninstall the old Notch Island first (different signing key). Then install, open the app and follow the 3 steps.
