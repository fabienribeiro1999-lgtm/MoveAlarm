package com.movealarm.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.movealarm.app.detection.Phase
import com.movealarm.app.sensors.SensorCapabilities
import com.movealarm.app.service.MonitorState
import java.util.Locale

@Composable
fun MainScreen(
    state: MonitorState,
    capabilities: SensorCapabilities,
    delaySeconds: Int,
    permissionDenied: Boolean,
    batteryRestricted: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onMute: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenAppPermissions: () -> Unit,
    onAllowBackground: () -> Unit,
) {
    val running = state.phase != Phase.IDLE
    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 24.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "MoveAlarm",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onOpenSettings) {
                Icon(Icons.Filled.Settings, contentDescription = "Paramètres")
            }
        }

        // Défile si l'écran est petit ou la police agrandie ; le bouton principal reste visible.
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
        ) {
            StateCircle(state, Modifier.padding(vertical = 12.dp))
            Text(
                explanation(state, delaySeconds),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 420.dp),
            )
            SensorStatus(state, capabilities)

            state.error?.let { Notice(it, isError = true) }
            if (permissionDenied) {
                Notice(
                    "Sans l'autorisation « Activité physique », Android interdit à MoveAlarm de compter vos pas.",
                    isError = true,
                    action = "Ouvrir les autorisations",
                    onAction = onOpenAppPermissions,
                )
            }
            if (batteryRestricted && !permissionDenied && state.phase != Phase.ALARM) {
                Notice(
                    "L'économie de batterie peut interrompre la détection écran éteint.",
                    action = "Autoriser en arrière-plan",
                    onAction = onAllowBackground,
                )
            }
        }

        Column(
            modifier = Modifier
                .widthIn(max = 480.dp)
                .fillMaxWidth()
                .padding(top = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (state.phase == Phase.ALARM) {
                OutlinedButton(onClick = onMute, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                    Text("Couper l'alarme")
                }
            }
            Button(
                onClick = if (running) onStop else onStart,
                modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
                shape = RoundedCornerShape(20.dp),
            ) {
                Text(
                    if (running) "ARRÊTER" else "DÉMARRER",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
private fun StateCircle(state: MonitorState, modifier: Modifier = Modifier) {
    val stopped = state.phase == Phase.ALARM || state.phase == Phase.MUTED
    val color by animateColorAsState(
        targetValue = when {
            stopped -> StateColors.Stopped
            state.phase == Phase.WALKING -> StateColors.Walking
            else -> StateColors.Idle
        },
        animationSpec = tween(350),
        label = "couleur d'état",
    )
    // L'anneau se remplit à mesure que le délai d'inactivité s'écoule.
    val progress by animateFloatAsState(
        targetValue = when {
            stopped -> 1f
            state.phase == Phase.WALKING ->
                (state.inactivityMs.toFloat() / state.thresholdMs).coerceIn(0f, 1f)
            else -> 0f
        },
        animationSpec = tween(120),
        label = "délai écoulé",
    )

    // Chaque pas détecté fait battre le cercle : on voit tout de suite que la détection vit.
    val beat = remember { Animatable(1f) }
    LaunchedEffect(state.steps) {
        if (state.steps > 0) {
            beat.snapTo(1.035f)
            beat.animateTo(1f, spring(stiffness = Spring.StiffnessMediumLow))
        }
    }

    Box(modifier.size(296.dp), contentAlignment = Alignment.Center) {
        if (state.phase == Phase.ALARM) AlarmWave(color)
        Canvas(Modifier.fillMaxSize()) {
            val radius = 124.dp.toPx() * beat.value
            drawCircle(color, radius)
            val ring = 138.dp.toPx()
            val stroke = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round)
            drawCircle(color.copy(alpha = 0.18f), ring, style = Stroke(width = 5.dp.toPx()))
            if (progress > 0f) {
                drawArc(
                    color = color,
                    startAngle = -90f,
                    sweepAngle = 360f * progress,
                    useCenter = false,
                    topLeft = Offset(center.x - ring, center.y - ring),
                    size = Size(ring * 2, ring * 2),
                    style = stroke,
                )
            }
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.widthIn(max = 208.dp),
        ) {
            Text(
                label(state.phase),
                color = StateColors.OnState,
                fontSize = 23.sp,
                lineHeight = 28.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            if (state.phase == Phase.WALKING || stopped) {
                Text(
                    formatInactivity(state.inactivityMs),
                    color = StateColors.OnState,
                    fontSize = 44.sp,
                    lineHeight = 52.sp,
                    fontWeight = FontWeight.Light,
                    // Chiffres à largeur fixe : le compteur ne tremble pas.
                    style = MaterialTheme.typography.displaySmall.copy(fontFeatureSettings = "tnum"),
                )
                Text("sans pas", color = StateColors.OnState, fontSize = 15.sp)
            }
        }
    }
}

/** Onde qui s'échappe du cercle tant que l'alarme sonne. */
@Composable
private fun AlarmWave(color: Color) {
    val transition = rememberInfiniteTransition(label = "onde")
    val wave by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1_100, easing = FastOutSlowInEasing), RepeatMode.Restart),
        label = "rayon de l'onde",
    )
    Canvas(Modifier.fillMaxSize()) {
        drawCircle(color.copy(alpha = 0.35f * (1f - wave)), (124f + 24f * wave).dp.toPx())
    }
}

@Composable
private fun SensorStatus(state: MonitorState, capabilities: SensorCapabilities) {
    val (ok, text) = when {
        !capabilities.canDetectSteps -> false to "Aucun capteur de mouvement sur ce téléphone"
        state.sensorsStalled -> false to "Le téléphone ne transmet plus les mesures"
        !capabilities.stepDetector -> false to "Pas de détecteur de pas : accéléromètre seul, moins précis"
        !capabilities.accelerometer -> false to "Pas d'accéléromètre : réaction plus lente"
        state.phase == Phase.IDLE -> true to "Capteurs présents"
        else -> true to "Capteurs actifs · ${state.steps} pas"
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Spacer(
            Modifier
                .size(10.dp)
                .background(if (ok) StateColors.Walking else MaterialTheme.colorScheme.error, CircleShape),
        )
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 10.dp))
    }
}

