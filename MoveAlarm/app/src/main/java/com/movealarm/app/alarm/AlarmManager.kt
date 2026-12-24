package com.movealarm.app.alarm

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import com.movealarm.app.R
import com.movealarm.app.settings.MonitorSettings
import kotlin.math.roundToInt

/**
 * Sonnerie et vibration de MoveAlarm (sans rapport avec android.app.AlarmManager, qui planifie des réveils).
 *
 * La sonnerie est chargée à l'avance par [prepare] : [start] et [stop] sont ainsi quasi instantanés.
 * À utiliser depuis un seul thread possédant un Looper.
 */
class AlarmManager(context: Context) {

    private val context = context.applicationContext
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val vibrator: Vibrator =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }

    // USAGE_ALARM : l'alarme sonne même si le téléphone est en mode silencieux.
    private val audioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()
    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(audioAttributes)
        .build()

    private var player: MediaPlayer? = null
    private var loadedUri: Uri? = null
    private var settings = MonitorSettings()
    private var volumeToRestore: Int? = null

    var isRinging = false
        private set

    val isVibrating: Boolean get() = isRinging && settings.vibration && vibrator.hasVibrator()

    /** Prend en compte les réglages ; si l'alarme sonne déjà, elle continue avec les nouveaux. */
    fun prepare(newSettings: MonitorSettings) {
        val wasRinging = isRinging
        if (wasRinging) stop()
        settings = newSettings
        val builtIn = Uri.parse("android.resource://${context.packageName}/${R.raw.movealarm}")
        val wanted = newSettings.soundUri?.let(Uri::parse) ?: builtIn
        if (player == null || loadedUri != wanted) {
            player?.release()
            // Sonnerie supprimée ou illisible : on retombe toujours sur celle de l'application.
            player = load(wanted) ?: load(builtIn)
            loadedUri = wanted
        }
        if (wasRinging) start()
    }

    fun start() {
        if (isRinging) return
        isRinging = true
        audioManager.requestAudioFocus(focusRequest)
        raiseVolume()
        try {
            player?.start()
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Lecture impossible", e)
        }
        if (settings.vibration) vibrate()
    }

    fun stop() {
        if (!isRinging) return
        isRinging = false
        vibrator.cancel()
        try {
            player?.pause()
            player?.seekTo(0)
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Arrêt du lecteur impossible", e)
        }
        restoreVolume()
        audioManager.abandonAudioFocusRequest(focusRequest)
    }

    fun release() {
        stop()
        player?.release()
        player = null
        loadedUri = null
    }

    private fun load(uri: Uri): MediaPlayer? {
        val candidate = MediaPlayer()
        return try {
            candidate.setAudioAttributes(audioAttributes)
            candidate.setDataSource(context, uri)
            candidate.isLooping = true
            candidate.prepare()
            candidate.setOnErrorListener { _, what, extra ->
                Log.w(TAG, "Erreur du lecteur $what/$extra")
                true
            }
            candidate
        } catch (e: Exception) {
            Log.w(TAG, "Sonnerie illisible : $uri", e)
            candidate.release()
            null
        }
    }

    /** Règle le volume « Alarme » du téléphone, puis le rend à l'utilisateur dans [stop]. */
    private fun raiseVolume() {
        val stream = AudioManager.STREAM_ALARM
        val target = (audioManager.getStreamMaxVolume(stream) * settings.volumePercent / 100f)
            .roundToInt().coerceAtLeast(1)
        val current = audioManager.getStreamVolume(stream)
        if (current != target && setAlarmVolume(target)) volumeToRestore = current
    }

    private fun restoreVolume() {
        volumeToRestore?.let(::setAlarmVolume)
        volumeToRestore = null
    }

    private fun setAlarmVolume(volume: Int): Boolean = try {
        audioManager.setStreamVolume(AudioManager.STREAM_ALARM, volume, 0)
        true
    } catch (e: SecurityException) {
        Log.w(TAG, "Volume verrouillé par le mode Ne pas déranger", e)
        false
    }

    private fun vibrate() {
        // Période de 2,2 s, plus lente qu'un pas : la vibration ne ressemble pas à une marche.
        val effect = VibrationEffect.createWaveform(longArrayOf(0, 900, 1_300), 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            vibrator.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(effect, audioAttributes)
        }
    }

    private companion object {
        const val TAG = "MoveAlarm"
    }
}
