@file:Suppress("DEPRECATION") // Android's GnssStatus.Builder is not available on API 28.

package com.liondrive.launcher

import android.Manifest
import android.location.GnssStatus
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.GnssStatusBuilder
import org.robolectric.shadows.ShadowLocationManager
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class GpsSpeedControllerTest {
    private lateinit var controller: GpsSpeedController
    private lateinit var manager: ShadowLocationManager
    private val updates = mutableListOf<GpsSpeedController.Telemetry>()
    private val latest get() = updates.last()

    @Before
    fun start() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        manager = shadowOf(app.getSystemService(LocationManager::class.java)!!)
        manager.setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        controller = GpsSpeedController(app) { updates.add(it) }
        controller.start()
    }

    @After
    fun stop() = controller.stop()

    @Test
    fun aSingleReportedSatelliteDoesNotBlockCoordinatesOrValidGpsSpeed() {
        manager.satellites(used = 0, visible = 1)
        fix(65f, 5)
        assertEquals(1, latest.satelliteCount)
        assertEquals(5 / 111320.0, checkNotNull(latest.longitude), 0.000001)
        assertNull(latest.speedKmh)
        repeat(2) { fix(65f, 10) }
        advance(4999)
        fix(65f, 15)
        assertEquals(0, latest.maxSpeedKmh)
        advance(1)
        fix(36f, 20)
        manager.satellites(used = 1, visible = 1)
        assertEquals(GpsSpeedController.GpsState.LOCKED, latest.state)
        assertEquals(36, latest.speedKmh)
        advance(1000)
        fix(36f, 30)
        manager.satellites(used = 0, visible = 1)
        assertEquals(GpsSpeedController.GpsState.LOCKED, latest.state)
        assertEquals(0.010, latest.tripDistanceKm, 0.0002)
        advance(2500)
        assertTrue(latest.isStaleDecay)
        assertEquals(GpsSpeedController.GpsState.SEARCHING, latest.state)
    }

    @Test
    fun coordinateOnlyRouteUsesTimedMovementNotJitterOrStalePositions() {
        manager.satellites(used = 1, visible = 1)
        repeat(3) { fix(null) }
        advance(5000)
        fix(null, 0)
        advance(1000)
        fix(null, 10)
        assertEquals(36, latest.speedKmh)
        assertEquals("E", latest.bearingCardinal)
        advance(1000)
        fix(null, 11)
        assertEquals(0, latest.speedKmh)
        advance(3000)
        fix(null, 50)
        assertEquals(0, latest.speedKmh)
        assertEquals(36, latest.maxSpeedKmh)
        assertEquals(0.010, latest.tripDistanceKm, 0.0002)
    }

    @Test
    fun zeroSpeedOnlyFallsBackForClearMovementWithoutSpeedAccuracy() {
        warmUp()
        fix(20f)
        advance(1000)
        fix(0f, 15)
        assertEquals(0, latest.speedKmh)
        advance(1000)
        fix(0f, 19)
        assertEquals(0, latest.speedKmh)
        advance(1000)
        fix(0f, 34)
        assertEquals(54, latest.speedKmh)
        advance(1000)
        fix(0f, 49, speedAccuracy = 0.2f)
        assertEquals(0, latest.speedKmh)
        advance(1000)
        fix(null, 1049)
        assertEquals(0, latest.speedKmh)
        assertEquals(54, latest.maxSpeedKmh)
    }

    @Test
    fun lockRequiresBothFiveSecondsAndThreeDiscardedFixesOnEachAcquisition() {
        manager.satellites(3)
        repeat(4) { fix(90f) }
        advance(5000)
        manager.satellites(4)
        repeat(3) { fix(90f) }
        advance(4999)
        fix(90f)
        assertNull(latest.speedKmh)
        assertEquals(0, latest.maxSpeedKmh)
        advance(1)
        fix(12f)
        assertEquals(12, latest.speedKmh)

        manager.satellites(3)
        manager.satellites(5)
        advance(5000)
        repeat(3) { fix(98f, 10) }
        assertEquals(12, latest.maxSpeedKmh)
        fix(26f, 10)
        assertEquals(26, latest.speedKmh)
        assertEquals(19, latest.avgSpeedKmh)
    }

    @Test
    fun poorAccuracyAndStationarySpikesNeverBecomeDistanceAnchorsOrTripSamples() {
        warmUp()
        fix(0f)
        fix(110f, 100, accuracy = 20.1f)
        fix(90f, 2)
        assertEquals(0, latest.speedKmh)
        assertEquals(0, latest.maxSpeedKmh)
        assertEquals(0.0, latest.tripDistanceKm, 0.0)
        fix(30f, 10, accuracy = 20f)
        val moving = latest
        assertEquals(30, moving.speedKmh)
        assertEquals(0.010, moving.tripDistanceKm, 0.0002)
        fix(1.99f, 30)
        assertEquals(0, latest.speedKmh)
        assertEquals(moving.tripDistanceKm, latest.tripDistanceKm, 0.0)
        assertEquals(moving.avgSpeedKmh, latest.avgSpeedKmh)
        assertEquals(moving.maxSpeedKmh, latest.maxSpeedKmh)
        fix(2f, 30)
        assertEquals(2, latest.speedKmh)
    }

    @Test
    fun onlyAcceptedFixesRefreshTheSingleWatchdogAndStopCancelsIt() {
        warmUp()
        fix(20f)
        advance(1500)
        fix(40f, 10)
        advance(1000)
        fix(80f, 11)
        advance(1499)
        assertEquals(40, latest.speedKmh)
        advance(1)
        assertEquals(0, latest.speedKmh)
        assertTrue(latest.isStaleDecay)
        assertEquals(GpsSpeedController.GpsState.SEARCHING, latest.state)
        fix(24f, 25)
        assertFalse(latest.isStaleDecay)
        val count = updates.size
        controller.stop()
        advance(3000)
        assertEquals(count, updates.size)
        controller.start()
        assertNull(latest.speedKmh)
        assertEquals(40, latest.maxSpeedKmh)
    }

    private fun warmUp() {
        manager.satellites(4)
        repeat(3) { fix(0f) }
        advance(5000)
    }

    private fun fix(kmh: Float?, eastMetres: Int = 0, accuracy: Float = 5f, speedAccuracy: Float? = null) {
        controller.onLocationChanged(Location(LocationManager.GPS_PROVIDER).apply {
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            longitude = eastMetres / 111320.0
            this.accuracy = accuracy
            if (kmh != null) speed = kmh / 3.6f
            if (speedAccuracy != null) speedAccuracyMetersPerSecond = speedAccuracy
        })
    }

    private fun advance(ms: Long) {
        shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)
    }
}

internal fun ShadowLocationManager.satellites(used: Int, visible: Int = 6) {
    val status = GnssStatusBuilder.create()
    repeat(visible) { index ->
        status.addSatellite(
            GnssStatusBuilder.GnssSatelliteInfo.builder()
                .setConstellation(GnssStatus.CONSTELLATION_GPS)
                .setSvid(index + 1)
                .setCn0DbHz(35f)
                .setElevation(45f)
                .setAzimuth(index * 60f)
                .setHasEphemeris(true)
                .setHasAlmanac(true)
                .setUsedInFix(index < used)
                .build()
        )
    }
    simulateGnssStatus(status.build())
    shadowOf(Looper.getMainLooper()).idle()
}
