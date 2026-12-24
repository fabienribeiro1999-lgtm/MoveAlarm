package com.movealarm.app.settings

import android.content.Context
import androidx.core.content.edit
import com.movealarm.app.detection.Sensitivity
import com.movealarm.app.detection.StopFilter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class MonitorSettings(
    val delaySeconds: Int = 1,
    /** Adresse de la sonnerie choisie, ou null pour celle fournie avec l'application. */
    val soundUri: String? = null,
    val volumePercent: Int = 80,
    val vibration: Boolean = true,
    val sensitivity: Sensitivity = Sensitivity.MEDIUM,
    val filter: StopFilter = StopFilter.BALANCED,
) {
    companion object {
        val DELAYS = listOf(1, 2, 3, 5, 10)
    }
}

/** Réglages conservés sur le téléphone, partagés entre l'interface et le service. */
class SettingsRepository private constructor(context: Context) {

    private val preferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(load())
    val settings: StateFlow<MonitorSettings> = state.asStateFlow()

    fun update(change: (MonitorSettings) -> MonitorSettings) {
        val next = change(state.value)
        state.value = next
        preferences.edit {
            putInt("delay", next.delaySeconds)
            putString("sound", next.soundUri)
            putInt("volume", next.volumePercent)
            putBoolean("vibration", next.vibration)
            putString("sensitivity", next.sensitivity.name)
            putString("filter", next.filter.name)
        }
    }

    private fun load(): MonitorSettings {
        val default = MonitorSettings()
        return MonitorSettings(
            delaySeconds = preferences.getInt("delay", default.delaySeconds)
                .takeIf { it in MonitorSettings.DELAYS } ?: default.delaySeconds,
            soundUri = preferences.getString("sound", null),
            volumePercent = preferences.getInt("volume", default.volumePercent).coerceIn(10, 100),
            vibration = preferences.getBoolean("vibration", default.vibration),
            sensitivity = Sensitivity.entries
                .find { it.name == preferences.getString("sensitivity", null) } ?: default.sensitivity,
            filter = StopFilter.entries
                .find { it.name == preferences.getString("filter", null) } ?: default.filter,
        )
    }

    companion object {
        @Volatile
        private var instance: SettingsRepository? = null

        fun get(context: Context): SettingsRepository = instance ?: synchronized(this) {
            instance ?: SettingsRepository(context.applicationContext).also { instance = it }
        }
    }
}
