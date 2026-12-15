package com.liondrive.launcher

import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.BadParcelableException
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import androidx.core.content.ContextCompat

/**
 * Dispatches standard Android hardware media key events via AudioManager and reads live
 * playback state, track metadata, and HCN/AutoChips radio frequency broadcasts.
 */
object MediaControlHelper {

    private const val MUSIC_PLAY_STATE = "com.android.music.playstatechanged"
    private const val SPOTIFY_PLAY_STATE = "com.spotify.music.playbackstatechanged"

    data class MediaState(
        val isPlaying: Boolean,
        val title: String?,
        val subtitle: String?,
        val radioFrequency: String? = null
    )

    private var broadcastTitle: String? = null
    private var broadcastArtist: String? = null
    private var broadcastAlbum: String? = null
    private var broadcastRadioFreq: String? = null

    fun sendMediaKey(context: Context, keyCode: Int) {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val eventTime = SystemClock.uptimeMillis()
        val downEvent = KeyEvent(eventTime, eventTime, KeyEvent.ACTION_DOWN, keyCode, 0)
        val upEvent = KeyEvent(eventTime, eventTime, KeyEvent.ACTION_UP, keyCode, 0)
        audioManager.dispatchMediaKeyEvent(downEvent)
        audioManager.dispatchMediaKeyEvent(upEvent)
    }

    fun queryMediaState(context: Context): MediaState {
        val session = queryActiveMediaSession(context)
        val candidate = session?.title ?: session?.subtitle
        val frequency = broadcastRadioFreq ?: candidate?.takeIf {
            it.contains("FM", true) || it.contains("MHz", true)
        }
        if (session?.title != null) return session.copy(radioFrequency = frequency)

        return MediaState(
            isPlaying = session?.isPlaying == true,
            title = broadcastTitle,
            subtitle = listOfNotNull(broadcastArtist, broadcastAlbum)
                .joinToString(" • ").ifBlank { session?.subtitle },
            radioFrequency = frequency
        )
    }

    fun createMediaBroadcastReceiver(onUpdated: (Boolean?) -> Unit): BroadcastReceiver {
        return object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                val action = intent?.action ?: return
                val playing = try {
                    val extras = intent.extras ?: return
                    if (action.contains("radio", ignoreCase = true)) {
                        extractRadioFrequency(extras)?.let { broadcastRadioFreq = it }
                    } else {
                        updateTrack(extras)
                    }
                    playbackChange(action, extras)
                } catch (_: BadParcelableException) {
                    return
                }
                onUpdated(playing)
            }
        }
    }

    // A missing or mistyped extra is not a pause. Never replay an earlier broadcast's state.
    private fun playbackChange(action: String, extras: Bundle): Boolean? = when (action) {
        MUSIC_PLAY_STATE, SPOTIFY_PLAY_STATE -> extras.extra<Boolean>("playing")
        BluetoothA2dp.ACTION_PLAYING_STATE_CHANGED -> when (extras.extra<Int>(BluetoothProfile.EXTRA_STATE)) {
            BluetoothA2dp.STATE_PLAYING -> true
            BluetoothA2dp.STATE_NOT_PLAYING -> false
            else -> null
        }
        else -> null
    }

    @Suppress("DEPRECATION")
    private inline fun <reified T> Bundle.extra(key: String): T? = get(key) as? T

    private fun Bundle.text(key: String): String? =
        extra<CharSequence>(key)?.toString()?.trim()?.takeIf { it.isNotEmpty() }

    private fun updateTrack(extras: Bundle) {
        val title = extras.text("title") ?: extras.text("track")
        if (title != null && title != broadcastTitle) {
            broadcastTitle = title
            broadcastArtist = null
            broadcastAlbum = null
        }
        extras.text("artist")?.let { broadcastArtist = it }
        extras.text("album")?.let { broadcastAlbum = it }
    }

    fun registerMediaBroadcasts(context: Context, receiver: BroadcastReceiver) {
        val filter = IntentFilter().apply {
            addAction("com.android.music.metachanged")
            addAction(MUSIC_PLAY_STATE)
            addAction(BluetoothA2dp.ACTION_PLAYING_STATE_CHANGED)
            addAction("com.spotify.music.metadatachanged")
            addAction(SPOTIFY_PLAY_STATE)
            addAction("com.htc.music.metachanged")
            addAction("fm.last.android.metachanged")
            addAction("com.hcn.autoradio.FREQ")
            addAction("com.hcn.autoradio.INFO")
            addAction("com.hcn.autoradio.action.INFO")
            addAction("com.hcn.radio.INFO")
            addAction("com.autochips.radio.INFO")
            addAction("com.autochips.autobt.action.BLUETOOTH_CALLBACK")
            addAction("com.autochips.autobt.action.LOCAL_CALLBACK")
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            filter,
            ContextCompat.RECEIVER_EXPORTED
        )
    }

    private fun extractRadioFrequency(extras: Bundle): String? {
        val band = extras.text("band")?.uppercase() ?: "FM"
        val strFreq = extras.text("freq")
            ?: extras.text("frequency")
            ?: extras.text("fm_freq")
            ?: extras.text("cur_freq")
            ?: extras.text("title")
        if (strFreq != null) {
            return if (strFreq.startsWith("FM", true) || strFreq.startsWith("AM", true)) {
                strFreq.uppercase()
            } else {
                "$band $strFreq"
            }
        }

        val intFreq = extras.extra<Int>("freq")?.takeIf { it > 0 }
            ?: extras.extra<Int>("frequency") ?: return null
        if (intFreq > 0) {
            return if (intFreq >= 8000) {
                String.format(java.util.Locale.US, "FM %.2f", intFreq / 100.0)
            } else if (intFreq in 500..1800) {
                "AM $intFreq"
            } else {
                "$band $intFreq"
            }
        }
        return null
    }

    private fun queryActiveMediaSession(context: Context): MediaState? {
        return try {
            val msm = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
                ?: return null
            val listenerComponent = ComponentName(context, MediaNotificationListener::class.java)
            val controllers: List<MediaController> = msm.getActiveSessions(listenerComponent)
            if (controllers.isEmpty()) return null

            val preferred = controllers.firstOrNull {
                it.playbackState?.state == PlaybackState.STATE_PLAYING
            } ?: controllers.firstOrNull() ?: return null

            val meta = preferred.metadata
            val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)
                ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            val artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
                ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            val sourceLabel = AppLauncherHelper.getAppLabel(context, preferred.packageName)
            val subtitle = listOfNotNull(
                artist?.takeIf { it.isNotBlank() },
                sourceLabel?.takeIf { it.isNotBlank() }
            ).joinToString(" • ").ifBlank { null }

            val playing = preferred.playbackState?.state == PlaybackState.STATE_PLAYING
            MediaState(
                isPlaying = playing,
                title = title?.takeIf { it.isNotBlank() },
                subtitle = subtitle
            )
        } catch (_: SecurityException) {
            null
        } catch (_: Exception) {
            null
        }
    }
}
