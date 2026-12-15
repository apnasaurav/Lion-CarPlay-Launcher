# LionDrive Car Launcher

Lightweight, dark-mode Android Car Launcher built in pure Kotlin with standard Android XML layouts and `ViewPager2`, targeting Android 9.0 (`targetSdk = 28`, `minSdk = 26`, `compileSdk = 34`) for 9-inch landscape car head units (`1024x600` and `1280x720`).

## Features
- **Slide 1 — Hero Drive & Glance (50% / 50% Split):**
  - GPS speedometer with a 500 ms requested interval. A four-satellite report or the first usable GPS position starts a five-second warm-up that skips the first three fixes for motion. Android route playback works even if only one satellite is reported. The location provider supplies speed and bearing; recent, sufficiently separated GPS positions can supply missing measurements. The 20 m accuracy filter and stationary-spike protection remain active. After 2.5 seconds without an accepted fix the speed returns to zero over 600 ms.
  - [LionMotionView](./app/src/main/java/com/liondrive/launcher/LionMotionView.kt) walks at 2–20 km/h. At 21 km/h it transitions into a sprint and both badges switch to Sport. The stride, forward lean and airflow intensify as speed increases up to 100 km/h. The GPS readout shows a confirmed stop immediately; the lion settles into its seated pose over 450 ms and then stays completely still.
  - Tap the clock to toggle 12h/24h format. Weather can use the first valid position without waiting for motion. Open-Meteo readings are cached for offline display. If a request fails, tap the weather tile to retry; automatic retries wait at least one minute.
- **Slide 2 — Media and projection:**
  - The large player opens Bluetooth music when A2DP is connected, otherwise the local player. The separate Music tile always selects USB/SD audio.
  - Play/Pause ignores repeated taps for 600 ms. Controls update immediately; explicit playback broadcasts can correct them. The active-audio flag does not override a pause.
  - Tap CarPlay or Android Auto to open the installed bridge. If needed, hold the tile and select the app once. For the HCN unit, choose **Apple CarPlay** (`com.hcn.carplayapp`). The picker remembers the selected screen, including OEM screens without an app-drawer icon. To reset the binding, hold the tile and choose **Clear Assignment**. Opening the bridge does not establish a phone connection.
- **Slide 3 — Navigation and vehicle controls:**
  - The navigation card and Open Maps button share native Maps/Waze/geo-handler resolution. Without a verified projection-session contract, phone projection is a manual choice rather than a guess. Hold Home or Work to edit a destination.
  - Bluetooth pairing and BT Music have separate targets. Car Settings, Connections and Video share the bottom row equally.
- **App binding:** Hold a configurable tile to assign an installed app. Local and Bluetooth music are fixed OEM destinations. Previously saved bindings for these two tiles are ignored, not deleted.
- All 17 cards have static outlines with normal tap feedback. A new Home launch or wake returns to the dashboard.

To check route playback on the Android emulator, install the debug APK, enable
location, grant precise location access, then play a moving route in **Extended
controls → Location → Routes**. Keep it running past the five-second warm-up.
Coordinate-only routes need two accepted points after warm-up. Weather also
requires an internet connection for the first reading.

## Slide 1 artwork and checks

The [gait renderer](./app/src/main/java/com/liondrive/launcher/LionGait.kt) uses
the original 680×382 walk and run textures. It moves each paw through a ground
contact and swing, bends the legs, shifts weight between the hips and shoulders,
and lets the tail follow. Speed changes adjust cadence over 300 ms without
restarting the stride. The cyan reflection pulses once per footfall, four times
per complete gait cycle. The airflow fades with the transition into and out of a gallop.

The transparent `ic_lion_rise` transition pose is included. The white-background
source [lion_rise.png](./lion_rise.png) stays outside the APK. Optional additional
`drawable-nodpi` poses are `ic_lion_walk_2` and `ic_lion_run_2`.
For a numbered PNG sequence, use `ic_lion_frame_00` through `ic_lion_frame_39`:
00–07 for rising, 08–23 for walking and 24–39 for running. Missing frames are skipped;
supplied cycles blend adjacent frames, including the loop seam. Without additional
artwork the original poses use the articulated gait. Keep the original texture crops
and aspect ratios when editing the artwork: the joints are aligned to those pixels.

Run `.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug` from the project directory
with JDK 17. The API 28 Robolectric checks are test-only. For the
verified stock shortcut targets and hardware limitations, see the [OEM integration report](./OEM_INTEGRATION.md).

## Build and sign the release on Windows

Use JDK 17, the included Gradle 8.7 wrapper, Android SDK Platform 34 and Build Tools 34.0.0. Point
`ANDROID_HOME` at the SDK. Without local Gradle signing properties, `.\gradlew.bat :app:assembleRelease`
produces `app\build\outputs\apk\release\app-release-unsigned.apk`. This is **not installable**.

Keep the existing release keystore private. In the same local PowerShell session, supply
`LIONDRIVE_STORE_PASSWORD` through your secure environment. Set `LIONDRIVE_KEY_PASSWORD`
only for a separate private-key password, and `LIONDRIVE_KEY_ALIAS` only if needed.
Run `.\Sign-Release.ps1` from `ScreenUI`. It uses the SDK's `apksigner` and only publishes
`app\build\outputs\apk\release\LionLauncher-release.apk` after signature verification.
Do not put secrets in commands, files or chat. Do not substitute a debug or new key for an update.

## Install and check on the Maruti Suzuki head unit

1. With the vehicle parked, copy only the verified `LionLauncher-release.apk` to a FAT32 USB drive.
2. Open it from the head unit's File Manager and install. Select **LionDrive Launcher** as the default Home app in Android Settings.
3. Allow precise GPS if desired. The one-time **Display over other apps** explanation is optional. To change it later, open **Settings → Apps & Notifications → See All Apps → LionDrive Launcher → Advanced → Display over other apps**.
4. If the head unit provides Battery Optimization and suspends the launcher, select **Don't optimize** for LionDrive.
5. Verify cold boot, ACC sleep/wake, GPS, music, pairing, projection and vehicle tiles on the actual unit. The stock extract does not establish vendor quick-boot delivery or phone connection APIs.
