package app.recorder.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.recorder.R
import app.recorder.domain.Formatters
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)
@Composable
fun EditorScreen(onBack: () -> Unit, onSaved: (Long) -> Unit, vm: EditorViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val title by vm.title.collectAsStateWithLifecycle()
    var overwriteOpen by remember { mutableStateOf(false) }
    LaunchedEffect(ui.done) { if (ui.done) ui.savedId?.let(onSaved) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1) },
                navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } },
            )
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(24.dp).widthIn(max = if (androidx.compose.ui.platform.LocalConfiguration.current.smallestScreenWidthDp >= 600) 920.dp else 720.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            when {
                ui.loading -> {
                    Text(stringResource(R.string.analyzing))
                    LinearWavyProgressIndicator(progress = { ui.progress }, modifier = Modifier.fillMaxWidth())
                }
                ui.info == null -> Text(ui.error ?: "", color = MaterialTheme.colorScheme.error)
                else -> {
                    val info = ui.info!!
                    val total = info.frames * 1000 / info.sampleRate
                    EditWave(ui, vm)
                    // Forced LTR: he wants back-1s on the left and forward-1s on
                    // the right even in the Arabic UI (v13 request).
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        val skipColors = ButtonDefaults.filledTonalButtonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurface)
                        FilledTonalButton({ vm.skip(-1000) }, enabled = !ui.saving, colors = skipColors) {
                            Icon(painterResource(R.drawable.ic_rewind), stringResource(R.string.skip_back_1s)); Spacer(Modifier.width(4.dp)); Text("1")
                        }
                        Spacer(Modifier.width(12.dp))
                        Button({ vm.togglePlay() }, enabled = !ui.saving, modifier = Modifier.heightIn(min = 56.dp).widthIn(min = 88.dp)) {
                            Icon(painterResource(if (ui.playing) R.drawable.ic_pause else R.drawable.ic_play), stringResource(if (ui.playing) R.string.pause else R.string.player_play), Modifier.size(28.dp))
                        }
                        Spacer(Modifier.width(12.dp))
                        FilledTonalButton({ vm.skip(1000) }, enabled = !ui.saving, colors = skipColors) {
                            Text("1"); Spacer(Modifier.width(4.dp)); Icon(painterResource(R.drawable.ic_forward), stringResource(R.string.skip_fwd_1s))
                        }
                    }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(Formatters.duration((total * ui.startFrac).toLong()))
                        Text(stringResource(R.string.cursor_at, Formatters.duration((total * ui.cursorFrac).toLong())))
                        Text(Formatters.duration((total * ui.endFrac).toLong()))
                    }
                    Text(stringResource(R.string.result_length, Formatters.duration(vm.keptMs())), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.editor_help), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val neutral = ButtonDefaults.filledTonalButtonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurface)
                        FilledTonalButton({ vm.trimToSelection() }, enabled = !ui.saving, colors = neutral) { Text(stringResource(R.string.trim)) }
                        FilledTonalButton({ vm.splitAtCursor() }, enabled = !ui.saving, colors = neutral) { Text(stringResource(R.string.split)) }
                        FilledTonalButton({ vm.toggleAtCursor() }, enabled = !ui.saving, colors = neutral) { Text(stringResource(R.string.remove_restore)) }
                        OutlinedButton({ vm.undo() }, enabled = ui.canUndo && !ui.saving, colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface)) { Text(stringResource(R.string.undo)) }
                    }
                    if (ui.saving) {
                        LoadingIndicator(Modifier.size(64.dp).align(Alignment.CenterHorizontally))
                        LinearWavyProgressIndicator(progress = { ui.progress }, modifier = Modifier.fillMaxWidth())
                    } else {
                        Button({ vm.save(false) }, Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.save_as_new)) }
                        OutlinedButton({ overwriteOpen = true }, Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.overwrite)) }
                    }
                    ui.error?.let { Text(stringResource(R.string.error_generic, it), color = MaterialTheme.colorScheme.error) }
                }
            }
        }
    }
    if (overwriteOpen) AlertDialog(
        onDismissRequest = { overwriteOpen = false },
        title = { Text(stringResource(R.string.overwrite)) },
        text = { Text(stringResource(R.string.overwrite_body)) },
        confirmButton = { TextButton({ overwriteOpen = false; vm.save(true) }) { Text(stringResource(R.string.overwrite)) } },
        dismissButton = { TextButton({ overwriteOpen = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun EditWave(ui: EditorUi, vm: EditorViewModel) {
    val kept = MaterialTheme.colorScheme.primary
    val removed = MaterialTheme.colorScheme.outlineVariant
    // Handles: a fixed orange, distinct from every accent (red/navy/black), readable in both themes.
    val handle = if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) Color(0xFFFFB74D) else Color(0xFFEF6C00)
    val cursor = MaterialTheme.colorScheme.onSurface
    val shade = MaterialTheme.colorScheme.surface.copy(alpha = 0.6f)
    val info = ui.info!!
    val startState by rememberUpdatedState(ui.startFrac)
    val endState by rememberUpdatedState(ui.endFrac)
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Canvas(
            Modifier.fillMaxWidth().height(180.dp)
                .pointerInput(Unit) { detectTapGestures { vm.setCursor(it.x / size.width) } }
                // Stable keys: keying on the fractions restarted the detector on every
                // move and killed the drag after one step. The handle follows the finger
                // by accumulated delta so it never jumps to the touch point.
                .pointerInput(Unit) {
                    var which = 0
                    var base = 0f
                    var acc = 0f
                    detectDragGestures(
                        onDragStart = { o ->
                            val f = o.x / size.width
                            which = if (abs(f - startState) <= abs(f - endState)) 1 else 2
                            base = if (which == 1) startState else endState
                            acc = 0f
                        },
                        onDrag = { c, drag ->
                            c.consume()
                            acc += drag.x / size.width
                            if (which == 1) vm.setStart(base + acc) else vm.setEnd(base + acc)
                        },
                    )
                },
        ) {
            val n = ui.peaks.size.coerceAtLeast(1)
            val slot = size.width / n
            val barW = slot * 0.62f
            val mid = size.height / 2
            for (i in 0 until n) {
                val frame = ((i + 0.5f) / n * info.frames).toLong()
                val keep = ui.segments.firstOrNull { frame >= it.start && frame < it.end }?.keep ?: true
                val h = ((if (ui.peaks.isEmpty()) 0f else ui.peaks[i]) * size.height * 0.9f).coerceAtLeast(4.dp.toPx())
                drawRoundRect(if (keep) kept else removed, Offset(i * slot + (slot - barW) / 2, mid - h / 2), Size(barW, h), CornerRadius(barW / 2))
            }
            // Split boundaries: thin full-height lines so a split is visible the moment it happens.
            for (s in ui.segments.drop(1)) {
                val bx = s.start.toFloat() / info.frames * size.width
                drawLine(cursor, Offset(bx, 0f), Offset(bx, size.height), 1.5.dp.toPx())
            }
            val sx = ui.startFrac * size.width; val ex = ui.endFrac * size.width
            drawRect(shade, Offset(0f, 0f), Size(sx, size.height))
            drawRect(shade, Offset(ex, 0f), Size(size.width - ex, size.height))
            drawLine(handle, Offset(sx, 0f), Offset(sx, size.height), 6.dp.toPx(), StrokeCap.Round)
            drawLine(handle, Offset(ex, 0f), Offset(ex, size.height), 6.dp.toPx(), StrokeCap.Round)
            val cx = ui.cursorFrac * size.width
            drawLine(cursor, Offset(cx, 0f), Offset(cx, size.height), 2.dp.toPx())
        }
    }
}
