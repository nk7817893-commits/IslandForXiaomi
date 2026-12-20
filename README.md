# Air Capsule (HyperOS 1 Edition)

A Kotlin Android application (minSdk 26, targetSdk 34) replicating Realme UI 7.0's pure AMOLED Air Capsule, engineered to survive Xiaomi HyperOS 1 aggressive background killing.

## Features
- **HyperOS 1 Anti-Kill Architecture**
  - Decoupled overlay rendered strictly inside `AirCapsuleAccessibilityService` via `WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY`.
  - `android:stopWithTask="false"` on all services.
  - `KeepAliveForegroundService` (`foregroundServiceType="specialUse"`) with `AlarmManager` 100ms revival in `onTaskRemoved()` / `onDestroy()`.
  - `BootCompletedReceiver` for reboot, app update, and unlock recovery.
- **Phone Call Capsule**
  - Detects incoming (`CALL_STATE_RINGING`) and active/outgoing (`CALL_STATE_OFFHOOK`) calls via `TelephonyCallback` (API 31+) with `PhoneStateListener` fallback (API 26–30) and broadcast fallback.
  - Instant strict timer reset (`removeCallbacksAndMessages(null)`, reset to `00:00`, immediate hide) when `CALL_STATE_IDLE` fires.
  - Expanded card with working **End Call** (`TelecomManager.endCall()`) and **Speakerphone Toggle** (`AudioManager`).
- **Live Media / Music Capsule**
  - `NotificationListenerService` + `MediaSessionManager`.
  - Displayed **only** when `PlaybackState.STATE_PLAYING`.
  - Expanded card with album art, title, live progress timing (`current / total`), and working **Previous / Play-Pause / Next** transport controls.
- **Torch & Hotspot Capsules (Strictly No Wi-Fi)**
  - **Torch:** `CameraManager.TorchCallback` + **Turn Off Torch** (`setTorchMode(cameraId, false)`).
  - **Hotspot:** `android.net.wifi.WIFI_AP_STATE_CHANGED` broadcast + quick disable / Tethering settings button.
  - Zero Wi-Fi listeners, states, or capsules.
- **Multi-Activity Horizontal Swipe**
  - Simultaneous live activities sit inside a `ViewPager2` for smooth horizontal swiping in both collapsed pill and expanded card modes.
- **Realme UI 7.0 Visual Design**
  - Pure AMOLED black (`#000000`) with subtle `#222222` border, spring-physics expand/collapse animations around the center punch-hole camera, and live X / Y / Size calibration sliders in `MainActivity`.

## Build via GitHub Actions
Push this repository to GitHub — `.github/workflows/build-apk.yml` automatically sets up JDK 17, Android SDK, and Gradle 8.7, compiles `app/build/outputs/apk/debug/app-debug.apk`, and uploads it as a downloadable workflow artifact.

## Build in Android Studio
Open the project root folder in Android Studio Ladybug / Koala+ and click **Run** or **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
