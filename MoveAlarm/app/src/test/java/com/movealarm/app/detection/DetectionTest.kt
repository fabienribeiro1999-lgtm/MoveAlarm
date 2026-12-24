package com.movealarm.app.detection

import java.util.Random
import kotlin.math.PI
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Rejoue des signaux d'accéléromètre synthétiques dans la vraie chaîne de détection.
 * Cela valide la logique ; seul un essai sur téléphone valide les capteurs.
 */
class DetectionTest {

    private class Rig(
        delayMs: Long = 1_000,
        filter: StopFilter = StopFilter.BALANCED,
        sensitivity: Sensitivity = Sensitivity.MEDIUM,
        seed: Long = 1,
    ) {
        val detector = StepDetector(sensitivity)
        val monitor = InactivityMonitor(delayMs, filter)
        private val random = Random(seed)
        var now = 100_000L
        var alarms = 0
        var alarmAt = 0L
        var resumedAt = 0L

        init {
            monitor.start(now)
        }

        private fun sample(acceleration: Double) {
            now += 10
            val before = monitor.phase
            detector.deviceVibrating = before == Phase.ALARM
            val noisy = 9.81 + acceleration + random.nextGaussian() * 0.15
            // Répartition sur trois axes : l'orientation du téléphone ne doit pas compter.
            val step = detector.onAccelerometer(
                now, (noisy * 0.6).toFloat(), (noisy * 0.64).toFloat(), (noisy * 0.48).toFloat(),
            )
            if (step) monitor.onAccelerometerStep(now)
            monitor.onTick(now, detector.isAgitated)
            if (before != Phase.ALARM && monitor.phase == Phase.ALARM) {
                alarms++
                alarmAt = now
            }
            if (before == Phase.ALARM && monitor.phase == Phase.WALKING) resumedAt = now
        }

        fun walk(ms: Long, stepsPerMinute: Int = 110, amplitude: Double = 2.5) {
            val hz = stepsPerMinute / 60.0
            repeat((ms / 10).toInt()) { i ->
                val t = i / 100.0
                sample(amplitude * sin(2 * PI * hz * t) + amplitude * 0.4 * sin(4 * PI * hz * t + 0.8))
            }
        }

        fun still(ms: Long) = repeat((ms / 10).toInt()) { sample(0.0) }

        /** Immobile, avec le moteur de vibration en marche (900 ms sur 2 200 ms). */
        fun stillVibrating(ms: Long, motorHz: Double, strength: Double) =
            repeat((ms / 10).toInt()) { i ->
                val on = (i * 10) % 2_200 < 900
                sample(if (on) strength * sin(2 * PI * motorHz * i / 100.0) else 0.0)
            }
    }

    @Test
    fun `1 - marche continue sans aucune alarme`() {
        for (cadence in listOf(75, 90, 110, 130, 160)) {
            for (amplitude in listOf(1.8, 2.5, 5.0)) {
                val rig = Rig(seed = cadence.toLong())
                rig.walk(60_000, cadence, amplitude)
                assertEquals("cadence $cadence, amplitude $amplitude", 0, rig.alarms)
                assertEquals(Phase.WALKING, rig.monitor.phase)
            }
        }
    }

    @Test
    fun `2 - arret puis alarme apres environ une seconde`() {
        for (seed in 1L..30L) {
            val rig = Rig(seed = seed)
            rig.walk(10_000 + seed * 37)
            val stoppedAt = rig.now
            rig.still(3_000)
            assertEquals(1, rig.alarms)
            val delay = rig.alarmAt - stoppedAt
            assertTrue("alarme après $delay ms", delay in 500..1_600)
        }
    }

    @Test
    fun `3 - la reprise coupe l'alarme`() {
        for (cadence in listOf(90, 110, 130)) {
            val rig = Rig(seed = cadence.toLong())
            rig.walk(10_000, cadence)
            rig.still(5_000)
            assertEquals(Phase.ALARM, rig.monitor.phase)
            val resumed = rig.now
            rig.walk(20_000, cadence)
            assertEquals(Phase.WALKING, rig.monitor.phase)
            val delay = rig.resumedAt - resumed
            // Sans STEP_DETECTOR : il faut voir au moins deux pas réguliers.
            assertTrue("cadence $cadence, coupée après $delay ms", delay in 1..1_800)
            assertEquals(1, rig.alarms)
        }
    }

