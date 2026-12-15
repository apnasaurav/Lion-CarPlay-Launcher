package com.liondrive.launcher

import android.Manifest
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.widget.TextView
import androidx.viewpager2.widget.ViewPager2
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowLocationManager
import org.robolectric.shadows.ShadowSettings
import java.time.Duration
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w1024dp-h600dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SlideHeroTest {
    private lateinit var controller: ActivityController<MainActivity>
    private lateinit var manager: ShadowLocationManager
    private lateinit var lion: LionMotionView
    private lateinit var effects: LionEffectsView
    private lateinit var speed: TextView

    @Before
    fun launch() {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        ShadowSettings.setCanDrawOverlays(true)
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION
        )
        // Keep the activity's weather client offline during location tests.
        PrefsManager(app).saveCachedWeatherJson(
            PrefsManager.CachedWeatherJson(
                """{"current":{"temperature_2m":20}}""", "Test", System.currentTimeMillis(), 0.0, 0.0
            )
        )
        controller = Robolectric.buildActivity(MainActivity::class.java)
        val activity = controller.get()
        manager = shadowOf(activity.getSystemService(LocationManager::class.java)!!)
        manager.setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        controller.setup()
        advance(50)
        lion = activity.requireViewById(R.id.iv_lion)
        effects = activity.requireViewById(R.id.lion_effects)
        speed = activity.requireViewById(R.id.tv_speed)
        assertEquals(275, lion.width)
        assertEquals(148, lion.height)
        assertEquals(1, activity.requireViewById<TextView>(R.id.tv_trip_metrics).lineCount)
        assertEquals(1, activity.requireViewById<TextView>(R.id.tv_gps_status).lineCount)
        assertEquals(1, manager.getLocationRequests(LocationManager.GPS_PROVIDER).size)
    }

    @After
    fun close() {
        if (::controller.isInitialized) controller.pause().stop().destroy()
    }

    @Test
    fun aOneSatelliteRouteDrivesTheGaugeLionCompassAndNavigationSpeed() {
        val activity = controller.get()
        val gauge = activity.requireViewById<SpeedometerGaugeView>(R.id.speed_gauge)
        val parkedGauge = gauge.snapshot()
        val parkedLion = lion.snapshot()
        manager.satellites(used = 1, visible = 1)
        warmUp()
        fix(null, 0.0)
        advance(1000)
        fix(null, 0.00009)
        advance(500)
        assertEquals("36", speed.text.toString())
        assertEquals("36", activity.requireViewById<TextView>(R.id.tv_s3_nav_speed).text.toString())
        assertEquals("GPS LOCKED • 1 SAT • COMPASS E", activity.requireViewById<TextView>(R.id.tv_gps_status).text.toString())
        assertFalse(parkedGauge.sameAs(gauge.snapshot()))
        assertFalse(parkedLion.sameAs(lion.snapshot()))
    }

    @Test
    fun idlePagesStayVisuallyStillAndTheClockRemainsTappable() {
        val activity = controller.get()
        val pager = activity.requireViewById<ViewPager2>(R.id.view_pager)
        repeat(checkNotNull(pager.adapter).itemCount) { page ->
            pager.setCurrentItem(page, false)
            advance(550)
            val before = pager.snapshot()
            advance(750)
            assertTrue("Unexpected animation on idle page ${page + 1}", before.sameAs(pager.snapshot()))
        }
        pager.setCurrentItem(MainPagerAdapter.PAGE_HERO, false)
        val prefs = PrefsManager(activity)
        val was24Hour = prefs.is24HourFormat()
        activity.requireViewById<View>(R.id.card_clock).performClick()
        assertEquals(!was24Hour, prefs.is24HourFormat())
    }

    @Test
    fun staleReadoutDecaysWhileTheLionSettlesAndBothStopRedrawing() {
        assertScreenSize(1024, 600)
        val gauge = controller.get().requireViewById<SpeedometerGaugeView>(R.id.speed_gauge)
        val parkedGauge = gauge.snapshot()
        val parked = lion.snapshot()
        val reflection = effects.snapshot()
        warmUp()
        fix(64, 0.0)
        assertEquals("64", speed.text.toString())
        assertTrue(parked.sameAs(lion.snapshot()))
        advance(225)
        val rising = lion.snapshot()
        assertFalse(parked.sameAs(rising))
        advance(275)
        assertFalse(rising.sameAs(lion.snapshot()))
        assertFalse(parkedGauge.sameAs(gauge.snapshot()))
        assertTrue(effects.hasStreaks())
        advance(1999)
        assertEquals("64", speed.text.toString())
        advance(301)
        assertTrue(speed.text.toString().toInt() in 20..44)
        assertFalse(parked.sameAs(lion.snapshot()))
        advance(170)
        assertTrue(parked.sameAs(lion.snapshot()))
        advance(160)
        assertEquals("0", speed.text.toString())
        assertTrue(parkedGauge.sameAs(gauge.snapshot()))
        assertTrue(reflection.sameAs(effects.snapshot()))
        shadowOf(lion).clearWasInvalidated()
        shadowOf(effects).clearWasInvalidated()
        advance(750)
        assertFalse(shadowOf(lion).wasInvalidated())
        assertFalse(shadowOf(effects).wasInvalidated())
    }

    @Test
    @Config(qualifiers = "w1280dp-h720dp-land-mdpi")
    fun walkAt20BlendsIntoSprintAt21AndARealStopSettlesWithoutDelayingTheReadout() {
        assertScreenSize(1280, 720)
        val activity = controller.get()
        val state = activity.requireViewById<TextView>(R.id.tv_state_badge)
        val driveMode = activity.requireViewById<TextView>(R.id.tv_drive_mode_badge)
        val parked = lion.snapshot()
        val reflection = effects.snapshot()
        warmUp()
        fix(20, 0.0)
        advance(550)
        assertEquals(activity.getString(R.string.state_cruising), state.text.toString())
        assertEquals(activity.getString(R.string.drive_mode_cruising), driveMode.text.toString())
        val walking = lion.snapshot()
        assertFalse(parked.sameAs(walking))
        assertFalse(effects.hasStreaks())
        assertFalse(reflection.sameAs(effects.snapshot()))
        fix(21, 0.0001)
        assertTrue(walking.sameAs(lion.snapshot()))
        assertFalse(effects.hasStreaks())
        advance(550)
        assertEquals(activity.getString(R.string.state_sport), state.text.toString())
        assertEquals(activity.getString(R.string.drive_mode_sport), driveMode.text.toString())
        assertTrue(effects.hasStreaks())
        val pager = controller.get().requireViewById<ViewPager2>(R.id.view_pager)
        pager.setCurrentItem(MainPagerAdapter.PAGE_MEDIA_HUB, false)
        val offscreen = lion.snapshot()
        advance(175)
        assertTrue(offscreen.sameAs(lion.snapshot()))
        pager.setCurrentItem(MainPagerAdapter.PAGE_HERO, false)
        advance(100)
        val inStride = lion.snapshot()
        fix(0, 0.0001)
        assertEquals("0", speed.text.toString())
        assertTrue(inStride.sameAs(lion.snapshot()))
        advance(225)
        val settling = lion.snapshot()
        assertFalse(inStride.sameAs(settling))
        assertFalse(parked.sameAs(settling))
        advance(245)
        assertTrue(parked.sameAs(lion.snapshot()))
        assertTrue(reflection.sameAs(effects.snapshot()))
        advance(700)
        assertTrue(parked.sameAs(lion.snapshot()))
        assertTrue(reflection.sameAs(effects.snapshot()))
    }

    @Test
    fun walkingTransfersWeightBetweenMovingPawsInsteadOfBouncingTheWholeImage() {
        warmUp()
        fix(5, 0.0)
        advance(480)
        val image = Bitmap.createBitmap(lion.width, lion.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        val front = mutableListOf<Int>()
        val rear = mutableListOf<Int>()
        fun footprint(range: IntRange): Int? = range.firstOrNull {
            Color.alpha(image.getPixel(it, image.height - 8)) > 100
        }
        var frontLifted = false
        var rearLifted = false
        repeat(36) {
            image.eraseColor(Color.TRANSPARENT)
            lion.draw(canvas)
            val forepaw = footprint(image.width / 2 until image.width)
            val hindpaw = footprint(0 until image.width / 2)
            if (forepaw == null && hindpaw != null) frontLifted = true
            if (hindpaw == null && forepaw != null) rearLifted = true
            forepaw?.let { front.add(it) }
            hindpaw?.let { rear.add(it) }
            advance(32)
        }
        assertTrue(frontLifted && rearLifted)
        assertTrue(front.max() - front.min() > 30)
        assertTrue(rear.max() - rear.min() > 30)
    }

    @Test
    fun signalLossDuringRiseReversesFromTheVisiblePose() {
        val seated = lion.snapshot()
        warmUp()
        fix(16, 0.0)
        advance(180)
        val midRise = lion.snapshot()
        assertFalse(seated.sameAs(midRise))
        manager.setProviderEnabled(LocationManager.GPS_PROVIDER, false)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(midRise.sameAs(lion.snapshot()))
        advance(160)
        assertFalse(seated.sameAs(lion.snapshot()))
        advance(330)
        assertTrue(seated.sameAs(lion.snapshot()))
    }

    @Test
    fun reflectionTracksStrideFrequencyFromWalkingToSprinting() {
        warmUp()
        fix(5, 0.0)
        assertEquals(7, reflectionPulsesInTwoSeconds())
        fix(100, 0.0002)
        assertEquals(21, reflectionPulsesInTwoSeconds())
    }

    @Test
    fun sprintStartsAtMediumPaceAndBuildsUntilTheLionSlowsBackToAWalk() {
        warmUp()
        fix(21, 0.0)
        assertTrue(reflectionPulsesInTwoSeconds() in 12..14)
        fix(60, 0.0002)
        assertTrue(reflectionPulsesInTwoSeconds() in 16..18)
        fix(20, 0.0004)
        assertTrue(effects.hasStreaks())
        advance(480)
        assertFalse(effects.hasStreaks())
    }

    private fun reflectionPulsesInTwoSeconds(): Int {
        advance(480)
        val image = Bitmap.createBitmap(effects.width, effects.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        val levels = IntArray(126) { frame ->
            if (frame > 0) advance(16)
            image.eraseColor(Color.TRANSPARENT)
            effects.draw(canvas)
            Color.alpha(image.getPixel(effects.width / 2, effects.height - 8))
        }
        val midpoint = (levels.min() + levels.max()) / 2
        return (1 until levels.size).count { levels[it - 1] <= midpoint && levels[it] > midpoint }
    }

    private fun assertScreenSize(widthDp: Int, heightDp: Int) {
        val screen = controller.get().resources.configuration
        assertEquals(widthDp, screen.screenWidthDp)
        assertEquals(heightDp, screen.screenHeightDp)
    }

    private fun warmUp() {
        repeat(3) {
            fix(0, 0.0)
            advance(600)
        }
        advance(3300)
    }

    private fun fix(kmh: Int?, longitude: Double) {
        val location = Location(LocationManager.GPS_PROVIDER).apply {
            time = System.currentTimeMillis()
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            this.longitude = longitude
            accuracy = 5f
            if (kmh != null) speed = kmh / 3.6f
        }
        manager.simulateLocation(location)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun View.snapshot(): Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
        draw(Canvas(it))
    }

    private fun LionEffectsView.hasStreaks(): Boolean {
        val image = snapshot()
        return (0 until height * 4 / 5).any { y ->
            (0 until width step 5).any { x -> Color.alpha(image.getPixel(x, y)) > 0 }
        }
    }

    private fun advance(ms: Long) {
        val looper = shadowOf(Looper.getMainLooper())
        repeat((ms / 16).toInt()) { looper.idleFor(16, TimeUnit.MILLISECONDS) }
        looper.idleFor(ms % 16, TimeUnit.MILLISECONDS)
    }
}
