package app.recorder.filters

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.recorder.R
import app.recorder.domain.Formatters
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun FiltersScreen(onBack: () -> Unit, onSaved: (Long) -> Unit, vm: FiltersViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    var pickerOpen by remember { mutableStateOf(false) }
    LaunchedEffect(ui.done) { if (ui.done) ui.savedId?.let(onSaved) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.filters_title), maxLines = 1) },
                navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } },
            )
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(24.dp)
                .widthIn(max = if (androidx.compose.ui.platform.LocalConfiguration.current.smallestScreenWidthDp >= 600) 920.dp else 720.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            when {
                ui.loadingList -> LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
                ui.recordings.isEmpty() -> Text(stringResource(R.string.filters_empty), style = MaterialTheme.typography.bodyLarge)
                else -> {
                    val busy = ui.preparing || ui.saving || ui.previewBusy
                    FilterCard(R.string.filters_recording) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(ui.selected?.title ?: "", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    Formatters.duration(ui.selected?.durationMs ?: 0),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                            FilledTonalButton({ pickerOpen = true }, enabled = !busy) { Text(stringResource(R.string.filters_change)) }
                        }
                        if (ui.preparing) LinearWavyProgressIndicator(progress = { ui.progress }, modifier = Modifier.fillMaxWidth())
                    }

                    FilterCard(R.string.filters_title) {
                        SliderRow(
                            label = stringResource(R.string.filters_pitch),
                            valueText = if (ui.semitones > 0) "+${ui.semitones}" else "${ui.semitones}",
                            value = ui.semitones.toFloat(), range = -6f..6f, steps = 11, enabled = !busy,
                        ) { vm.setSemitones(it.roundToInt()) }
                        SliderRow(
                            label = stringResource(R.string.filters_echo),
                            valueText = "${(ui.echo * 100).toInt()}%",
                            value = ui.echo, range = 0f..1f, steps = 0, enabled = !busy,
                        ) { vm.setEcho(it) }
                        SliderRow(
                            label = stringResource(R.string.filters_noise),
                            valueText = "${(ui.noise * 100).toInt()}%",
                            value = ui.noise, range = 0f..1f, steps = 0, enabled = !busy,
                        ) { vm.setNoise(it) }
                    }

                    FilterCard(R.string.filters_preview) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            val neutral = ButtonDefaults.filledTonalButtonColors(containerColor = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.onSurface)
                            val origPlaying = ui.previewPlaying && !ui.previewFiltered
                            val fxPlaying = ui.previewPlaying && ui.previewFiltered
                            FilledTonalButton({ vm.preview(false) }, enabled = !busy, colors = neutral, modifier = Modifier.weight(1f)) {
                                Icon(painterResource(if (origPlaying) R.drawable.ic_pause else R.drawable.ic_play), stringResource(if (origPlaying) R.string.pause else R.string.player_play))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.filters_original))
                            }
                            Button({ vm.preview(true) }, enabled = !busy && !ui.settings.isIdentity, modifier = Modifier.weight(1f)) {
                                Icon(painterResource(if (fxPlaying) R.drawable.ic_pause else R.drawable.ic_play), stringResource(if (fxPlaying) R.string.pause else R.string.player_play))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.filters_filtered))
                            }
                        }
                        if (ui.previewBusy) LinearWavyProgressIndicator(progress = { ui.progress }, modifier = Modifier.fillMaxWidth())
                    }

                    ui.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }

                    Button({ vm.save() }, enabled = ui.canSave, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(if (ui.saving) R.string.saving else R.string.save_as_new))
                    }
                    if (ui.saving) LinearWavyProgressIndicator(progress = { ui.progress }, modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }

    if (pickerOpen) {
        AlertDialog(
            onDismissRequest = { pickerOpen = false },
            title = { Text(stringResource(R.string.filters_pick)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    ui.recordings.sortedByDescending { it.createdAt }.forEach { r ->
                        Row(
                            Modifier.fillMaxWidth().clickable { vm.select(r.id); pickerOpen = false }.padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = r.id == ui.selected?.id, onClick = null)
                            Spacer(Modifier.width(4.dp))
                            Column {
                                Text(r.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    Formatters.duration(r.durationMs),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton({ pickerOpen = false }) { Text(stringResource(R.string.filters_close)) } },
        )
    }
}

@Composable
private fun SliderRow(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    enabled: Boolean,
    onChange: (Float) -> Unit,
) {
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(valueText, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, fontFamily = FontFamily.Monospace)
        }
        Slider(value = value, onValueChange = onChange, valueRange = range, steps = steps, enabled = enabled)
    }
}

@Composable
private fun FilterCard(title: Int, content: @Composable ColumnScope.() -> Unit) {
    Text(
        stringResource(title),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(start = 8.dp),
    )
    Spacer(Modifier.height(6.dp))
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
