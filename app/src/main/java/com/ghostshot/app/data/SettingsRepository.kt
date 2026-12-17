package com.ghostshot.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "ghostshot_settings")

enum class DeletionMode {
    PERMANENT,
    BIN
}

data class GhostShotSettings(
    val presets: List<TimerPreset> = TimerPreset.DEFAULTS,
    val screenshotFolderUri: String? = null,
    val screenshotFolderDisplay: String? = null,
    val deletionMode: DeletionMode = DeletionMode.PERMANENT,
    val waitingCount: Int = 0,
    val deletedCount: Int = 0,
    val freedBytes: Long = 0L
) {
    val activePresets: List<TimerPreset>
        get() = presets.filter { it.enabled }.ifEmpty { listOf(presets.first()) }
}

class SettingsRepository(private val context: Context) {

    private object Keys {
        val FOLDER_URI = stringPreferencesKey("screenshot_folder_uri")
        val FOLDER_DISPLAY = stringPreferencesKey("screenshot_folder_display")
        val DELETION_MODE = stringPreferencesKey("deletion_mode")
        val DELETED_COUNT = intPreferencesKey("deleted_count")
        val FREED_BYTES = longPreferencesKey("freed_bytes")

        fun presetValue(id: Int) = intPreferencesKey("preset_${id}_value")
        fun presetUnit(id: Int) = stringPreferencesKey("preset_${id}_unit")
        fun presetEnabled(id: Int) = booleanPreferencesKey("preset_${id}_enabled")
    }

    val settingsFlow: Flow<GhostShotSettings> = context.dataStore.data.map { prefs ->
        val presets = TimerPreset.DEFAULTS.map { default ->
            val value = (prefs[Keys.presetValue(default.id)] ?: default.value).coerceAtLeast(1)
            val unitName = prefs[Keys.presetUnit(default.id)]
            val unit = unitName?.let {
                runCatching { DurationUnit.valueOf(it) }.getOrNull()
            } ?: default.unit
            val enabled = prefs[Keys.presetEnabled(default.id)] ?: default.enabled
            TimerPreset(id = default.id, value = value, unit = unit, enabled = enabled)
        }

        val normalized = if (presets.none { it.enabled }) {
            presets.mapIndexed { idx, preset ->
                if (idx == 0) preset.copy(enabled = true) else preset
            }
        } else {
            presets
        }

        val mode = prefs[Keys.DELETION_MODE]?.let {
            runCatching { DeletionMode.valueOf(it) }.getOrNull()
        } ?: DeletionMode.PERMANENT

        GhostShotSettings(
            presets = normalized,
            screenshotFolderUri = prefs[Keys.FOLDER_URI],
            screenshotFolderDisplay = prefs[Keys.FOLDER_DISPLAY],
            deletionMode = mode,
            waitingCount = 0,
            deletedCount = prefs[Keys.DELETED_COUNT] ?: 0,
            freedBytes = prefs[Keys.FREED_BYTES] ?: 0L
        )
    }

    suspend fun updatePreset(id: Int, value: Int, unit: DurationUnit, enabled: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[Keys.presetValue(id)] = value.coerceAtLeast(1)
            prefs[Keys.presetUnit(id)] = unit.name
            prefs[Keys.presetEnabled(id)] = enabled
        }
    }

    suspend fun applyPresetCount(count: Int) {
        val target = count.coerceIn(1, TimerPreset.MAX_SLOTS)
        context.dataStore.edit { prefs ->
            TimerPreset.DEFAULTS.forEachIndexed { index, _ ->
                prefs[Keys.presetEnabled(index)] = index < target
            }
        }
    }

    suspend fun setDeletionMode(mode: DeletionMode) {
        context.dataStore.edit { prefs ->
            prefs[Keys.DELETION_MODE] = mode.name
        }
    }

    suspend fun saveScreenshotFolder(uri: String, displayPath: String) {
        context.dataStore.edit { prefs ->
            prefs[Keys.FOLDER_URI] = uri
            prefs[Keys.FOLDER_DISPLAY] = displayPath
        }
    }

    suspend fun recordDeletion(sizeBytes: Long) {
        recordDeletions(count = 1, sizeBytes = sizeBytes)
    }

    suspend fun recordDeletions(count: Int, sizeBytes: Long) {
        if (count <= 0 && sizeBytes <= 0L) return
        context.dataStore.edit { prefs ->
            val currentCount = prefs[Keys.DELETED_COUNT] ?: 0
            val currentBytes = prefs[Keys.FREED_BYTES] ?: 0L
            prefs[Keys.DELETED_COUNT] = currentCount + count.coerceAtLeast(0)
            prefs[Keys.FREED_BYTES] = currentBytes + sizeBytes.coerceAtLeast(0L)
        }
    }
}
