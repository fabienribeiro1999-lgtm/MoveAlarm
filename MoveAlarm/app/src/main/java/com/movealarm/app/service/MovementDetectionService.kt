package com.movealarm.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.movealarm.app.MainActivity
import com.movealarm.app.R
import com.movealarm.app.alarm.AlarmManager
import com.movealarm.app.detection.InactivityMonitor
import com.movealarm.app.detection.Phase
import com.movealarm.app.detection.StepDetector
import com.movealarm.app.sensors.SensorCapabilities
import com.movealarm.app.sensors.SensorRepository
import com.movealarm.app.settings.MonitorSettings
import com.movealarm.app.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Ce que l'interface a besoin de savoir de la surveillance en cours. */
data class MonitorState(
    val phase: Phase = Phase.IDLE,
    val inactivityMs: Long = 0,
    val thresholdMs: Long = 1_000,
    val steps: Int = 0,
    /** Capteurs activés par Android pour cette session, null hors session. */
    val sensors: SensorCapabilities? = null,
    /** Android ou le fabricant a cessé de livrer les mesures. */
    val sensorsStalled: Boolean = false,
    val error: String? = null,
)

/**
 * Relie capteurs, détection et alarme, écran éteint compris.
 * Tout le travail se fait sur un seul thread dédié : aucun verrou nécessaire.
 */
class MovementDetectionService : Service(), SensorRepository.Listener {

    private lateinit var thread: HandlerThread
    private lateinit var handler: Handler
    private lateinit var wakeLock: PowerManager.WakeLock
    private lateinit var sensors: SensorRepository
    private lateinit var alarm: AlarmManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val stepDetector = StepDetector()
    private val monitor = InactivityMonitor()

    private var active: SensorCapabilities? = null
    private var hardwareSteps = 0
    private var countedSteps = 0
    private var accelerometerSteps = 0
    private var stalled = false
    private var lastRestartMs = 0L
    private var notified: Pair<Phase, Boolean>? = null

