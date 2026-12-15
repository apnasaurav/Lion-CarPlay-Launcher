package com.liondrive.launcher

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.DialogInterface
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Looper
import android.os.UserManager
import android.provider.Settings
import androidx.appcompat.app.AlertDialog
import androidx.viewpager2.widget.ViewPager2
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowSettings
import org.robolectric.shadows.ShadowToast
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w1024dp-h600dp-land-mdpi")
class LauncherStartupTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val main get() = shadowOf(Looper.getMainLooper())

    @Before
    fun prepare() {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        ShadowSettings.setCanDrawOverlays(true)
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        shadowOf(app.getSystemService(UserManager::class.java)!!).setUserUnlocked(true)
    }

    @Test
    fun homeIntentAndRecreationReturnToTheDashboardWithoutClearingPreferences() {
        val prefs = PrefsManager(app)
        prefs.setHomeAddress("Saved destination")
        var controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            main.idleFor(Duration.ofMillis(64))
            val pager = controller.get().requireViewById<ViewPager2>(R.id.view_pager)
            pager.setCurrentItem(2, false)
            controller.newIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
            assertEquals(0, pager.currentItem)
            pager.setCurrentItem(1, false)
            val state = Bundle()
            controller.pause().saveInstanceState(state).stop().destroy()
            controller = Robolectric.buildActivity(MainActivity::class.java).setup(state)
            main.idleFor(Duration.ofMillis(64))
            assertEquals(0, controller.get().requireViewById<ViewPager2>(R.id.view_pager).currentItem)
            assertEquals("Saved destination", prefs.getHomeAddress())
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun overlaySettingsAreOptInCheckedOnReturnAndNeverPromptedTwice() {
        ShadowSettings.setCanDrawOverlays(false)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val dialog = ShadowDialog.getLatestDialog() as AlertDialog
            assertTrue(dialog.isShowing)
            val activity = shadowOf(controller.get())
            assertNull(activity.peekNextStartedActivity())
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
            main.idleFor(Duration.ofMillis(48))
            val request = activity.nextStartedActivityForResult.intent
            assertEquals(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, request.action)
            assertEquals("package:${app.packageName}", request.dataString)
            ShadowSettings.setCanDrawOverlays(true)
            activity.receiveResult(request, Activity.RESULT_CANCELED, null)
            main.idleFor(Duration.ofMillis(48))
            assertEquals(app.getString(R.string.overlay_enabled), ShadowToast.getTextOfLatestToast())
            ShadowSettings.setCanDrawOverlays(false)
            controller.pause().stop().restart().resume().postResume()
            main.idleFor(Duration.ofMillis(48))
            assertFalse(ShadowDialog.getShownDialogs().any { it.isShowing })
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun bootWaitsForUnlockAndRespectsTheSelectedHome() {
        val receiver = BootWakeReceiver()
        val user = shadowOf(app.getSystemService(UserManager::class.java)!!)
        user.setUserUnlocked(false)
        receiver.onReceive(app, Intent(Intent.ACTION_LOCKED_BOOT_COMPLETED))
        receiver.onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertNull(shadowOf(app).nextStartedActivity)
        user.setUserUnlocked(true)
        receiver.onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        val launched = shadowOf(app).nextStartedActivity
        assertEquals(ComponentName(app, MainActivity::class.java), launched.component)
        assertTrue(launched.hasCategory(Intent.CATEGORY_HOME))
        assertTrue(launched.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        app.packageManager.setComponentEnabledSetting(
            launched.component!!, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP
        )
        receiver.onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test
    fun aLegacySystemWakeIsDelayedAndLaunchesOnlyOnce() {
        val wake = Intent(app, BootWakeReceiver::class.java).setAction("com.autochips.quickboot.POWERON")
        app.sendBroadcast(wake)
        main.idleFor(Duration.ofMillis(1499))
        assertNull(shadowOf(app).nextStartedActivity)
        main.idleFor(Duration.ofMillis(1))
        assertEquals(ComponentName(app, MainActivity::class.java), shadowOf(app).nextStartedActivity.component)
        main.idleFor(Duration.ofSeconds(2))
        assertNull(shadowOf(app).nextStartedActivity)
    }
}
