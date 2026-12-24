package com.movealarm.app.detection

/** Étapes d'une session de surveillance. */
enum class Phase {
    /** Surveillance arrêtée. */
    IDLE,

    /** Démarrée, mais aucun pas encore détecté : on ne sonne pas. */
    WAITING,
    WALKING,

    /** Arrêt détecté, l'alarme sonne. */
    ALARM,

    /** Arrêt détecté, alarme coupée à la main jusqu'à la reprise de la marche. */
    MUTED,
}

/**
 * Filtrage des faux arrêts.
 *
 * @param maxExtensionMs temps ajouté au maximum au délai choisi en cas de doute
 * @param cadenceFactor le délai couvre au moins ce multiple de l'intervalle habituel entre deux pas
 * @param latencyCreditMs retard de livraison toléré pour STEP_DETECTOR
 */
enum class StopFilter(
    val maxExtensionMs: Long,
    val cadenceFactor: Double,
    val latencyCreditMs: Long,
) {
    REACTIVE(0, 0.0, 0),
    BALANCED(500, 1.5, 300),
    TOLERANT(1_500, 2.0, 1_500),
}

/**
 * Décide si l'utilisateur marche ou s'est arrêté. Ne connaît ni Android, ni les capteurs, ni le son.
 * Tous les temps sont en millisecondes sur une même horloge monotone. Non thread-safe.
 */
class InactivityMonitor(var delayMs: Long = 1_000, var filter: StopFilter = StopFilter.BALANCED) {

    var phase = Phase.IDLE
        private set

    private var lastActivityMs = 0L
    private var alarmStartedMs = 0L
    private var lastStepMs = 0L
    private var averageIntervalMs = 0.0

    fun start(nowMs: Long) {
        phase = Phase.WAITING
        lastActivityMs = nowMs
        lastStepMs = nowMs
        averageIntervalMs = 0.0
    }

    fun stop() {
        phase = Phase.IDLE
    }

    /** Coupe l'alarme en cours ; elle pourra resonner au prochain arrêt, après une reprise. */
    fun mute() {
        if (phase == Phase.ALARM) phase = Phase.MUTED
    }

    /** Pas du capteur matériel : [stepMs] est l'instant du pas, [nowMs] celui de sa réception. */
    fun onHardwareStep(stepMs: Long, nowMs: Long) {
        val credited = minOf(nowMs, stepMs + filter.latencyCreditMs)
        when (phase) {
            Phase.IDLE -> Unit
            Phase.WALKING -> {
                learnCadence(stepMs)
                lastActivityMs = maxOf(lastActivityMs, credited)
            }
            Phase.WAITING -> if (nowMs - credited < delayMs) walk(stepMs, nowMs)
            // Un pas livré en retard mais antérieur à l'arrêt ne doit pas couper l'alarme.
            Phase.ALARM, Phase.MUTED ->
                if (stepMs >= alarmStartedMs || nowMs - credited < delayMs) walk(stepMs, nowMs)
        }
    }

    /** Pas reconnu en direct dans l'accéléromètre. */
    fun onAccelerometerStep(nowMs: Long) {
        when (phase) {
            Phase.IDLE -> Unit
            Phase.WALKING -> {
                learnCadence(nowMs)
                lastActivityMs = nowMs
            }
            else -> walk(nowMs, nowMs)
        }
    }

    /**
     * À appeler régulièrement.
     *
     * @param agitated le téléphone bouge encore : on accorde le délai supplémentaire du filtre
     * @param sensorsAlive faux si les capteurs ne répondent plus : on ne peut alors rien conclure
     */
    fun onTick(nowMs: Long, agitated: Boolean, sensorsAlive: Boolean = true) {
        if (phase != Phase.WALKING) return
        if (!sensorsAlive) {
            lastActivityMs = nowMs
            return
        }
        val limit = if (agitated) delayMs + filter.maxExtensionMs else thresholdMs()
        if (nowMs - lastActivityMs >= limit) {
            phase = Phase.ALARM
            alarmStartedMs = nowMs
        }
    }

    fun inactivityMs(nowMs: Long): Long = when (phase) {
        Phase.IDLE, Phase.WAITING -> 0
        else -> (nowMs - lastActivityMs).coerceAtLeast(0)
    }

    /** Délai réellement appliqué : un marcheur lent obtient un peu plus que le délai choisi. */
    fun thresholdMs(): Long =
        (averageIntervalMs * filter.cadenceFactor).toLong()
            .coerceIn(delayMs, delayMs + filter.maxExtensionMs)

    private fun walk(stepMs: Long, nowMs: Long) {
        phase = Phase.WALKING
        lastActivityMs = nowMs
        lastStepMs = stepMs
    }

    private fun learnCadence(stepMs: Long) {
        val interval = stepMs - lastStepMs
        // Trop court : le même pas vu par les deux capteurs.
        if (interval < 280) return
        lastStepMs = stepMs
        if (interval > 2_000) return
        averageIntervalMs =
            if (averageIntervalMs == 0.0) interval.toDouble()
            else averageIntervalMs + (interval - averageIntervalMs) * 0.2
    }
}