    private val ticker = object : Runnable {
        override fun run() {
            tick()
            handler.postDelayed(this, TICK_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannels()
        thread = HandlerThread("movealarm", Process.THREAD_PRIORITY_URGENT_AUDIO).apply { start() }
        handler = Handler(thread.looper)
        sensors = SensorRepository(this)
        alarm = AlarmManager(this)
        wakeLock = (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MoveAlarm:detection")
            .apply { setReferenceCounted(false) }

        scope.launch {
            SettingsRepository.get(this@MovementDetectionService).settings.collect { settings ->
                handler.post { applySettings(settings) }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_MUTE -> {
                if (mutableState.value.phase == Phase.IDLE) stopSelf()
                handler.post {
                    monitor.mute()
                    publish()
                }
                return START_STICKY
            }
        }
        // ACTION_START, ou intent nul : Android relance le service après l'avoir tué.
        if (!enterForeground()) {
            stopSelf()
            return START_NOT_STICKY
        }
        handler.post(::startMonitoring)
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        val error = mutableState.value.error
        handler.removeCallbacks(ticker)
        handler.post {
            handler.removeCallbacks(ticker)
            sensors.stop()
            alarm.release()
            monitor.stop()
            if (wakeLock.isHeld) wakeLock.release()
            getSystemService(NotificationManager::class.java).run {
                cancel(ALARM_NOTIFICATION)
                cancel(STATUS_NOTIFICATION)
            }
            mutableState.value = MonitorState(error = error)
        }
        thread.quitSafely()
        super.onDestroy()
    }

    // --- Tout ce qui suit s'exécute sur le thread de détection ---

    private fun applySettings(settings: MonitorSettings) {
        monitor.delayMs = settings.delaySeconds * 1_000L
        monitor.filter = settings.filter
        stepDetector.sensitivity = settings.sensitivity
        alarm.prepare(settings)
        stepDetector.deviceVibrating = alarm.isVibrating
        if (monitor.phase != Phase.IDLE) publish()
    }

    @Suppress("WakelockTimeout") // Libéré dans onDestroy : la session dure ce que dure la marche.
    private fun startMonitoring() {
        if (monitor.phase != Phase.IDLE) return
        wakeLock.acquire()
        applySettings(SettingsRepository.get(this).settings.value)
        hardwareSteps = 0
        countedSteps = 0
        accelerometerSteps = 0
        stalled = false
        val started = sensors.start(handler, this)
        if (!started.canDetectSteps) {
            fail(
                if (sensors.capabilities.canDetectSteps) {
                    "Android a refusé l'accès aux capteurs de mouvement."
                } else {
                    "Ce téléphone n'a ni détecteur de pas ni accéléromètre : MoveAlarm ne peut pas fonctionner."
                },
            )
            return
        }
        active = started
        stepDetector.reset()
        monitor.start(SystemClock.elapsedRealtime())
        publish()
        handler.post(ticker)
    }

    override fun onHardwareStep(stepMs: Long) {
        hardwareSteps++
        monitor.onHardwareStep(stepMs, SystemClock.elapsedRealtime())
        publish()
    }

    override fun onStepCount(steps: Int) {
        // Sans STEP_DETECTOR, une hausse du compteur reste une preuve de marche, plus tardive.
        if (active?.stepDetector == false && steps > countedSteps) {
            val now = SystemClock.elapsedRealtime()
            monitor.onHardwareStep(now, now)
        }
        countedSteps = steps
        publish()
    }

    override fun onAcceleration(timeMs: Long, x: Float, y: Float, z: Float) {
        if (stepDetector.onAccelerometer(timeMs, x, y, z)) {
            accelerometerSteps++
            monitor.onAccelerometerStep(SystemClock.elapsedRealtime())
            publish()
        }
    }

    private fun tick() {
        val now = SystemClock.elapsedRealtime()
        stalled = active?.accelerometer == true && now - sensors.lastAccelerationMs > STALL_MS
        if (stalled && now - lastRestartMs > RESTART_MS) {
            lastRestartMs = now
            Log.w(TAG, "Capteurs muets, nouvelle inscription")
            sensors.register(handler, this)
        }
        monitor.onTick(now, stepDetector.isAgitated && !stalled, sensorsAlive = !stalled)
        publish()
    }

    /** Aligne l'alarme, la notification et l'interface sur l'état du moniteur. */
    private fun publish() {
        if (monitor.phase == Phase.ALARM) alarm.start() else alarm.stop()
        stepDetector.deviceVibrating = alarm.isVibrating

        mutableState.value = MonitorState(
            phase = monitor.phase,
            // Au dixième près : inutile de redessiner l'écran plus souvent.
            inactivityMs = monitor.inactivityMs(SystemClock.elapsedRealtime()) / 100 * 100,
            thresholdMs = monitor.thresholdMs(),
            steps = if (active?.stepDetector == true) maxOf(hardwareSteps, countedSteps) else accelerometerSteps,
            sensors = active,
            sensorsStalled = stalled,
        )

        val visible = monitor.phase to stalled
        if (visible != notified && monitor.phase != Phase.IDLE) {
            notified = visible
            val manager = getSystemService(NotificationManager::class.java)
            manager.notify(STATUS_NOTIFICATION, statusNotification(monitor.phase, stalled))
            if (monitor.phase == Phase.ALARM) {
                manager.notify(ALARM_NOTIFICATION, alarmNotification())
            } else {
                manager.cancel(ALARM_NOTIFICATION)
            }
        }
    }

    private fun fail(message: String) {
        mutableState.value = MonitorState(error = message)
        stopSelf()
    }

    // --- Notifications ---

    private fun enterForeground(): Boolean = try {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH
        } else {
            0
        }
        val state = mutableState.value
        ServiceCompat.startForeground(
            this,
            STATUS_NOTIFICATION,
            statusNotification(if (state.phase == Phase.IDLE) Phase.WAITING else state.phase, state.sensorsStalled),
            type,
        )
        true
    } catch (e: RuntimeException) {
        // SecurityException (autorisation retirée) ou démarrage interdit depuis l'arrière-plan.
        Log.e(TAG, "Service au premier plan refusé", e)
        mutableState.value = MonitorState(
            error = "Android a refusé la surveillance en arrière-plan. Ouvrez MoveAlarm et relancez.",
        )
        false
    }

    private fun createChannels() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(STATUS_CHANNEL, "Surveillance en cours", NotificationManager.IMPORTANCE_LOW),
        )
        manager.createNotificationChannel(
            NotificationChannel(ALARM_CHANNEL, "Arrêt détecté", NotificationManager.IMPORTANCE_HIGH).apply {
                // Le son et la vibration sont gérés par AlarmManager, pas par la notification.
                setSound(null, null)
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            },
        )
    }

    private fun statusNotification(phase: Phase, stalled: Boolean): Notification {
        val text = when {
            stalled -> "Capteurs bloqués par le téléphone : détection suspendue"
            phase == Phase.WALKING -> "En marche"
            phase == Phase.ALARM -> "Arrêt détecté"
            phase == Phase.MUTED -> "Alarme coupée jusqu'à la reprise de la marche"
            else -> "En attente de vos premiers pas"
        }
        return notification(STATUS_CHANNEL)
            .setContentTitle("MoveAlarm")
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .addAction(0, "Arrêter", serviceIntent(ACTION_STOP))
            .build()
    }

    private fun alarmNotification(): Notification = notification(ALARM_CHANNEL)
        .setContentTitle("Arrêt détecté")
        .setContentText("Reprenez la marche pour couper l'alarme")
        .setCategory(NotificationCompat.CATEGORY_ALARM)
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setOngoing(true)
        .addAction(0, "Couper l'alarme", serviceIntent(ACTION_MUTE))
        .build()

    private fun notification(channel: String) = NotificationCompat.Builder(this, channel)
        .setSmallIcon(R.drawable.ic_notification)
        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        .setContentIntent(
            PendingIntent.getActivity(
                this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
            ),
        )

    private fun serviceIntent(action: String): PendingIntent = PendingIntent.getService(
        this, action.hashCode(), intent(this, action), PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        private const val TAG = "MoveAlarm"
        private const val TICK_MS = 50L
        private const val STALL_MS = 2_000L
        private const val RESTART_MS = 5_000L
        private const val STATUS_NOTIFICATION = 1
        private const val ALARM_NOTIFICATION = 2
        private const val STATUS_CHANNEL = "status"
        private const val ALARM_CHANNEL = "alarm"
        private const val ACTION_START = "com.movealarm.app.START"
        private const val ACTION_STOP = "com.movealarm.app.STOP"
        private const val ACTION_MUTE = "com.movealarm.app.MUTE"

        private val mutableState = MutableStateFlow(MonitorState())
        val state: StateFlow<MonitorState> = mutableState.asStateFlow()

        private fun intent(context: Context, action: String) =
            Intent(context, MovementDetectionService::class.java).setAction(action)

        /** À appeler depuis l'application visible, autorisation d'activité physique accordée. */
        fun start(context: Context) =
            ContextCompat.startForegroundService(context, intent(context, ACTION_START))

        fun stop(context: Context) {
            context.stopService(Intent(context, MovementDetectionService::class.java))
        }

        fun mute(context: Context) {
            context.startService(intent(context, ACTION_MUTE))
        }

        /** Signale un problème repéré avant même le démarrage du service. */
        fun reportError(message: String?) {
            mutableState.value = mutableState.value.copy(error = message)
        }
    }
}
