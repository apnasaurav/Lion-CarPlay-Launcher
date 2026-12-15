package com.liondrive.launcher

import android.os.Looper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.net.HttpURLConnection
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class WeatherServiceTest {
    @Test
    fun failedForecastDoesNotRetryOnEveryFixButATapCanRetryImmediately() {
        val app = RuntimeEnvironment.getApplication()
        val worker = Executors.newSingleThreadExecutor()
        val main = shadowOf(Looper.getMainLooper())
        var requests = 0
        val weather = WeatherService(app, PrefsManager(app), worker) { url ->
            val forecast = url.host == "api.open-meteo.com"
            if (forecast) requests++
            object : HttpURLConnection(url) {
                override fun connect() = Unit
                override fun disconnect() = Unit
                override fun usingProxy() = false
                override fun getResponseCode() = if (forecast && requests == 1) 503 else 200
                override fun getInputStream() = if (forecast) {
                    """{"current":{"temperature_2m":24}}""".byteInputStream()
                } else {
                    """{"city":"Test"}""".byteInputStream()
                }
            }
        }
        fun completeRequest() {
            worker.submit {}.get(5, TimeUnit.SECONDS)
            main.idle()
        }
        try {
            weather.fetchWeather(0.0, 0.0) { assertNull(it) }
            assertTrue(weather.isFetching)
            completeRequest()
            assertFalse(weather.isFetching)
            main.idleFor(500, TimeUnit.MILLISECONDS)
            assertFalse(weather.shouldRefresh())
            weather.fetchWeather(0.0, 0.0) { assertNull(it) }
            assertEquals(1, requests)
            weather.fetchWeather(0.0, 0.0, force = true) {}
            completeRequest()
            assertEquals(2, requests)
            assertEquals(24.0, checkNotNull(weather.getCachedSnapshot()).temperatureC, 0.0)
        } finally {
            weather.shutdown()
        }
    }
}