@Composable
private fun Notice(
    text: String,
    isError: Boolean = false,
    action: String? = null,
    onAction: () -> Unit = {},
) {
    Column(
        modifier = Modifier
            .widthIn(max = 480.dp)
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(16.dp))
            .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = if (action == null) 14.dp else 4.dp),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
        if (action != null) {
            TextButton(onClick = onAction, modifier = Modifier.align(Alignment.End)) { Text(action) }
        }
    }
}

private fun label(phase: Phase) = when (phase) {
    Phase.IDLE -> "PRÊT"
    Phase.WAITING -> "EN ATTENTE"
    Phase.WALKING -> "EN MARCHE"
    Phase.ALARM, Phase.MUTED -> "ARRÊT DÉTECTÉ"
}

private fun explanation(state: MonitorState, delaySeconds: Int): String = when (state.phase) {
    Phase.IDLE -> "L'alarme sonnera après $delaySeconds s sans pas."
    Phase.WAITING -> "Marchez : la surveillance commence à vos premiers pas."
    Phase.WALKING -> "Continuez, tout va bien."
    Phase.ALARM -> "Reprenez la marche pour couper l'alarme."
    Phase.MUTED -> "Alarme coupée. Elle se réarmera dès que vous marcherez."
}

private fun formatInactivity(ms: Long): String =
    if (ms < 60_000) {
        String.format(Locale.FRANCE, "%.1f s", ms / 1_000f)
    } else {
        String.format(Locale.FRANCE, "%d:%02d", ms / 60_000, ms / 1_000 % 60)
    }
