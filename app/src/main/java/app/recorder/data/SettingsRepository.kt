package app.recorder.data

import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import app.recorder.domain.*
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.store by preferencesDataStore("settings")

@Singleton
class SettingsRepository @Inject constructor(@ApplicationContext private val context: Context) {
    private object K {
        val theme = stringPreferencesKey("theme")
        val format = stringPreferencesKey("format")
        val bitrate = intPreferencesKey("bitrate")
        val rate = intPreferencesKey("rate")
        val stereo = booleanPreferencesKey("stereo")
        val ns = booleanPreferencesKey("ns")
        val nsLevel = stringPreferencesKey("ns_level")
        val agc = booleanPreferencesKey("agc")
        val onboarding = booleanPreferencesKey("onboarding_done")
        val tree = stringPreferencesKey("save_tree")
        val askName = booleanPreferencesKey("ask_name")
        val accent = stringPreferencesKey("accent")
        val appIcon = stringPreferencesKey("app_icon")
        val namingStyle = stringPreferencesKey("naming_style")
        val nameCounter = intPreferencesKey("name_counter")
    }

    val settings: Flow<AppSettings> = context.store.data.map { p ->
        val d = AppSettings()
        AppSettings(
            theme = p[K.theme]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: d.theme,
            format = p[K.format]?.let { runCatching { AudioFormat.valueOf(it) }.getOrNull() } ?: d.format,
            bitrateKbps = p[K.bitrate] ?: d.bitrateKbps,
            sampleRate = p[K.rate] ?: d.sampleRate,
            stereo = p[K.stereo] ?: d.stereo,
            noiseSuppression = run {
                val storedNs = p[K.ns]
                val storedLevel = p[K.nsLevel]?.let { runCatching { NoiseLevel.valueOf(it) }.getOrNull() }
                val level = when {
                    storedLevel != null -> storedLevel
                    storedNs == false -> NoiseLevel.OFF
                    else -> d.noiseLevel
                }
                level != NoiseLevel.OFF
            },
            noiseLevel = run {
                val storedNs = p[K.ns]
                val storedLevel = p[K.nsLevel]?.let { runCatching { NoiseLevel.valueOf(it) }.getOrNull() }
                when {
                    storedLevel != null -> storedLevel
                    storedNs == false -> NoiseLevel.OFF
                    else -> d.noiseLevel
                }
            },
            autoGain = p[K.agc] ?: d.autoGain,
            onboardingDone = p[K.onboarding] ?: d.onboardingDone,
            saveTreeUri = p[K.tree] ?: d.saveTreeUri,
            askName = p[K.askName] ?: d.askName,
            // values removed in later versions fall back to the red default
            accent = (p[K.accent] ?: d.accent).let { if (it in app.recorder.ui.theme.Accent.ALL) it else d.accent },
            appIcon = app.recorder.IconSwitch.valid(p[K.appIcon] ?: d.appIcon),
            namingStyle = p[K.namingStyle]?.let { runCatching { NamingStyle.valueOf(it) }.getOrNull() } ?: d.namingStyle,
        )
    }

    suspend fun current(): AppSettings = settings.first()

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        val next = transform(current())
        context.store.edit { p ->
            p[K.theme] = next.theme.name
            p[K.format] = next.format.name
            p[K.bitrate] = next.bitrateKbps
            p[K.rate] = next.sampleRate
            p[K.stereo] = next.stereo
            val level = next.noiseLevel
            p[K.ns] = level != NoiseLevel.OFF
            p[K.nsLevel] = level.name
            p[K.agc] = next.autoGain
            p[K.onboarding] = next.onboardingDone
            p[K.tree] = next.saveTreeUri
            p[K.askName] = next.askName
            p[K.accent] = next.accent
            p[K.appIcon] = next.appIcon
            p[K.namingStyle] = next.namingStyle.name
        }
    }

    /** Next value of the sequential-name counter (used by the COUNTER naming style). */
    suspend fun nextNameCounter(): Int {
        var n = 0
        context.store.edit { p ->
            n = (p[K.nameCounter] ?: 0) + 1
            p[K.nameCounter] = n
        }
        return n
    }
}
