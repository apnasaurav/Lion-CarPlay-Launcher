# LionDrive OEM integration report

**Current build:** Android 9 release built and checked; signing deferred by request.
See [release results and changes](#release-results-and-changes) and
[installation instructions](./README.md#install-and-check-on-the-maruti-suzuki-head-unit).

Phase 0 baseline, before changing the launcher. The read-only [StockHome](./reference/StockHome)
extract contains a [manifest](./reference/StockHome/AndroidManifest.xml), 16 compiled XML
resources and [extracted strings](./reference/StockHome/extracted_actions.txt). No separate
ZIP, decompiled method bodies or `res/values/strings.xml` were supplied in this workspace.
The manifest identifies `com.android.launcher3`, version `40.2606011755`, with a system UID.
LionDrive is a normal app, not a replacement system package.

## Component evidence

Android SDK `aapt dump xmltree` paired the `packageName` and `className` attributes of
each `favorite` in [public](./reference/StockHome/res/xml/public_default_workspace.xml)
and [overseas](./reference/StockHome/res/xml/public_overseas_default_workspace.xml).
These are verified shortcut targets, **not** proof that the installed build exports them
or that an accessory is connected. The entries specify no launch flags, extra keys or
values. Resolve the exact component on the device before use. A string alone does not
verify an intent contract.

| Component | Verified package / class or evidence | Required intent/action | Implementation status at audit |
|---|---|---|---|
| Navigation | Overseas: `com.google.android.apps.maps` / `com.google.android.maps.MapsActivity`. Public: `com.autonavi.amapauto` / `com.autonavi.auto.remote.fill.UsbFillActivity`. | Favorites only; the latter is not proof of a navigation entry point. Generic 5x5 workspace lists `android.intent.action.MAIN` with `android.intent.category.APP_MAPS`. | LionDrive uses projection heuristics, native apps and `geo:`. Prefer a resolvable native handler or the existing phone prompt when projection cannot be confirmed. |
| CarPlay | Connection-related CarPlay service strings only. `com.hcn.carplayapp` / `com.hcn.carplayapp.activity.CarplayAppDevicesActivity` not verified. | No connection query, navigation action or payload verified. | Current activity candidate and process/car-mode heuristics do not establish connection. |
| Android Auto | `com.autochips.aautoapp` occurs in strings (line 479); `com.autochips.aautoapp.AAutoActivity` not verified. | No connection query or navigation action verified. | Same limitation as CarPlay. |
| Local music | Both: `com.hcn.AutoMediaPlayer` / `com.hcn.MediaActivity.MusicPlayerUiActivity` | Separate audio favorite; generic 5x5 workspace also lists `android.intent.category.APP_MUSIC`. | Existing helper tries an unverified `MainActivity` first. Prefer the verified audio target, not video, EQ or Bluetooth. |
| Bluetooth music | Both: `com.autochips.bluetooth` / `com.autochips.bluetooth.BtMusicActivity` | Separate Bluetooth music favorite. | Existing explicit target matches. Handle absence without substituting the pairing screen. |
| Bluetooth pairing | Both: `com.autochips.bluetooth` / `com.autochips.bluetooth.MainBluetoothActivity` | Bluetooth front door; direct pairing extras unknown. | Current helper matches activity names heuristically. Standard Bluetooth settings are a fallback. |
| DSP / EQ | No matching favorite or verified EQ activity. | No OEM action verified. | Existing component guesses are unconfirmed. Android's audio-effect control panel or sound settings are fallbacks. |
| Video | Both: `com.hcn.AutoMediaPlayer` / `com.hcn.MediaActivity.VideoPlayerUiActivity` | Separate video favorite. | Existing first choice matches. Avoid falling back to an arbitrary activity in the shared package. |
| Car settings | Both: `com.hcn.autosetting` / `com.hcn.autosetting.ui.SettingActivity` | Separate from `com.android.settings` / `com.android.settings.Settings`. | Existing first choice matches; Android settings are the generic fallback. |
| ColorLED | String literals `com.hcn.autosetting.ui.LedActivity` and `com.hcn.illuminationcolor.MainActivity` (lines 70, 123). | Package/class pairing, flags and extras unverified. | Existing candidates require runtime resolution or manual binding. |
| Radio / gallery | Both: `com.hcn.autoradio` / `com.hcn.autoradio.RadioMain` and `com.hcn.gallery` / `com.hcn.gallery.ui.ImageScanActivity`. | Separate favorites. | Existing first choices match. No frequency protocol verified. |
| Boot / ACC wake | No boot or quick-boot receiver in the supplied OEM manifest. | No OEM wake action, priority, flags or extras established. | Current LionDrive receiver is not evidence of OEM support. See below. |

## Home, receivers and permissions

The OEM manifest (lines 108-185) exports `com.android.launcher3.Launcher` with
`singleTask`, empty task affinity, `clearTaskOnLaunch`, `stateNotNeeded` and
`resumeWhilePausing`. Its `android.intent.action.MAIN` filter lists `HOME`, `DEFAULT`,
`MONKEY` and `LAUNCHER_APP` under `android.intent.category`; a second filter handles
`android.intent.action.ALL_APPS` with `DEFAULT`.

The only declared receivers are:

| Receiver under `com.android.launcher3` | Action | Receiver permission |
|---|---|---|
| `InstallShortcutReceiver` | `com.android.launcher.action.INSTALL_SHORTCUT` | `com.android.launcher.permission.INSTALL_SHORTCUT` (enabled via resource) |
| `SessionCommitReceiver` | `android.content.pm.action.SESSION_COMMITTED` | None declared |
| `AppWidgetsRestoredReceiver` | `android.appwidget.action.APPWIDGET_HOST_RESTORED` | None declared |

No explicit priority, `exported` value or `directBootAware` flag is set on these
receivers. The OEM requests `android.permission.RECEIVE_BOOT_COMPLETED`,
`android.permission.SYSTEM_ALERT_WINDOW` and `android.permission.SYSTEM_OVERLAY_WINDOW`.
Permission declarations alone do not demonstrate boot delivery or a need for overlays.
The system UID, `media.permission.ACCESS_RECEPTION_SERVICE` and
`hcn.permission.WLClient_SERVICE` are not portable app capabilities.

[LionDrive's receiver](./app/src/main/java/com/liondrive/launcher/BootWakeReceiver.kt)
handles `android.intent.action.BOOT_COMPLETED`, `android.intent.action.LOCKED_BOOT_COMPLETED`,
`android.intent.action.USER_PRESENT`, `android.intent.action.QUICKBOOT_POWERON`,
`com.htc.intent.action.QUICKBOOT_POWERON` and `com.autochips.quickboot.POWERON`.
None are evidenced as stock receiver filters here. Its `NEW_TASK`, `RESET_TASK_IF_NEEDED`,
`SINGLE_TOP` flags and 1500 ms retry belong to LionDrive, not the OEM extract. Default
Home selection is the portable startup path. Verify ACC delivery and pre-unlock behavior
on the head unit before relying on them.

## Media evidence and boundaries

The string dump contains `com.autochips.autobt.action.BLUETOOTH_CALLBACK` (49),
`com.autochips.autobt.action.LOCAL_CALLBACK` (104),
`com.autochips.bluetooth.avrcpct.profile.action.REMOTE_RC_FEATURES` (252) and
`com.autochips.bluetooth.avrcpct.profile.extra.FEATURES_VALUE` (157). The last two
names do not establish a playback-state broadcast, its value type or the extra/action
pairing. Neither OEM playback extras nor the OEM media-key dispatch code are available.
[LionDrive](./app/src/main/java/com/liondrive/launcher/MediaControlHelper.kt) already
dispatches down/up events through `AudioManager.dispatchMediaKeyEvent`. Its optional
media-session access uses notification access, not a proprietary service.

The [Gradle settings](./settings.gradle.kts) include only `:app`. The reference is outside
all app source sets and is not a dependency. Keep it read-only and check the built APK
for reference files and stock classes; repeat the check for the final release.

## Phase 1 checkpoint

Gradle 8.7, JDK 17 and Android Build Tools 34.0.0 built `:app:assembleDebug`.
The debug APK (`app/build/outputs/apk/debug/app-debug.apk`, 4,748,392 bytes) uses
`com.liondrive.launcher.debug`, min SDK 26 and target SDK 28. `apksigner` verified
its v2 debug signature. Archive and DEX inspection found no stock reference files,
OEM implementations or test classes. All 18 reference file hashes were unchanged.
Release assembly, signing and installation are deferred until Phase 5.

All six `:app:testDebugUnitTest` cases passed on Robolectric API 28. These cover
lock and reacquisition, rejected fixes, trip statistics, stale callbacks, the
600 ms speed reset, parked stillness, walking/running effects, page visibility
and reflection cadence (7 and 21 pulses in two seconds at 5 and 100 km/h).
The screen tests rendered at 1024x600 and 1280x720 mdpi. `:app:lintDebug` reported
66 warnings and no errors. Only the three original PNGs were supplied. Additional
poses, sustained device frame rate, real satellite reception and OEM behavior
remain unverified on hardware.

### File inventory

| Change | Files |
|---|---|
| Added | [This report](./OEM_INTEGRATION.md), [LionMotionView.kt](./app/src/main/java/com/liondrive/launcher/LionMotionView.kt), [keep_lion.xml](./app/src/main/res/raw/keep_lion.xml) |
| Added tests | [GpsSpeedControllerTest.kt](./app/src/test/java/com/liondrive/launcher/GpsSpeedControllerTest.kt), [SlideHeroTest.kt](./app/src/test/java/com/liondrive/launcher/SlideHeroTest.kt) |
| Updated configuration and documentation | [.gitignore](./.gitignore), [README.md](./README.md), [app/build.gradle.kts](./app/build.gradle.kts) (test dependencies only) |
| Updated Kotlin | [GpsSpeedController.kt](./app/src/main/java/com/liondrive/launcher/GpsSpeedController.kt), [MainActivity.kt](./app/src/main/java/com/liondrive/launcher/MainActivity.kt), [LionEffectsView.kt](./app/src/main/java/com/liondrive/launcher/LionEffectsView.kt), [SpeedometerGaugeView.kt](./app/src/main/java/com/liondrive/launcher/SpeedometerGaugeView.kt) |
| Updated resources | [slide_hero.xml](./app/src/main/res/layout/slide_hero.xml), [bg_ampm_badge.xml](./app/src/main/res/drawable/bg_ampm_badge.xml), [bg_pill_speed_unit.xml](./app/src/main/res/drawable/bg_pill_speed_unit.xml), [dot_gps_locked.xml](./app/src/main/res/drawable/dot_gps_locked.xml) |
| Removed | None |

## Integrated behavior after Phase 1

The audit above describes the original files. The following behavior supersedes
the corresponding baseline entries.

### Media, navigation and cards

- The head-unit screenshot shows **Apple CarPlay** under `com.hcn.carplayapp`.
  The previous picker saved only the package even when it had found a specific
  activity with no launcher icon. Projection assignments now store the activity
  with the package. Clearing or replacing a binding clears the previous activity.
  The tile and phone prompt share the same resolver. For an unassigned or
  package-only binding it checks the normal launcher, then looks for the supplied
  `com.hcn.carplayapp.activity.CarplayAppDevicesActivity` candidate in the
  installed package. It checks enabled state, exported access and required
  permission before launching. If that candidate is absent, one accessible OEM
  activity can be used automatically. Where several screens are possible, hold
  the tile and choose the correct screen; the launcher does not guess. An
  inaccessible installed bridge is no longer reported as missing. The screenshot
  does not establish the actual exported activity or phone connection state.
- Local Music and BT Music are fixed to the two distinct stock favorites listed
  above. The hero checks `BluetoothProfile.A2DP` connection state, not whether
  audio is currently audible. Missing or inaccessible players report an error
  instead of opening the other player, pairing, EQ, video or a picker. Existing
  saved bindings for these two fixed destinations remain stored but inactive.
  Video and pairing default to their own stock favorites. Explicit launches use
  `FLAG_ACTIVITY_NEW_TASK`; standard app launches also use
  `FLAG_ACTIVITY_RESET_TASK_IF_NEEDED`. These are LionDrive flags, not recovered
  OEM requirements. No vendor extras were inferred.
- A Play/Pause press dispatches `KEYCODE_MEDIA_PLAY_PAUSE` once as down/up through
  `AudioManager`. Repeated presses within 600 ms are ignored. Previous and Next
  dispatch their own key pairs. A media session can seed the initial state;
  neither session polling nor `isMusicActive` can overwrite the selected state.
  The started activity listens for `com.android.music.metachanged` (optional
  `title`/`track`, `artist`, `album`), `com.android.music.playstatechanged`
  (Boolean `playing`) and `android.bluetooth.a2dp.profile.action.PLAYING_STATE_CHANGED`
  (`BluetoothProfile.EXTRA_STATE`, `STATE_PLAYING` or `STATE_NOT_PLAYING`).
  Missing metadata is not a pause. Existing radio and vendor listeners remain
  best effort; no OEM-specific state payload was verified.
- The navigation card and Open Maps share one route. No supplied API verifies
  that a phone is connected, so projection is **manual only**. A configured native
  handler can take precedence over Google Maps, Waze and other `geo:0,0` handlers.
  Home/Work use `google.navigation:q=...` or `geo:0,0?q=...` with an encoded
  destination. With no native app the phone prompt disables unavailable choices.
  Process lists, car UI mode and installed packages are not connection signals.
- The bottom row has three equally weighted 0dp cards with 12dp gaps.
  All 17 tiles now use their static XML outlines and normal touch feedback.
  There is no animated border overlay or per-tile animation loop.

### GPS and weather

Valid `GPS_PROVIDER` locations drive the dashboard even if a receiver reports
fewer than four satellites. Satellite counts are acquisition hints, not a reason
to discard a position. The first usable position is available for weather during
motion warm-up. If speed is missing, the launcher can use displacement and elapsed
time between consecutive accepted fixes. Repeated zero readings without speed
accuracy require displacement beyond the combined position uncertainties. A new
stop, stale position or implausible jump is not used to infer motion. Weather
requests distinguish waiting for a position, fetching and a failed download.

### Boot and permissions

- Home, app entry, resume and wake select page 0 without restoring a saved page
  or clearing preferences. Set LionDrive as the default Home app. The receiver
  is non-exported, direct-boot aware and holds no credentials. Locked boot waits
  for `BOOT_COMPLETED` and an unlocked user before launching credential-backed UI.
  The activity launch is `MAIN` + `HOME`, targeted at `MainActivity`, with
  `FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_RESET_TASK_IF_NEEDED`.
- The three existing quick-boot actions above remain **unverified compatibility
  hints** for system delivery. Each uses a single 1500 ms deferred attempt with
  a bounded `goAsync()` lifetime. The old unconditional second launch and
  `USER_PRESENT` trigger were removed: ordinary unlocks must not take over another
  app. Actual ACC dispatch needs the head unit. No vendor priority was added.
- `RECEIVE_BOOT_COMPLETED` covers standard boot. `SYSTEM_ALERT_WINDOW` supports
  an optional one-time settings explanation; no overlay window is created.
  The user can decline. The result is checked with `Settings.canDrawOverlays`,
  not the result code. Android 9 does not require this permission for normal
  Home startup. On Android 10+ without special access the receiver leaves
  background startup to Android. `BLUETOOTH` supports API 28; access to connection
  state on API 31+ is guarded by `BLUETOOTH_CONNECT`.
- Android references: [Direct Boot](https://developer.android.com/privacy-and-security/direct-boot),
  [implicit broadcast exceptions](https://developer.android.com/develop/background-work/background-tasks/broadcasts/broadcast-exceptions),
  [background activity starts](https://developer.android.com/guide/components/activities/background-starts).

### Artwork

The new white-background [rising pose](./lion_rise.png) uses the original seated
and walking art as references. Only its [transparent 550x296 sprite](./app/src/main/res/drawable-nodpi/ic_lion_rise.png)
is packaged. All four pose PNGs are unchanged. The follow-up animation uses
articulated legs, torso weight transfer and tail motion rather than moving a
single static pose. Walking continues through 20 km/h; sprinting starts at
21 km/h with 6.5 footfalls per second and reaches 10.5 at 100 km/h. The two
dashboard badges share the gait threshold. A confirmed stop updates the readout immediately and lets
the lion settle for 450 ms before it stops requesting frames. The optional
MP4 and numbered frame sequence are not included.

## Release results and changes

Gradle 8.7 and JDK 17 passed `:app:testDebugUnitTest`, `:app:lintDebug` and
`:app:assembleRelease`, including release lint, R8 and resource shrinking.
Android lint reported **0 errors and 57 warnings**. All **34 tests**
passed on Robolectric API 28, none skipped: 6 GPS, 8 dashboard rendering, 4 media,
11 routing, 1 weather and 4 startup tests. The tests exercise 600 ms debounce, key
pairs, explicit state and malformed broadcasts, resting waveform, A2DP routing,
missing/private players, map fallback, overlay settings return, Home restoration,
locked boot and delayed wake. CarPlay tests cover picking and opening a bridge
without a launcher filter, old package-only bindings, multiple public screens
and inaccessible targets. The animation checks include the transition from
20 to 21 km/h and back, cadence at medium and high speeds, alternating paw
contacts, settling and signal loss mid-rise. A one-satellite coordinate-only
route drove both speed labels to 36 km/h, produced an east heading and moved
the gauge and lion. All three idle pages stayed visually still. The weather
test used controlled HTTP responses; it did not contact the live service.
Test broadcasts do not prove delivery by the car.

| Artifact | Status |
|---|---|
| `app/build/outputs/apk/release/app-release-unsigned.apk` | 1,566,929 bytes; `com.liondrive.launcher` 1.0.0 (1), min SDK 26, target SDK 28; `zipalign` passed. All four lion drawables survived shrinking. |
| Release signature | **Unsigned as requested.** Verified with `apksigner`. Before installation, run [Sign-Release.ps1](./Sign-Release.ps1) using the configured release environment; it signs and verifies before publishing `LionLauncher-release.apk`. |

Unsigned SHA-256: `23709F9818C0B4E737E472B309F58D9A0BCFFE311E90AB69332714A9EFA9702F`.
All 410 APK entries were checked against the reference files and white source
art. No reference files, signing keys, test classes or OEM code were packaged.
The dashboard layout, gauge and four original lion textures remain unchanged.

### Files changed after the Phase 1 checkpoint

| Change | Files |
|---|---|
| Updated positioning and weather | [GpsSpeedController.kt](./app/src/main/java/com/liondrive/launcher/GpsSpeedController.kt), [WeatherService.kt](./app/src/main/java/com/liondrive/launcher/WeatherService.kt), [GpsSpeedControllerTest.kt](./app/src/test/java/com/liondrive/launcher/GpsSpeedControllerTest.kt) |
| Added artwork | [lion_rise.png](./lion_rise.png), [ic_lion_rise.png](./app/src/main/res/drawable-nodpi/ic_lion_rise.png) |
| Follow-up motion | Added [LionGait.kt](./app/src/main/java/com/liondrive/launcher/LionGait.kt); updated [LionMotionView.kt](./app/src/main/java/com/liondrive/launcher/LionMotionView.kt) and [LionEffectsView.kt](./app/src/main/java/com/liondrive/launcher/LionEffectsView.kt) |
| Added tooling | [Sign-Release.ps1](./Sign-Release.ps1), [gradlew](./gradlew), [gradlew.bat](./gradlew.bat), [gradle-wrapper.jar](./gradle/wrapper/gradle-wrapper.jar); existing wrapper properties unchanged |
| Added tests | [WeatherServiceTest.kt](./app/src/test/java/com/liondrive/launcher/WeatherServiceTest.kt), [LauncherStartupTest.kt](./app/src/test/java/com/liondrive/launcher/LauncherStartupTest.kt), [MediaPlaybackTest.kt](./app/src/test/java/com/liondrive/launcher/MediaPlaybackTest.kt), [OemRoutingTest.kt](./app/src/test/java/com/liondrive/launcher/OemRoutingTest.kt) |
| Updated launcher and startup | [AndroidManifest.xml](./app/src/main/AndroidManifest.xml), [BootWakeReceiver.kt](./app/src/main/java/com/liondrive/launcher/BootWakeReceiver.kt), [MainActivity.kt](./app/src/main/java/com/liondrive/launcher/MainActivity.kt), [MainPagerAdapter.kt](./app/src/main/java/com/liondrive/launcher/MainPagerAdapter.kt), [PrefsManager.kt](./app/src/main/java/com/liondrive/launcher/PrefsManager.kt), [SettingsActivity.kt](./app/src/main/java/com/liondrive/launcher/SettingsActivity.kt) |
| Updated media and routing | [AppLauncherHelper.kt](./app/src/main/java/com/liondrive/launcher/AppLauncherHelper.kt), [AppPickerDialog.kt](./app/src/main/java/com/liondrive/launcher/AppPickerDialog.kt), [MediaControlHelper.kt](./app/src/main/java/com/liondrive/launcher/MediaControlHelper.kt), [AudioWaveView.kt](./app/src/main/java/com/liondrive/launcher/AudioWaveView.kt), [NavPhonePromptDialog.kt](./app/src/main/java/com/liondrive/launcher/NavPhonePromptDialog.kt) |
| Updated resources, tests and docs | [activity_main.xml](./app/src/main/res/layout/activity_main.xml), [slide_media_hub.xml](./app/src/main/res/layout/slide_media_hub.xml), [strings.xml](./app/src/main/res/values/strings.xml), [SlideHeroTest.kt](./app/src/test/java/com/liondrive/launcher/SlideHeroTest.kt), [README.md](./README.md), [this report](./OEM_INTEGRATION.md) |
| Removed files | `GlowingBentoBorderView.kt`, `GlowingBorderDrawable.kt` and `GlowingBorderTest.kt`; idle pages are checked in the dashboard tests. |

### Hardware sign-off

Install only the verified signed APK via FAT32 USB while parked. Select LionDrive
as Home, then check the actual cold start and ACC cycle, GPS lock and signal loss,
paired phone media, wired and wireless projection, navigation fallback and OEM tiles.
The head unit was not available here. Neither automatic projection detection
nor vendor wake delivery can be certified from this extract.
