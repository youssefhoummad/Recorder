package app.recorder.ui.settings

import android.app.LocaleManager
import android.content.Context
import android.os.Build
import android.os.LocaleList
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.recorder.IconSwitch
import app.recorder.R
import app.recorder.data.SettingsRepository
import app.recorder.domain.*
import app.recorder.ui.theme.Accent
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val repo: SettingsRepository,
    @ApplicationContext private val app: Context,
) : ViewModel() {
    val settings: StateFlow<AppSettings> = repo.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())
    fun update(f: (AppSettings) -> AppSettings) { viewModelScope.launch { repo.update(f) } }

    /** Flips the launcher alias right away (enable new first, then the rest), then records the choice. */
    fun pickIcon(name: String) {
        IconSwitch.apply(app, name)
        update { it.copy(appIcon = name) }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(onOpenTrash: () -> Unit, onBack: () -> Unit, vm: SettingsViewModel = hiltViewModel()) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.nav_settings)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                    }
                },
            )
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).widthIn(max = if (androidx.compose.ui.platform.LocalConfiguration.current.smallestScreenWidthDp >= 600) 920.dp else 720.dp),
        ) {
            SectionCard(R.string.settings_appearance) {
                Choice(R.string.theme, listOf(
                    ThemeMode.SYSTEM to R.string.theme_system, ThemeMode.LIGHT to R.string.theme_light, ThemeMode.DARK to R.string.theme_dark,
                ), s.theme) { v -> vm.update { it.copy(theme = v) } }
                if (Build.VERSION.SDK_INT >= 33) {
                    Choice(R.string.language, listOf("" to R.string.lang_system, "en" to R.string.lang_en, "ar" to R.string.lang_ar),
                        currentLanguage(ctx)) { tag ->
                        val lm = ctx.getSystemService(LocaleManager::class.java)
                        lm.applicationLocales = if (tag.isEmpty()) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(tag)
                    }
                }
                SubHead(R.string.accent_name)
                AccentSwatches(s.accent) { v -> vm.update { it.copy(accent = v) } }
                SubHead(R.string.app_icon)
                IconSwatches(s.appIcon) { v -> vm.pickIcon(v) }
                Hint(R.string.app_icon_note)
            }

            SectionCard(R.string.settings_audio) {
                Choice(R.string.quality, listOf(64 to R.string.q_voice, 128 to R.string.q_standard, 256 to R.string.q_high), s.bitrateKbps) { v ->
                    vm.update { it.copy(bitrateKbps = v) }
                }
                Choice(R.string.format, listOf(AudioFormat.M4A to R.string.fmt_m4a, AudioFormat.OPUS to R.string.fmt_opus, AudioFormat.WAV to R.string.fmt_wav), s.format) { v ->
                    vm.update { it.copy(format = v) }
                }
                if (s.format == AudioFormat.WAV) Hint(R.string.wav_note)
                if (s.format == AudioFormat.OPUS) Hint(R.string.opus_note)
                Choice(R.string.sample_rate, listOf(16000 to R.string.sr_16, 44100 to R.string.sr_44, 48000 to R.string.sr_48), s.sampleRate) { v ->
                    vm.update { it.copy(sampleRate = v) }
                }
                Choice(R.string.channels, listOf(false to R.string.mono, true to R.string.stereo), s.stereo) { v -> vm.update { it.copy(stereo = v) } }
            }

            SectionCard(R.string.settings_noise) {
                SwitchRow(R.string.auto_gain, s.autoGain) { v -> vm.update { it.copy(autoGain = v) } }
                val levelLabel = when (s.noiseLevel) {
                    NoiseLevel.OFF -> R.string.level_off
                    NoiseLevel.LOW -> R.string.level_low
                    NoiseLevel.MEDIUM -> R.string.level_medium
                    NoiseLevel.HIGH -> R.string.level_high
                }
                Choice(R.string.ns_level, listOf(NoiseLevel.OFF to R.string.level_off, NoiseLevel.LOW to R.string.level_low, NoiseLevel.MEDIUM to R.string.level_medium, NoiseLevel.HIGH to R.string.level_high), s.noiseLevel) { v ->
                    vm.update { it.copy(noiseSuppression = v != NoiseLevel.OFF, noiseLevel = v) }
                }
            }

            SectionCard(R.string.storage_location) {
                Text(stringResource(R.string.storage_location_value), color = MaterialTheme.colorScheme.onSurface)
                val picker = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()) { uri ->
                    if (uri != null) {
                        runCatching { ctx.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
                        vm.update { it.copy(saveTreeUri = uri.toString()) }
                    }
                }
                Text(
                    if (s.saveTreeUri.isEmpty()) stringResource(R.string.copy_folder_none)
                    else stringResource(R.string.copy_folder_value, app.recorder.audio.FolderExport.displayName(android.net.Uri.parse(s.saveTreeUri))),
                    style = MaterialTheme.typography.bodyMedium,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton({ picker.launch(null) }) { Text(stringResource(R.string.choose_folder)) }
                    if (s.saveTreeUri.isNotEmpty()) OutlinedButton({ vm.update { it.copy(saveTreeUri = "") } }) { Text(stringResource(R.string.clear_folder)) }
                }
                Hint(R.string.copy_folder_note)
            }

            SectionCard(R.string.naming) {
                SwitchRow(R.string.ask_name, s.askName) { v -> vm.update { it.copy(askName = v) } }
                Choice(R.string.naming_style, listOf(
                    NamingStyle.DATE_TIME to R.string.naming_datetime,
                    NamingStyle.WEEKDAY_TIME to R.string.naming_weekday,
                    NamingStyle.COUNTER to R.string.naming_counter,
                ), s.namingStyle) { v -> vm.update { it.copy(namingStyle = v) } }
            }

            SectionCard(R.string.trash) {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onOpenTrash), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.open_trash), style = MaterialTheme.typography.titleMedium)
                }
            }

            SectionCard(R.string.about) {
                Text(stringResource(R.string.about_body), color = MaterialTheme.colorScheme.onSurface)
            }
            Spacer(Modifier.height(96.dp))
        }
    }
}