    @Test
    fun `3 bis - un seul pas materiel suffit a couper l'alarme`() {
        val rig = Rig()
        rig.walk(10_000)
        rig.still(5_000)
        rig.monitor.onHardwareStep(rig.now, rig.now)
        assertEquals(Phase.WALKING, rig.monitor.phase)
    }

    @Test
    fun `6 - immobile, l'alarme est maintenue malgre les vibrations`() {
        for (motorHz in listOf(149.0, 151.0, 160.0, 175.0, 198.0, 201.5, 203.0, 230.0)) {
            val rig = Rig()
            rig.walk(10_000)
            rig.still(1_600)
            assertEquals(Phase.ALARM, rig.monitor.phase)
            rig.stillVibrating(60_000, motorHz, 1.2)
            assertEquals("moteur $motorHz Hz", Phase.ALARM, rig.monitor.phase)
            assertEquals(1, rig.alarms)
        }
    }

    @Test
    fun `aucune alarme avant les premiers pas`() {
        val rig = Rig()
        rig.still(30_000)
        assertEquals(Phase.WAITING, rig.monitor.phase)
        assertEquals(0, rig.alarms)
    }

    @Test
    fun `un choc isole n'est pas un pas`() {
        val detector = StepDetector()
        var steps = 0
        for (i in 0 until 1_000) {
            val shock = if (i in 500..508) 15f else 0f
            if (detector.onAccelerometer(i * 10L, 0f, 0f, 9.81f + shock)) steps++
        }
        assertEquals(0, steps)
    }

    @Test
    fun `tous les delais sont respectes`() {
        for (seconds in listOf(1, 2, 3, 5, 10)) {
            val monitor = InactivityMonitor(seconds * 1_000L, StopFilter.REACTIVE)
            monitor.start(0)
            monitor.onHardwareStep(500, 500)
            monitor.onTick(500 + seconds * 1_000L - 1, agitated = false)
            assertEquals(Phase.WALKING, monitor.phase)
            monitor.onTick(500 + seconds * 1_000L, agitated = false)
            assertEquals(Phase.ALARM, monitor.phase)
        }
    }

    @Test
    fun `un pas materiel livre en retard ne coupe pas l'alarme`() {
        val monitor = InactivityMonitor(1_000, StopFilter.BALANCED)
        monitor.start(0)
        monitor.onHardwareStep(1_000, 1_000)
        monitor.onTick(2_000, agitated = false)
        assertEquals(Phase.ALARM, monitor.phase)
        monitor.onHardwareStep(1_200, 3_000)
        assertEquals(Phase.ALARM, monitor.phase)
        // Pas fait après le début de l'alarme, même livré tard : vraie reprise.
        monitor.onHardwareStep(3_100, 4_900)
        assertEquals(Phase.WALKING, monitor.phase)
    }

    @Test
    fun `alarme coupee a la main puis rearmee par la marche`() {
        val monitor = InactivityMonitor()
        monitor.start(0)
        monitor.onHardwareStep(100, 100)
        monitor.onTick(5_000, agitated = false)
        monitor.mute()
        monitor.onTick(20_000, agitated = false)
        assertEquals(Phase.MUTED, monitor.phase)
        monitor.onHardwareStep(21_000, 21_000)
        monitor.onTick(23_000, agitated = false)
        assertEquals(Phase.ALARM, monitor.phase)
    }

    @Test
    fun `capteurs muets, aucune conclusion`() {
        val monitor = InactivityMonitor()
        monitor.start(0)
        monitor.onHardwareStep(100, 100)
        monitor.onTick(10_000, agitated = false, sensorsAlive = false)
        assertEquals(Phase.WALKING, monitor.phase)
        monitor.onTick(10_999, agitated = false)
        assertEquals(Phase.WALKING, monitor.phase)
        monitor.onTick(11_000, agitated = false)
        assertEquals(Phase.ALARM, monitor.phase)
    }

    @Test
    fun `apres stop plus rien ne se declenche`() {
        val monitor = InactivityMonitor()
        monitor.start(0)
        monitor.onHardwareStep(100, 100)
        monitor.stop()
        monitor.onHardwareStep(200, 200)
        monitor.onTick(9_000, agitated = false)
        assertEquals(Phase.IDLE, monitor.phase)
        assertFalse(monitor.inactivityMs(9_000) > 0)
    }
}
