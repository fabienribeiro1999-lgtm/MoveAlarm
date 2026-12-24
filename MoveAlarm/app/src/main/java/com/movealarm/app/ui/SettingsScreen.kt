package com.movealarm.app.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import com.movealarm.app.alarm.AlarmManager
import com.movealarm.app.detection.Sensitivity
import com.movealarm.app.detection.StopFilter
import com.movealarm.app.settings.MonitorSettings
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

@Composable
fun SettingsScreen(
    settings: MonitorSettings,
    onChange: ((MonitorSettings) -> MonitorSettings) -> Unit,
    onBack: () -> Unit,
) {
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Retour")
            }
            Text(
                "Paramètres",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 4.dp),
            )
        }
        Column(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(32.dp),
        ) {
            Setting("Délai de déclenchement", "Temps sans pas avant que l'alarme sonne.") {
                Choices(
                    options = MonitorSettings.DELAYS,
                    selected = settings.delaySeconds,
                    text = { "$it s" },
                    onSelect = { value -> onChange { it.copy(delaySeconds = value) } },
                )
            }
            SoundSetting(settings, onChange)
            VibrationSetting(settings, onChange)
            Setting(
                "Sensibilité de détection",
                when (settings.sensitivity) {
                    Sensitivity.LOW -> "Ne retient que les pas francs. Si l'alarme se coupe sans que vous marchiez."
                    Sensitivity.MEDIUM -> "Convient à une marche normale, téléphone en poche ou en main."
                    Sensitivity.HIGH -> "Repère les pas légers. Si l'alarme sonne alors que vous marchez."
                },
            ) {
                Choices(
                    options = Sensitivity.entries,
                    selected = settings.sensitivity,
                    text = {
                        when (it) {
                            Sensitivity.LOW -> "Faible"
                            Sensitivity.MEDIUM -> "Moyenne"
                            Sensitivity.HIGH -> "Élevée"
                        }
                    },
                    onSelect = { value -> onChange { it.copy(sensitivity = value) } },
                )
            }
            Setting(
                "Filtrage des faux arrêts",
                when (settings.filter) {
                    StopFilter.REACTIVE -> "Sonne dès la fin du délai, au risque de fausses alertes."
                    StopFilter.BALANCED -> "Attend jusqu'à 0,5 s de plus si vous marchez lentement ou bougez encore."
                    StopFilter.TOLERANT -> "Attend jusqu'à 1,5 s de plus en cas de doute."
                },
            ) {
                Choices(
                    options = StopFilter.entries,
                    selected = settings.filter,
                    text = {
                        when (it) {
                            StopFilter.REACTIVE -> "Réactif"
                            StopFilter.BALANCED -> "Équilibré"
                            StopFilter.TOLERANT -> "Tolérant"
                        }
                    },
                    onSelect = { value -> onChange { it.copy(filter = value) } },
                )
            }
        }
    }
}

@Composable
private fun SoundSetting(
    settings: MonitorSettings,
    onChange: ((MonitorSettings) -> MonitorSettings) -> Unit,
) {
    val context = LocalContext.current
    val soundName = remember(settings.soundUri) { soundName(context, settings.soundUri) }
    var volume by remember(settings.volumePercent) { mutableFloatStateOf(settings.volumePercent.toFloat()) }
    var listening by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            val uri = IntentCompat.getParcelableExtra(
                data, RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java,
            )
            if (uri != null) onChange { it.copy(soundUri = uri.toString()) }
        }
    }

    // Écoute de la sonnerie seule, sans toucher à la surveillance.
    val preview = remember { AlarmManager(context) }
    DisposableEffect(preview) { onDispose { preview.release() } }
    LaunchedEffect(listening, settings) {
        if (listening) {
            preview.prepare(settings.copy(vibration = false))
            preview.start()
            delay(4_000)
            listening = false
        }
        preview.stop()
    }

    Setting("Sonnerie", soundName) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(
                onClick = {
                    val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
                        .putExtra(
                            RingtoneManager.EXTRA_RINGTONE_TYPE,
                            RingtoneManager.TYPE_ALARM or RingtoneManager.TYPE_RINGTONE,
                        )
                        .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                        .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, false)
                        .putExtra(
                            RingtoneManager.EXTRA_RINGTONE_EXISTING_URI,
                            settings.soundUri?.let(Uri::parse),
                        )
                    try {
                        picker.launch(intent)
                    } catch (e: ActivityNotFoundException) {
                        // Pas de sélecteur sur ce téléphone : la sonnerie MoveAlarm reste utilisée.
                    }
                },
            ) { Text("Choisir") }
            TextButton(onClick = { listening = !listening }) { Text(if (listening) "Arrêter" else "Écouter") }
        }
        if (settings.soundUri != null) {
            TextButton(onClick = { onChange { it.copy(soundUri = null) } }) {
                Text("Reprendre la sonnerie MoveAlarm")
            }
        }
    }
    Setting("Volume", "${volume.roundToInt()} % du volume d'alarme du téléphone.") {
        Slider(
            value = volume,
            onValueChange = { volume = it },
            onValueChangeFinished = { onChange { it.copy(volumePercent = volume.roundToInt()) } },
            valueRange = 10f..100f,
            modifier = Modifier.semantics { contentDescription = "Volume de l'alarme" },
        )
    }
}

@Composable
private fun VibrationSetting(
    settings: MonitorSettings,
    onChange: ((MonitorSettings) -> MonitorSettings) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(
                value = settings.vibration,
                role = Role.Switch,
                onValueChange = { on -> onChange { it.copy(vibration = on) } },
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text("Vibration", style = MaterialTheme.typography.titleMedium)
            Text(
                "Vibre en même temps que la sonnerie.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = settings.vibration, onCheckedChange = null)
    }
}

@Composable
private fun Setting(title: String, description: String, content: @Composable () -> Unit) {
    Column {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(
            description,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp, bottom = 12.dp),
        )
        content()
    }
}

@Composable
private fun <T> Choices(options: List<T>, selected: T, text: (T) -> String, onSelect: (T) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(4.dp)
            .selectableGroup(),
    ) {
        options.forEach { option ->
            val isSelected = option == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (isSelected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.surfaceVariant,
                    )
                    .selectable(isSelected, role = Role.RadioButton, onClick = { onSelect(option) }),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text(option),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isSelected) MaterialTheme.colorScheme.onPrimary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun soundName(context: Context, uri: String?): String {
    if (uri == null) return "MoveAlarm (fournie avec l'application)"
    return try {
        RingtoneManager.getRingtone(context, Uri.parse(uri))?.getTitle(context)
    } catch (e: SecurityException) {
        null
    } ?: "Sonnerie personnalisée"
}
