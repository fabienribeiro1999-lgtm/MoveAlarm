package com.movealarm.app.detection

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Sensibilité de l'analyse de l'accéléromètre.
 *
 * @param swing amplitude minimale (m/s²) entre un creux et un sommet pour compter un pas
 * @param requiredPeaks nombre de sommets réguliers consécutifs avant de croire à une marche
 */
enum class Sensitivity(val swing: Double, val requiredPeaks: Int) {
    LOW(2.4, 3),
    MEDIUM(1.5, 2),
    HIGH(0.9, 2),
}

/**
 * Reconnaît les pas dans le signal brut de l'accéléromètre.
 *
 * Il complète le capteur matériel STEP_DETECTOR, qui reste prioritaire mais qui peut livrer
 * un pas jusqu'à environ deux secondes après qu'il a eu lieu : trop tard pour un délai d'une seconde.
 *
 * Classe sans dépendance Android, testable sur un simple JVM. Non thread-safe.
 */
class StepDetector(var sensitivity: Sensitivity = Sensitivity.MEDIUM) {

    /**
     * À activer quand le téléphone vibre : le moteur secoue l'accéléromètre, il faut donc
     * une preuve de marche plus solide pour que l'alarme ne se coupe pas toute seule.
     */
    var deviceVibrating = false

    private var lastSampleMs = NONE
    private var gravity = 0.0
    private var smooth1 = 0.0
    private var smooth2 = 0.0
    private var level = 0.0

    private var rising = true
    private var peak = 0.0
    private var peakMs = 0L
    private var valley = 0.0

    private var lastPeakMs = NONE
    private var lastIntervalMs = 0L
    private var run = 0

    /** Vrai si le téléphone bouge encore nettement, même sans pas reconnu. */
    val isAgitated: Boolean get() = level > sensitivity.swing * 0.35

    fun reset() {
        lastSampleMs = NONE
        lastPeakMs = NONE
        lastIntervalMs = 0
        run = 0
        level = 0.0
    }

    /** @return vrai si cet échantillon termine un pas appartenant à une marche régulière. */
    fun onAccelerometer(timeMs: Long, x: Float, y: Float, z: Float): Boolean {
        val magnitude = sqrt(x.toDouble() * x + y.toDouble() * y + z.toDouble() * z)
        val elapsed = timeMs - lastSampleMs
        if (lastSampleMs == NONE || elapsed > MAX_GAP_MS || elapsed < 0) {
            reset()
            gravity = magnitude
            smooth1 = 0.0
            smooth2 = 0.0
            rising = true
            peak = 0.0
            valley = 0.0
            peakMs = timeMs
            lastSampleMs = timeMs
            return false
        }
        if (elapsed == 0L) return false
        lastSampleMs = timeMs

        // Retire la gravité, puis lisse : la norme rend le calcul indépendant de l'orientation.
        val dt = elapsed / 1000.0
        gravity += (magnitude - gravity) * smoothing(dt, GRAVITY_TAU_S)
        val alpha = smoothing(dt, 1 / (2 * PI * LOW_PASS_HZ))
        smooth1 += (magnitude - gravity - smooth1) * alpha
        smooth2 += (smooth1 - smooth2) * alpha
        level += (abs(smooth2) - level) * smoothing(dt, LEVEL_TAU_S)

        return trackPeak(timeMs, smooth2)
    }

    private fun trackPeak(timeMs: Long, value: Double): Boolean {
        val swing = sensitivity.swing * if (deviceVibrating) VIBRATION_FACTOR else 1.0
        if (rising) {
            if (value > peak) {
                peak = value
                peakMs = timeMs
            } else if (peak - valley >= swing && peak - value >= swing * 0.4) {
                rising = false
                valley = value
                return acceptPeak(peakMs)
            } else if (value < valley) {
                valley = value
                peak = value
                peakMs = timeMs
            }
        } else if (value < valley) {
            valley = value
        } else if (value - valley >= swing * 0.4) {
            rising = true
            peak = value
            peakMs = timeMs
        }
        return false
    }

    private fun acceptPeak(timeMs: Long): Boolean {
        val interval = if (lastPeakMs == NONE) Long.MAX_VALUE else timeMs - lastPeakMs
        if (interval < MIN_STEP_MS) return false // rebond du même pas
        lastPeakMs = timeMs

        if (interval > MAX_STEP_MS) {
            run = 1
            lastIntervalMs = 0
        } else {
            val ratio = if (lastIntervalMs == 0L) 1.0 else interval.toDouble() / lastIntervalMs
            run = if (ratio in 0.5..2.0) run + 1 else 2
            lastIntervalMs = interval
        }
        return run >= sensitivity.requiredPeaks
    }

    private fun smoothing(dt: Double, tau: Double) = dt / (tau + dt)

    private companion object {
        const val NONE = Long.MIN_VALUE / 2
        const val MAX_GAP_MS = 500L
        const val MIN_STEP_MS = 280L
        const val MAX_STEP_MS = 1_300L
        const val GRAVITY_TAU_S = 1.0
        const val LEVEL_TAU_S = 0.25
        const val LOW_PASS_HZ = 3.5
        const val VIBRATION_FACTOR = 1.4
    }
}
