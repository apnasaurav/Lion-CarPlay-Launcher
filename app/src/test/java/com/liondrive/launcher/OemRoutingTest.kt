package com.liondrive.launcher

import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.view.View
import com.liondrive.launcher.PrefsManager.AppSlot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class OemRoutingTest {
    private val app = RuntimeEnvironment.getApplication()
    private val prefs = PrefsManager(app)
    private val music = ComponentName("com.hcn.AutoMediaPlayer", "com.hcn.MediaActivity.MusicPlayerUiActivity")
    private val video = ComponentName("com.hcn.AutoMediaPlayer", "com.hcn.MediaActivity.VideoPlayerUiActivity")
    private val btMusic = ComponentName("com.autochips.bluetooth", "com.autochips.bluetooth.BtMusicActivity")
    private val pairing = ComponentName("com.autochips.bluetooth", "com.autochips.bluetooth.MainBluetoothActivity")
    private val carPlay = ComponentName(
        "com.hcn.carplayapp", "com.hcn.carplayapp.activity.CarplayAppDevicesActivity"
    )

    @Test
    fun sharedPackagesAndIncorrectBindingsCannotSwapStockScreens() {
        install(music, launcher = true)
        install(video)
        install(btMusic, launcher = true)
        install(pairing)
        prefs.setBoundPackage(AppSlot.MUSIC, btMusic.packageName)
        prefs.setBoundPackage(AppSlot.BT_MUSIC, music.packageName)
        prefs.setBoundPackage(AppSlot.VIDEO, video.packageName)
        prefs.setBoundPackage(AppSlot.BLUETOOTH, pairing.packageName)

        launch(AppSlot.MUSIC, music)
        launch(AppSlot.BT_MUSIC, btMusic)
        launch(AppSlot.VIDEO, video)
        launch(AppSlot.BLUETOOTH, pairing)

        val custom = ComponentName("test.video", Activity::class.java.name)
        install(custom, launcher = true)
        prefs.setBoundPackage(AppSlot.VIDEO, custom.packageName)
        launch(AppSlot.VIDEO, custom)
    }

    @Test
    fun missingOrPrivatePlayersNeverSubstituteVideoPairingOrAnotherPlayer() {
        install(video, launcher = true)
        install(pairing, launcher = true)
        install(music, exported = false)
        var failures = 0
        AppLauncherHelper.launchSlot(app, prefs, AppSlot.MUSIC) { failures++ }
        AppLauncherHelper.launchSlot(app, prefs, AppSlot.BT_MUSIC) { failures++ }
        assertEquals(2, failures)
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test
    fun heroUsesA2dpConnectionEvenWhenNothingIsPlaying() {
        install(music)
        val manager = checkNotNull(app.getSystemService(BluetoothManager::class.java))
        val adapter = shadowOf(checkNotNull(manager.adapter))
        adapter.setState(BluetoothAdapter.STATE_ON)
        adapter.setProfileConnectionState(BluetoothProfile.A2DP, BluetoothProfile.STATE_CONNECTED)

        var missing = false
        AppLauncherHelper.launchHeroMusicPlayer(app, prefs) { missing = true }
        assertTrue(missing)
        assertNull(shadowOf(app).nextStartedActivity)

        install(btMusic)
        AppLauncherHelper.launchHeroMusicPlayer(app, prefs) { error("Missing Bluetooth player") }
        assertNext(btMusic)
        adapter.setProfileConnectionState(BluetoothProfile.A2DP, BluetoothProfile.STATE_DISCONNECTED)
        AppLauncherHelper.launchHeroMusicPlayer(app, prefs) { error("Missing local player") }
        assertNext(music)
    }

    @Test
    fun nativeMapsPreferAnInstalledLauncherThenGeoAndKeepQuickRouteData() {
        val geo = ComponentName("test.maps", Activity::class.java.name)
        val waze = ComponentName("com.waze", Activity::class.java.name)
        val google = ComponentName("com.google.android.apps.maps", "com.google.android.maps.MapsActivity")
        install(geo, geo = true)
        prefs.setBoundPackage(AppSlot.MAPS, "test.uninstalled")
        assertEquals("geo:0,0", launch(AppSlot.MAPS, geo).dataString)
        install(waze, launcher = true)
        launch(AppSlot.MAPS, waze)
        install(google, launcher = true)
        launch(AppSlot.MAPS, google)

        prefs.setBoundPackage(AppSlot.MAPS, geo.packageName)
        launch(AppSlot.MAPS, geo)
        AppLauncherHelper.launchNavigation(app, prefs, "A & B", "Home") { error("Address lost") }
        assertEquals("geo:0,0?q=A%20%26%20B", assertNext(geo).dataString)
    }

    @Test
    fun pickerAndLegacyCarPlayUseVerifiedDevicesActivityWithoutLauncherFilter() {
        val alternative = ComponentName(carPlay.packageName, Activity::class.java.name)
        install(alternative)
        launch(AppSlot.CARPLAY, alternative)
        install(carPlay)
        assertNull(app.packageManager.getLaunchIntentForPackage(carPlay.packageName))
        val entry = AppLauncherHelper.loadLaunchableApps(app).single { it.packageName == carPlay.packageName }
        assertEquals(carPlay.className, entry.activityName)
        launch(AppSlot.CARPLAY, carPlay)
        prefs.setBoundPackage(AppSlot.CARPLAY, entry.packageName)
        launch(AppSlot.CARPLAY, carPlay)
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test
    fun selectedComponentWinsOverLauncherAndPackageOnlyReassignmentRestoresNormalLaunch() {
        val launcher = ComponentName(carPlay.packageName, Activity::class.java.name)
        val bridge = ComponentName("com.zjinnova.zlink", Activity::class.java.name)
        install(launcher, launcher = true)
        install(carPlay)
        install(bridge, launcher = true)
        prefs.setBoundPackage(AppSlot.CARPLAY, carPlay.packageName, carPlay.className)
        launch(AppSlot.CARPLAY, carPlay)
        prefs.setBoundPackage(AppSlot.CARPLAY, carPlay.packageName)
        launch(AppSlot.CARPLAY, launcher)
        prefs.setBoundPackage(AppSlot.CARPLAY, bridge.packageName)
        assertEquals(Intent.ACTION_MAIN, launch(AppSlot.CARPLAY, bridge).action)
        prefs.setBoundPackage(AppSlot.ANDROID_AUTO, bridge.packageName, bridge.className)
        launch(AppSlot.ANDROID_AUTO, bridge)
        prefs.setBoundPackage(AppSlot.CARPLAY, null)
        launch(AppSlot.CARPLAY, launcher)
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test
    fun ambiguousCarPlayFirmwareOffersOnlyPublicScreensForManualSelection() {
        val first = ComponentName(carPlay.packageName, Activity::class.java.name)
        val second = ComponentName(carPlay.packageName, MainActivity::class.java.name)
        install(first)
        install(second)
        install(ComponentName(carPlay.packageName, SettingsActivity::class.java.name), exported = false)
        assertProjectionUnavailable(AppSlot.CARPLAY)
        val entries = AppLauncherHelper.loadLaunchableApps(app, forSlot = AppSlot.CARPLAY)
            .filter { it.packageName == carPlay.packageName }
        assertEquals(setOf(first.className, second.className), entries.map { it.activityName }.toSet())
        assertEquals(2, entries.map { it.label }.distinct().size)
        val selected = entries.single { it.activityName == second.className }
        prefs.setBoundPackage(AppSlot.CARPLAY, selected.packageName, selected.activityName)
        launch(AppSlot.CARPLAY, second)
    }

    @Test
    fun oemProjectionWithoutKnownEntryRequiresAnUnambiguousAccessibleActivity() {
        val androidAuto = ComponentName("com.autochips.aautoapp", Activity::class.java.name)
        install(androidAuto)
        launch(AppSlot.ANDROID_AUTO, androidAuto)
        val other = ComponentName(androidAuto.packageName, MainActivity::class.java.name)
        install(other)
        assertProjectionUnavailable(AppSlot.ANDROID_AUTO)
        prefs.setBoundPackage(AppSlot.ANDROID_AUTO, other.packageName, other.className)
        launch(AppSlot.ANDROID_AUTO, other)
    }

    @Test
    fun onlyAMissingProjectionPackageRequestsThePicker() {
        var pickers = 0
        AppLauncherHelper.launchSlot(app, prefs, AppSlot.CARPLAY) { pickers++ }
        assertEquals(1, pickers)
        assertEquals(
            app.getString(R.string.msg_not_found, AppSlot.CARPLAY.displayName),
            ShadowToast.getTextOfLatestToast()
        )

        shadowOf(app.packageManager).addOrUpdateReceiver(ActivityInfo().apply {
            packageName = carPlay.packageName
            name = BroadcastReceiver::class.java.name
            exported = true
        })
        assertProjectionUnavailable(AppSlot.CARPLAY)
        install(carPlay)
        launch(AppSlot.CARPLAY, carPlay)
    }

    @Test
    fun inaccessibleBindingDoesNotSubstituteAnotherBridgeOrOpenThePicker() {
        install(ComponentName("com.zjinnova.zlink", Activity::class.java.name), launcher = true)
        prefs.setBoundPackage(AppSlot.CARPLAY, carPlay.packageName, carPlay.className)
        install(carPlay, exported = false)
        assertProjectionUnavailable(AppSlot.CARPLAY)
        install(carPlay, enabled = false)
        assertProjectionUnavailable(AppSlot.CARPLAY)
        install(carPlay, permission = android.Manifest.permission.BIND_NOTIFICATION_LISTENER_SERVICE)
        assertProjectionUnavailable(AppSlot.CARPLAY)
        install(carPlay)
        app.packageManager.setApplicationEnabledSetting(
            carPlay.packageName, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP
        )
        assertProjectionUnavailable(AppSlot.CARPLAY)
    }

    @Test
    fun projectionRequiresManualChoiceEvenIfBoundAndHandlingGeo() {
        val androidAuto = ComponentName("com.autochips.aautoapp", Activity::class.java.name)
        install(carPlay, geo = true)
        install(androidAuto, launcher = true, exported = false)
        prefs.setBoundPackage(AppSlot.CARPLAY, carPlay.packageName, carPlay.className)
        prefs.setBoundPackage(AppSlot.MAPS, carPlay.packageName)
        var prompts = 0
        AppLauncherHelper.launchSlot(app, prefs, AppSlot.MAPS, { prompts++ }) { error("Unexpected picker") }
        assertEquals(1, prompts)
        assertNull(shadowOf(app).nextStartedActivity)

        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val dialog = NavPhonePromptDialog(
            controller.get(),
            onSelectCarPlay = { launch(AppSlot.CARPLAY, carPlay) },
            onSelectAndroidAuto = { error("Private activity selected") }
        )
        try {
            dialog.show()
            assertFalse(dialog.requireViewById<View>(R.id.btn_nav_android_auto).isEnabled)
            assertTrue(dialog.requireViewById<View>(R.id.btn_nav_carplay).performClick())
            assertFalse(dialog.isShowing)
        } finally {
            dialog.dismiss()
            controller.pause().stop().destroy()
        }
    }

    private fun assertProjectionUnavailable(slot: AppSlot) {
        assertNull(AppLauncherHelper.projectionLaunchIntent(app, prefs, slot))
        AppLauncherHelper.launchSlot(app, prefs, slot) { error("Unexpected picker") }
        assertEquals(
            app.getString(R.string.msg_projection_unavailable, slot.displayName),
            ShadowToast.getTextOfLatestToast()
        )
        assertNull(shadowOf(app).nextStartedActivity)
    }

    private fun install(
        component: ComponentName,
        launcher: Boolean = false,
        geo: Boolean = false,
        exported: Boolean = true,
        enabled: Boolean = true,
        permission: String? = null
    ) {
        val pm = shadowOf(app.packageManager)
        pm.addOrUpdateActivity(ActivityInfo().apply {
            packageName = component.packageName
            name = component.className
            this.enabled = enabled
            this.exported = exported
            this.permission = permission
        })
        if (launcher) {
            pm.addIntentFilterForActivity(component, IntentFilter(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            })
        }
        if (geo) {
            pm.addIntentFilterForActivity(component, IntentFilter(Intent.ACTION_VIEW).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
                addDataScheme("geo")
            })
        }
    }

    private fun launch(slot: AppSlot, expected: ComponentName): Intent {
        AppLauncherHelper.launchSlot(app, prefs, slot, { error("Unexpected phone prompt") }) {
            error("Missing $slot")
        }
        return assertNext(expected)
    }

    private fun assertNext(expected: ComponentName): Intent {
        val intent = checkNotNull(shadowOf(app).nextStartedActivity)
        assertEquals(expected, intent.component)
        assertTrue(intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        return intent
    }
}
