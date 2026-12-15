package com.liondrive.launcher

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import kotlin.math.roundToInt

/**
 * Manages LocationManager GPS_PROVIDER updates (500ms) and GnssStatus satellite counts,
 * computing digital speed, compass bearing degrees/cardinal, and session trip telemetry.
 */
class GpsSpeedController(
    private val context: Context,
    private val onTelemetryUpdate: (Telemetry) -> Unit
) : LocationListener {

    enum class GpsState {
        PERMISSION_REQUIRED,
        DISABLED,
        SEARCHING,
        LOCKED
    }

    data class Telemetry(
        val state: GpsState,
        val speedKmh: Int?,
        val bearingDegrees: Float,
        val bearingCardinal: String?,
        val bearingText: String?,
        val satelliteCount: Int,
        val tripDistanceKm: Double,
        val avgSpeedKmh: Int,
        val maxSpeedKmh: Int,
        val latitude: Double?,
        val longitude: Double?,
        val isStaleDecay: Boolean = false
    )

    private val locationManager =
        context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var isListening = false
    private var gnssRegistered = false

    private var lastLocation: Location? = null
    private var currentState: GpsState = GpsState.SEARCHING
    private var hasSatelliteLock = false
    private var coldStartUntilMs = 0L
    private var fixesToDiscard = 0
    private var lastSpeedKmh: Int? = null
    private var lastBearingDegrees: Float = 0f
    private var lastBearingCardinal: String? = null
    private var lastBearingText: String? = null
    private var satelliteCount: Int = 0

    private var tripMeters: Double = 0.0
    private var maxSpeedKmh: Int = 0
    private var movingSpeedSum: Long = 0L
    private var movingSampleCount: Int = 0

    private val gnssCallback = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(status: GnssStatus) {
            if (!isListening || currentState == GpsState.DISABLED) return
            var usedCount = 0
            val total = status.satelliteCount
            for (i in 0 until total) {
                if (status.usedInFix(i)) {
                    usedCount++
                }
            }
            // Some head units and emulator routes report just one satellite despite valid fixes.
            // Use the count for acquisition hints, not to veto fixes or declare signal loss.
            val hadLock = hasSatelliteLock
            hasSatelliteLock = usedCount >= MIN_LOCK_SATELLITES
            if (hasSatelliteLock && !hadLock) {
                val now = SystemClock.elapsedRealtime()
                if (now >= coldStartUntilMs) beginColdStart(now)
            }
            val nextSats = if (usedCount > 0) usedCount else total
            if (nextSats != satelliteCount || hasSatelliteLock != hadLock) {
                satelliteCount = nextSats
                emitTelemetry()
            }
        }
    }

    private val staleSpeedRunnable = Runnable {
        if (!isListening) return@Runnable
        val state = when {
            !hasPermission() -> GpsState.PERMISSION_REQUIRED
            !isGpsEnabled() -> GpsState.DISABLED
            else -> GpsState.SEARCHING
        }
        resetSpeed(state)
    }

    fun hasPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun isGpsEnabled(): Boolean {
        return try {
            locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)
        } catch (_: Exception) {
            false
        }
    }

    fun start() {
        if (!hasPermission()) {
            stop()
            currentState = GpsState.PERMISSION_REQUIRED
            emitTelemetry()
            return
        }
        if (isListening) return

        val hasGpsProvider = locationManager.allProviders.contains(LocationManager.GPS_PROVIDER)
        currentState = if (!hasGpsProvider || !isGpsEnabled()) {
            GpsState.DISABLED
        } else {
            GpsState.SEARCHING
        }

        val fallback = getBestKnownCoordinates()
        if (lastLocation == null && fallback != null) {
            lastLocation = Location(LocationManager.PASSIVE_PROVIDER).apply {
                latitude = fallback.first
                longitude = fallback.second
            }
        }
        emitTelemetry()

        if (!gnssRegistered && hasGpsProvider) {
            try {
                gnssRegistered = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    locationManager.registerGnssStatusCallback(context.mainExecutor, gnssCallback)
                } else {
                    @Suppress("DEPRECATION")
                    locationManager.registerGnssStatusCallback(gnssCallback, mainHandler)
                }
                if (!gnssRegistered) Log.w(TAG, "GNSS status unavailable; warming up on first GPS fix")
            } catch (error: SecurityException) {
                Log.w(TAG, "GNSS status permission denied", error)
            } catch (error: UnsupportedOperationException) {
                Log.w(TAG, "GNSS status unsupported", error)
            }
        }

        if (!hasGpsProvider) return
        try {
            locationManager.requestLocationUpdates(
                LocationManager.GPS_PROVIDER,
                GPS_INTERVAL_MS,
                0f,
                this,
                Looper.getMainLooper()
            )
            isListening = true
        } catch (error: SecurityException) {
            Log.w(TAG, "GPS permission revoked while starting updates", error)
            stop()
            currentState = GpsState.PERMISSION_REQUIRED
            emitTelemetry()
        }
    }

    fun stop() {
        mainHandler.removeCallbacks(staleSpeedRunnable)
        resetLock()
        lastSpeedKmh = null
        if (gnssRegistered) {
            try {
                locationManager.unregisterGnssStatusCallback(gnssCallback)
            } catch (error: SecurityException) {
                Log.w(TAG, "Unable to unregister GNSS status", error)
            } finally {
                gnssRegistered = false
            }
        }
        if (isListening) {
            try {
                locationManager.removeUpdates(this)
            } catch (error: SecurityException) {
                Log.w(TAG, "Unable to unregister GPS updates", error)
            } finally {
                isListening = false
            }
        }
    }

    fun getBestKnownCoordinates(): Pair<Double, Double>? {
        if (!hasPermission()) return null
        val providers = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        )
        for (provider in providers) {
            try {
                if (!locationManager.allProviders.contains(provider)) continue
                val loc = locationManager.getLastKnownLocation(provider)
                if (loc != null) {
                    return loc.latitude to loc.longitude
                }
            } catch (_: SecurityException) {
            } catch (_: Exception) {
            }
        }
        return null
    }

    override fun onLocationChanged(location: Location) {
        if (!isListening || location.provider != LocationManager.GPS_PROVIDER) return
        if (currentState == GpsState.DISABLED) return
        if (location.latitude !in -90.0..90.0 || location.longitude !in -180.0..180.0) return
        if (location.hasAccuracy() && location.accuracy !in 0f..20f) return

        val now = SystemClock.elapsedRealtime()
        if (coldStartUntilMs == 0L) beginColdStart(now)
        if (fixesToDiscard > 0 || now < coldStartUntilMs) {
            if (fixesToDiscard > 0) fixesToDiscard--
            // Weather can use a position immediately. It must not become a speed or trip anchor.
            if (lastLocation?.provider != LocationManager.GPS_PROVIDER) {
                lastLocation = location
                emitTelemetry()
            }
            return
        }

        val previous = lastLocation?.takeIf { currentState == GpsState.LOCKED }
        val distance = previous?.distanceTo(location) ?: 0f
        val rawSpeedKmh = speedFromFix(location, previous, distance)
        if (!rawSpeedKmh.isFinite()) return
        if (rawSpeedKmh > 8f && previous != null && distance < MIN_DISPLACEMENT_M) return

        scheduleStaleTimeout()
        currentState = GpsState.LOCKED
        val speedKmh = if (rawSpeedKmh < 2.0f) 0 else rawSpeedKmh.roundToInt()
        lastSpeedKmh = speedKmh

        if (speedKmh > maxSpeedKmh) {
            maxSpeedKmh = speedKmh
        }

        if (speedKmh >= 3) {
            movingSpeedSum += speedKmh
            movingSampleCount++
            if (distance in 0.5f..500f) tripMeters += distance
        }

        val bearing = when {
            location.hasBearing() && location.bearing.isFinite() -> location.bearing
            speedKmh >= 3 && distance >= MIN_DISPLACEMENT_M -> previous?.bearingTo(location)
            else -> null
        }
        if (bearing != null && (speedKmh >= 3 || lastBearingCardinal == null)) {
            val normalized = ((bearing % 360f) + 360f) % 360f
            val index = ((normalized + 22.5f) / 45f).toInt() % 8
            val cardinal = CARDINALS[index]
            lastBearingDegrees = normalized
            lastBearingCardinal = cardinal
            lastBearingText = "$cardinal ${normalized.roundToInt()}°"
        }

        lastLocation = location
        emitTelemetry()
    }

    private fun speedFromFix(location: Location, previous: Location?, distance: Float): Float {
        val reported = if (location.hasSpeed()) location.speed * 3.6f else null
        if (reported != null && (reported != 0f || location.hasSpeedAccuracy())) return reported
        if (previous == null || previous.elapsedRealtimeNanos <= 0L) return 0f
        val intervalMs = (location.elapsedRealtimeNanos - previous.elapsedRealtimeNanos) / 1_000_000L
        if (intervalMs !in GPS_INTERVAL_MS / 2..STALE_TIMEOUT_MS || distance < MIN_DISPLACEMENT_M) return 0f

        // Some route providers send an unqualified zero instead of omitting speed. Respect a
        // new stop and only override repeated zeros when the two accuracy circles do not overlap.
        if (reported == 0f && (previous.speed != 0f || distance <= previous.accuracy + location.accuracy)) {
            return 0f
        }
        val estimate = distance * 3600f / intervalMs
        return if (estimate <= MAX_ESTIMATED_KMH) estimate else 0f
    }

    override fun onProviderEnabled(provider: String) {
        if (isListening && provider == LocationManager.GPS_PROVIDER) {
            currentState = GpsState.SEARCHING
            emitTelemetry()
        }
    }

    override fun onProviderDisabled(provider: String) {
        if (isListening && provider == LocationManager.GPS_PROVIDER) {
            mainHandler.removeCallbacks(staleSpeedRunnable)
            resetLock()
            resetSpeed(GpsState.DISABLED)
        }
    }

    @Deprecated("Required for API 26-28 compatibility")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {
    }

    private fun beginColdStart(nowMs: Long) {
        currentState = GpsState.SEARCHING
        coldStartUntilMs = nowMs + COLD_START_MS
        fixesToDiscard = 3
    }

    private fun resetLock() {
        satelliteCount = 0
        hasSatelliteLock = false
        coldStartUntilMs = 0L
        fixesToDiscard = 0
    }

    private fun resetSpeed(state: GpsState) {
        val hadMovingSpeed = (lastSpeedKmh ?: 0) > 0
        currentState = state
        lastSpeedKmh = 0
        emitTelemetry(isStaleDecay = hadMovingSpeed)
    }

    private fun scheduleStaleTimeout() {
        mainHandler.removeCallbacks(staleSpeedRunnable)
        mainHandler.postDelayed(staleSpeedRunnable, STALE_TIMEOUT_MS)
    }

    private fun emitTelemetry(isStaleDecay: Boolean = false) {
        val avgKmh = if (movingSampleCount > 0) {
            (movingSpeedSum.toDouble() / movingSampleCount).roundToInt()
        } else {
            0
        }
        onTelemetryUpdate(
            Telemetry(
                state = currentState,
                speedKmh = lastSpeedKmh,
                bearingDegrees = lastBearingDegrees,
                bearingCardinal = lastBearingCardinal,
                bearingText = lastBearingText,
                satelliteCount = satelliteCount,
                tripDistanceKm = tripMeters / 1000.0,
                avgSpeedKmh = avgKmh,
                maxSpeedKmh = maxSpeedKmh,
                latitude = lastLocation?.latitude,
                longitude = lastLocation?.longitude,
                isStaleDecay = isStaleDecay
            )
        )
    }

    companion object {
        private const val TAG = "GpsSpeedController"
        private const val MIN_LOCK_SATELLITES = 4
        private const val MIN_DISPLACEMENT_M = 3f
        private const val MAX_ESTIMATED_KMH = 180f
        private const val COLD_START_MS = 5000L
        private const val GPS_INTERVAL_MS = 500L
        private const val STALE_TIMEOUT_MS = 2500L
        private val CARDINALS = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
    }
}
