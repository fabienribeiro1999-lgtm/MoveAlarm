package com.movealarm.app

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.movealarm.app.sensors.SensorRepository
import com.movealarm.app.service.MovementDetectionService
import com.movealarm.app.settings.SettingsRepository
import com.movealarm.app.ui.MainScreen
import com.movealarm.app.ui.MoveAlarmTheme
import com.movealarm.app.ui.SettingsScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MoveAlarmTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    MoveAlarmApp()
                }
            }
        }
    }
}

@Composable
private fun MoveAlarmApp() {
    val context = LocalContext.current
    val repository = remember { SettingsRepository.get(context) }
    val capabilities = remember { SensorRepository(context).capabilities }
    val settings by repository.settings.collectAsStateWithLifecycle()
    val state by MovementDetectionService.state.collectAsStateWithLifecycle()

    var showSettings by rememberSaveable { mutableStateOf(false) }
    var permissionDenied by rememberSaveable { mutableStateOf(false) }
    var batteryRestricted by remember { mutableStateOf(isBatteryRestricted(context)) }

    // L'utilisateur peut revenir des réglages Android avec d'autres autorisations.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        batteryRestricted = isBatteryRestricted(context)
        if (hasActivityPermission(context)) permissionDenied = false
    }

    val permissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            // Sans notifications, la surveillance fonctionne quand même : seule celle-ci est bloquante.
            permissionDenied = !hasActivityPermission(context)
            if (!permissionDenied) MovementDetectionService.start(context)
        }

    fun startMonitoring() {
        MovementDetectionService.reportError(null)
        val missing = requiredPermissions().filterNot { isGranted(context, it) }
        when {
            !capabilities.canDetectSteps -> MovementDetectionService.reportError(
                "Ce téléphone n'a ni détecteur de pas ni accéléromètre : MoveAlarm ne peut pas fonctionner.",
            )
            missing.isEmpty() -> MovementDetectionService.start(context)
            else -> permissionLauncher.launch(missing.toTypedArray())
        }
    }

    Crossfade(targetState = showSettings, label = "écran") { inSettings ->
        if (inSettings) {
            BackHandler { showSettings = false }
            SettingsScreen(
                settings = settings,
                onChange = repository::update,
                onBack = { showSettings = false },
            )
        } else {
            MainScreen(
                state = state,
                capabilities = state.sensors ?: capabilities,
                delaySeconds = settings.delaySeconds,
                permissionDenied = permissionDenied,
                batteryRestricted = batteryRestricted,
                onStart = ::startMonitoring,
                onStop = { MovementDetectionService.stop(context) },
                onMute = { MovementDetectionService.mute(context) },
                onOpenSettings = { showSettings = true },
                onOpenAppPermissions = { openAppDetails(context) },
                onAllowBackground = { requestBatteryExemption(context) },
            )
        }
    }
}

private fun requiredPermissions() = buildList {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) add(Manifest.permission.ACTIVITY_RECOGNITION)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
}

private fun isGranted(context: Context, permission: String) =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

private fun hasActivityPermission(context: Context) =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
        isGranted(context, Manifest.permission.ACTIVITY_RECOGNITION)

private fun isBatteryRestricted(context: Context): Boolean {
    val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    return !power.isIgnoringBatteryOptimizations(context.packageName)
}

private fun openAppDetails(context: Context) {
    context.startActivity(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")),
    )
}

private fun requestBatteryExemption(context: Context) {
    try {
        context.startActivity(
            Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:${context.packageName}"),
            ),
        )
    } catch (e: ActivityNotFoundException) {
        openAppDetails(context)
    }
}
