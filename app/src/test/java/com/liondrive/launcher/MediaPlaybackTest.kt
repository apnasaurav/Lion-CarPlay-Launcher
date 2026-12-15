package com.liondrive.launcher

import android.Manifest
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothProfile
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.ColorDrawable
import android.media.AudioManager
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import org.junit.After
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
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAudioManager
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowSettings
import java.time.Duration
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w1024dp-h600dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MediaPlaybackTest {
    private lateinit var controller: ActivityController<MainActivity>
    private lateinit var audio: ShadowAudioManager
    private lateinit var pager: ViewPager2
    private lateinit var toggle: ImageButton
    private lateinit var wave: AudioWaveView

    @Before
    fun launch() {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        ShadowSettings.setCanDrawOverlays(true)
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION
        )
        controller = Robolectric.buildActivity(MainActivity::class.java)
        val activity = controller.get()
        audio = shadowOf(activity.getSystemService(AudioManager::class.java)!!)
        audio.setIsMusicActive(true) // AutoChips can report an active stream even when paused.
        controller.setup()
        advance(50)
        pager = activity.requireViewById(R.id.view_pager)
        pager.setCurrentItem(MainPagerAdapter.PAGE_MEDIA_HUB, false)
        advance(50)
        toggle = activity.requireViewById(R.id.btn_s2_play_pause)
        wave = activity.requireViewById(R.id.s2_audio_wave)
    }

    @After
    fun close() {
        if (::controller.isInitialized) controller.pause().stop().destroy()
    }

    @Test
    fun pickingCarPlayWithoutALauncherIconPreservesTheActivityForTheTile() {
        val activity = controller.get()
        val target = ComponentName("com.hcn.carplayapp", "com.hcn.carplayapp.activity.CarplayAppDevicesActivity")
        val pm = shadowOf(activity.packageManager)
        pm.addOrUpdateActivity(ActivityInfo().apply {
            packageName = target.packageName
            name = target.className
            enabled = true
            exported = true
        })
        pm.setApplicationIcon(target.packageName, ColorDrawable())
        assertNull(activity.packageManager.getLaunchIntentForPackage(target.packageName))

        val worker = Executors.newSingleThreadExecutor()
        val slot = PrefsManager.AppSlot.CARPLAY
        val picker = AppPickerDialog(activity, slot, PrefsManager(activity), worker) {}
        try {
            picker.show()
            worker.submit {}.get(5, TimeUnit.SECONDS)
            picker.requireViewById<EditText>(R.id.et_picker_search).setText(target.packageName)
            advance(80)
            val list = picker.requireViewById<RecyclerView>(R.id.rv_picker_apps)
            assertEquals(1, list.adapter?.itemCount)
            checkNotNull(list.findViewHolderForAdapterPosition(0)).itemView.performClick()
            assertFalse(picker.isShowing)
            val saved = PrefsManager(activity)
            assertEquals(target.packageName, saved.getBoundPackage(slot))
            assertEquals(target.className, saved.getBoundActivity(slot))
            activity.requireViewById<View>(R.id.card_s2_carplay).performClick()
            assertEquals(target, shadowOf(activity).nextStartedActivity?.component)
            saved.setBoundPackage(slot, null)
            assertNull(saved.getBoundActivity(slot))
            assertNull(saved.getBoundPackage(slot))
        } finally {
            picker.dismiss()
            worker.shutdownNow()
        }
    }

    @Test
    fun toggleDebouncesOnlyFor600msAndPauseSurvivesActiveStreamAndResume() {
        assertPlayback(false)
        val resting = snapshot()
        toggle.performClick()
        assertPlayback(true)
        val playing = snapshot()
        advance(160)
        assertFalse(playing.sameAs(snapshot()))
        advance(439)
        toggle.performClick()
        assertPlayback(true)
        assertKeys(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)

        advance(1)
        toggle.performClick()
        assertPlayback(false)
        assertTrue(resting.sameAs(snapshot()))
        advance(2200)
        controller.pause().resume()
        assertPlayback(false)
        assertTrue(resting.sameAs(snapshot()))
        assertKeys(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        assertFalse(shadowOf(RuntimeEnvironment.getApplication()).broadcastIntents.any {
            it.action == Intent.ACTION_MEDIA_BUTTON
        })
    }

    @Test
    fun onlyTypedStateChangesOverrideControlsAndMetadataRemainsIndependent() {
        broadcast(Intent("com.android.music.playstatechanged").putExtra("playing", true))
        assertPlayback(true)
        toggle.performClick()
        broadcast(Intent("com.android.music.metachanged")
            .putExtra("track", "Sunrise").putExtra("artist", "Nova"))
        broadcast(Intent("com.hcn.autoradio.FREQ").putExtra("freq", 9450))
        assertEquals("Sunrise • Nova", text(R.id.tv_s2_track_title))
        assertEquals("FM 94.50", text(R.id.tv_s2_radio_freq))
        assertPlayback(false)

        a2dp(BluetoothA2dp.STATE_PLAYING)
        assertPlayback(true)
        broadcast(Intent("com.android.music.playstatechanged").putExtra("playing", "false"))
        broadcast(Intent("com.android.music.metachanged").putExtra("title", 5))
        broadcast(Intent(BluetoothA2dp.ACTION_PLAYING_STATE_CHANGED))
        a2dp(BluetoothProfile.STATE_DISCONNECTED)
        assertPlayback(true)
        assertEquals("Sunrise • Nova", text(R.id.tv_s2_track_title))
        a2dp(BluetoothA2dp.STATE_NOT_PLAYING)
        assertPlayback(false)
        assertKeys(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
    }

    @Test
    fun skipsStartPlaybackButBroadcastsCanCorrectItAndHiddenPagesStopAnimating() {
        val resting = snapshot()
        controller.get().requireViewById<View>(R.id.btn_s2_prev).performClick()
        assertPlayback(true)
        broadcast(Intent("com.android.music.playstatechanged").putExtra("playing", false))
        assertPlayback(false)
        controller.get().requireViewById<View>(R.id.btn_s2_next).performClick()
        assertPlayback(true)
        assertKeys(KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_NEXT)

        pager.setCurrentItem(MainPagerAdapter.PAGE_HERO, false)
        assertTrue(resting.sameAs(snapshot()))
        pager.setCurrentItem(MainPagerAdapter.PAGE_MEDIA_HUB, false)
        assertFalse(resting.sameAs(snapshot()))
        controller.pause().stop()
        a2dp(BluetoothA2dp.STATE_NOT_PLAYING)
        assertTrue(resting.sameAs(snapshot()))
        controller.restart().resume()
        assertPlayback(true)
        a2dp(BluetoothA2dp.STATE_NOT_PLAYING)
        assertPlayback(false)
    }

    private fun assertPlayback(playing: Boolean) {
        assertEquals(
            if (playing) "Media Playing • Tap to Open" else "Playback Paused • Tap to Resume",
            text(R.id.tv_s2_track_subtitle)
        )
        assertEquals(
            if (playing) R.drawable.ic_pause else R.drawable.ic_play,
            shadowOf(toggle.drawable).createdFromResId
        )
    }

    private fun assertKeys(vararg keys: Int) {
        val expected = keys.flatMap { listOf(it to KeyEvent.ACTION_DOWN, it to KeyEvent.ACTION_UP) }
        assertEquals(expected, audio.dispatchedMediaKeyEvents.map { it.keyCode to it.action })
    }

    private fun text(id: Int) = controller.get().requireViewById<TextView>(id).text.toString()

    private fun snapshot() = Bitmap.createBitmap(wave.width, wave.height, Bitmap.Config.ARGB_8888).also {
        wave.draw(Canvas(it))
    }

    private fun a2dp(state: Int) = broadcast(
        Intent(BluetoothA2dp.ACTION_PLAYING_STATE_CHANGED).putExtra(BluetoothProfile.EXTRA_STATE, state)
    )

    private fun broadcast(intent: Intent) {
        controller.get().sendBroadcast(intent)
        advance(32)
    }

    private fun advance(ms: Long) {
        val looper = shadowOf(Looper.getMainLooper())
        repeat((ms / 16).toInt()) { looper.idleFor(16, TimeUnit.MILLISECONDS) }
        looper.idleFor(ms % 16, TimeUnit.MILLISECONDS)
    }
}
