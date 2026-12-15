package com.liondrive.launcher

import android.content.Context
import android.content.SharedPreferences

/**
 * SharedPreferences manager storing per-tile OEM app bindings across Slides 2 & 3,
 * Home/Work navigation routes, clock format, and cached Open-Meteo JSON payloads.
 */
class PrefsManager(context: Context) {

    enum class AppSlot(val prefKey: String, val displayName: String) {
        MUSIC("pkg_music", "Music"),
        RADIO("pkg_radio", "FM Radio"),
        CARPLAY("pkg_carplay", "Apple CarPlay"),
        ANDROID_AUTO("pkg_android_auto", "Android Auto"),
        IMAGES("pkg_images", "Images"),
        DSP("pkg_dsp", "DSP / Equalizer"),
        COLOR_LED("pkg_color_led", "ColorLED"),
        MAPS("pkg_maps", "Navigation"),
        BLUETOOTH("pkg_bluetooth", "Bluetooth"),
        BT_MUSIC("pkg_bt_music", "BT Music"),
        CAR_SETTINGS("pkg_car_settings", "Car Settings"),
        CONNECTIONS("pkg_connections", "Connections"),
        VIDEO("pkg_video", "Video");

        val isAssignable: Boolean get() = this != MUSIC && this != BT_MUSIC
        val isProjection: Boolean get() = this == CARPLAY || this == ANDROID_AUTO
        val activityKey = "${prefKey}_activity"
    }

    data class CachedWeatherJson(
        val rawJson: String,
        val locality: String,
        val timestampMs: Long,
        val latitude: Double,
        val longitude: Double
    )

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getBoundPackage(slot: AppSlot): String? {
        return prefs.getString(slot.prefKey, null)?.takeIf { it.isNotBlank() }
    }

    fun getBoundActivity(slot: AppSlot): String? = prefs.getString(slot.activityKey, null)

    fun setBoundPackage(slot: AppSlot, packageName: String?, activityName: String? = null) {
        val pkg = packageName?.takeIf { it.isNotBlank() }
        val activity = activityName?.takeIf { slot.isProjection && pkg != null && it.isNotBlank() }
        // A null value clears the old component on reassignment or a package-only binding.
        prefs.edit().apply {
            putString(slot.prefKey, pkg)
            putString(slot.activityKey, activity)
        }.apply()
    }

    fun is24HourFormat(): Boolean = prefs.getBoolean(KEY_USE_24H, false)

    fun set24HourFormat(use24h: Boolean) {
        prefs.edit().putBoolean(KEY_USE_24H, use24h).apply()
    }

    fun hasExplainedOverlayAccess(): Boolean = prefs.getBoolean(KEY_OVERLAY_EXPLAINED, false)

    fun markOverlayAccessExplained() {
        prefs.edit().putBoolean(KEY_OVERLAY_EXPLAINED, true).apply()
    }

    fun getHomeAddress(): String = prefs.getString(KEY_HOME_ADDRESS, "").orEmpty()

    fun setHomeAddress(address: String) {
        prefs.edit().putString(KEY_HOME_ADDRESS, address.trim()).apply()
    }

    fun getWorkAddress(): String = prefs.getString(KEY_WORK_ADDRESS, "").orEmpty()

    fun setWorkAddress(address: String) {
        prefs.edit().putString(KEY_WORK_ADDRESS, address.trim()).apply()
    }

    fun getCachedWeatherJson(): CachedWeatherJson? {
        val rawJson = prefs.getString(KEY_WEATHER_JSON, null) ?: return null
        if (rawJson.isBlank()) return null
        return CachedWeatherJson(
            rawJson = rawJson,
            locality = prefs.getString(KEY_WEATHER_LOCALITY, "").orEmpty(),
            timestampMs = prefs.getLong(KEY_WEATHER_TS, 0L),
            latitude = Double.fromBits(prefs.getLong(KEY_WEATHER_LAT, 0L)),
            longitude = Double.fromBits(prefs.getLong(KEY_WEATHER_LON, 0L))
        )
    }

    fun saveCachedWeatherJson(cached: CachedWeatherJson) {
        prefs.edit()
            .putString(KEY_WEATHER_JSON, cached.rawJson)
            .putString(KEY_WEATHER_LOCALITY, cached.locality)
            .putLong(KEY_WEATHER_TS, cached.timestampMs)
            .putLong(KEY_WEATHER_LAT, cached.latitude.toRawBits())
            .putLong(KEY_WEATHER_LON, cached.longitude.toRawBits())
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "lion_drive_prefs"
        private const val KEY_USE_24H = "use_24h_format"
        private const val KEY_OVERLAY_EXPLAINED = "overlay_explained"
        private const val KEY_HOME_ADDRESS = "nav_home_address"
        private const val KEY_WORK_ADDRESS = "nav_work_address"
        private const val KEY_WEATHER_JSON = "weather_raw_json"
        private const val KEY_WEATHER_LOCALITY = "weather_locality"
        private const val KEY_WEATHER_TS = "weather_timestamp"
        private const val KEY_WEATHER_LAT = "weather_lat_bits"
        private const val KEY_WEATHER_LON = "weather_lon_bits"
    }
}
