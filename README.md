# MCPE Control Overlay

Floating, editable on-screen controls for Minecraft Bedrock that inject real keyboard/mouse events.

## Build the APK
- **GitHub (no local setup):** push this folder to a repo -> Actions -> "Build APK" -> download `mcpe-overlay-debug-apk`.
- **Android Studio:** open the folder, let it sync, Build > Build APK(s). (Gradle 8.9, JDK 17, SDK 35.)
- **CLI:** install Gradle 8.9 + Android SDK 35, run `gradle assembleDebug`; APK is in `app/build/outputs/apk/debug/`.

## Setup on the phone
1. Install Shizuku and start it (wireless debugging or root), then open the app and grant Shizuku permission.
2. Grant "Display over other apps".
3. Tap "Launch Overlay & Open Minecraft". Use the MENU bubble: Edit/Lock, HUD, Profile, Cursor, Stop.

## Notes
- Not compiled or run on a device yet. Expect small fixes on first build.
- Key and mouse injection needs Shizuku. The Accessibility fallback can only dispatch taps/swipes (Android does not let accessibility services inject KeyEvents).
- Camera look sends relative mouse motion, which only moves the view if Bedrock holds pointer capture. Verify on your device.
- JSON layouts use this app's own schema, not PojavLauncher's.