private fun currentLanguage(ctx: Context): String =
    if (Build.VERSION.SDK_INT >= 33) {
        val l = ctx.getSystemService(LocaleManager::class.java).applicationLocales
        if (l.isEmpty) "" else l[0].language
    } else ""

/** Gray section heading over a rounded card, like his Notes3 settings page. */
@Composable
private fun SectionCard(title: Int, content: @Composable ColumnScope.() -> Unit) {
    Spacer(Modifier.height(20.dp))
    Text(
        stringResource(title),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(start = 8.dp, bottom = 6.dp),
    )
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

@Composable
private fun SubHead(text: Int) {
    Spacer(Modifier.height(4.dp))
    Text(stringResource(text), style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun Hint(text: Int) = Text(stringResource(text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)

private val accentLabels = listOf(
    Accent.RED to R.string.accent_red,
    Accent.NAVY to R.string.accent_navy,
    Accent.BLACK to R.string.accent_black,
)

/** Filled circles, 44dp touch targets; the chosen one gets a visible ring in
 *  both light and dark mode, like the Notes3 swatch rows. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AccentSwatches(current: String, onPick: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        accentLabels.forEach { (name, label) ->
            Swatch(
                color = Color(Accent.color(name)),
                label = stringResource(label),
                selected = name == current,
                alwaysBorder = name == Accent.BLACK,
            ) { onPick(name) }
        }
    }
}

private val iconChoices = listOf(
    IconSwitch.RED to (0xFFE53935.toInt() to R.string.accent_red),
    IconSwitch.NAVY to (0xFF1E3A5F.toInt() to R.string.accent_navy),
    IconSwitch.BLACK to (0xFF212121.toInt() to R.string.accent_black),
    IconSwitch.WHITE to (0xFFFFFFFF.toInt() to R.string.accent_white),
)

/** The four launcher icons; white gets a visible edge on the paper background. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IconSwatches(current: String, onPick: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        iconChoices.forEach { (name, pair) ->
            val (color, label) = pair
            Swatch(
                color = Color(color),
                label = stringResource(label),
                selected = name == current,
                alwaysBorder = name == IconSwitch.WHITE || name == IconSwitch.BLACK,
            ) { onPick(name) }
        }
    }
}

@Composable
private fun Swatch(color: Color, label: String, selected: Boolean, alwaysBorder: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(44.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(34.dp)
                .then(
                    when {
                        selected -> Modifier.border(2.5.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                        alwaysBorder -> Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                        else -> Modifier
                    }
                )
                .padding(4.dp)
                .clip(CircleShape)
                .background(color)
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Choice(title: Int, options: List<Pair<T, Int>>, selected: T, onSelect: (T) -> Unit) {
    Column {
        Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (v, label) ->
                FilterChip(selected = v == selected, onClick = { onSelect(v) }, label = { Text(stringResource(label)) })
            }
        }
    }
}

@Composable
private fun SwitchRow(label: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { onChange(!checked) },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(stringResource(label), style = MaterialTheme.typography.titleMedium)
        Switch(checked, null)
    }
}
