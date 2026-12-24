package com.movealarm.app.sensors

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.SystemClock
import kotlin.math.abs

/** Capteurs présents sur ce téléphone. */
data class SensorCapabilities(
    val stepDetector: Boolean,
    val stepCounter: Boolean,
    val accelerometer: Boolean,
) {
    val canDetectSteps: Boolean get() = stepDetector || accelerometer
}

/** Seul point d'accès aux capteurs Android. Livre des mesures brutes, sans rien interpréter. */
class SensorRepository(context: Context) {

    /** Tous les appels arrivent sur le Handler passé à [start]. */
    interface Listener {
        /** Pas vu par STEP_DETECTOR ; [stepMs] est l'instant du pas (elapsedRealtime). */
        fun onHardwareStep(stepMs: Long)

        /** Nombre de pas de STEP_COUNTER depuis [start]. */
        fun onStepCount(steps: Int)

        fun onAcceleration(timeMs: Long, x: Float, y: Float, z: Float)
    }

    private val sensorManager =
        context.applicationContext.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val stepDetector = find(Sensor.TYPE_STEP_DETECTOR)
    private val stepCounter = find(Sensor.TYPE_STEP_COUNTER)
    private val accelerometer = find(Sensor.TYPE_ACCELEROMETER)

    val capabilities = SensorCapabilities(
        stepDetector = stepDetector != null,
        stepCounter = stepCounter != null,
        accelerometer = accelerometer != null,
    )

    /** Dernière mesure d'accéléromètre reçue, pour repérer un capteur bloqué par le système. */
    @Volatile
    var lastAccelerationMs = 0L
        private set

    private var eventListener: SensorEventListener? = null
    private var firstCount = -1f

    /** Commence une session. @return les capteurs qu'Android a réellement accepté d'activer. */
    fun start(handler: Handler, listener: Listener): SensorCapabilities {
        lastAccelerationMs = SystemClock.elapsedRealtime()
        firstCount = -1f
        return register(handler, listener)
    }

    /** Se réinscrit auprès d'Android sans remettre la session à zéro, si les mesures ont cessé. */
    fun register(handler: Handler, listener: Listener): SensorCapabilities {
        stop()
        val events = Events(listener)
        eventListener = events
        fun activate(sensor: Sensor?, periodUs: Int) = sensor != null &&
            // Latence 0 : pas de livraison groupée, indispensable pour réagir en une seconde.
            sensorManager.registerListener(events, sensor, periodUs, 0, handler)
        return SensorCapabilities(
            stepDetector = activate(stepDetector, SensorManager.SENSOR_DELAY_FASTEST),
            stepCounter = activate(stepCounter, SensorManager.SENSOR_DELAY_NORMAL),
            accelerometer = activate(accelerometer, ACCELEROMETER_PERIOD_US),
        )
    }

    fun stop() {
        eventListener?.let { sensorManager.unregisterListener(it) }
        eventListener = null
    }

    /** Préfère la version « wake-up », capable de réveiller le processeur écran éteint. */
    private fun find(type: Int): Sensor? =
        sensorManager.getDefaultSensor(type, true) ?: sensorManager.getDefaultSensor(type)

    private inner class Events(private val listener: Listener) : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            if (eventListener !== this) return
            val now = SystemClock.elapsedRealtime()
            when (event.sensor.type) {
                Sensor.TYPE_STEP_DETECTOR -> listener.onHardwareStep(eventTime(event, now))
                Sensor.TYPE_STEP_COUNTER -> {
                    val total = event.values[0]
                    if (firstCount < 0) firstCount = total
                    listener.onStepCount((total - firstCount).toInt())
                }
                Sensor.TYPE_ACCELEROMETER -> {
                    lastAccelerationMs = now
                    val (x, y, z) = event.values
                    listener.onAcceleration(eventTime(event, now), x, y, z)
                }
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

        /** Certains fabricants n'utilisent pas l'horloge standard : on prend alors l'heure de réception. */
        private fun eventTime(event: SensorEvent, now: Long): Long {
            val time = event.timestamp / 1_000_000
            return if (abs(now - time) > MAX_CLOCK_SKEW_MS) now else minOf(time, now)
        }
    }

    private companion object {
        const val ACCELEROMETER_PERIOD_US = 10_000 // 100 Hz
        const val MAX_CLOCK_SKEW_MS = 10_000L
    }
}
