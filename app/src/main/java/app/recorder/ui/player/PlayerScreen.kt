package app.recorder.ui.player

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.recorder.R
import app.recorder.domain.Formatters
import app.recorder.ui.components.ScrubWaveform
import java.io.File

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PlayerScreen(onBack: () -> Unit, onEdit: (Long) -> Unit = {}, onFilters: (Long) -> Unit = {}, vm: PlayerViewModel = hiltViewModel()) {
    val rec by vm.recording.collectAsStateWithLifecycle()
    val ui by vm.ui.collectAsStateWithLifecycle()
    val marks by vm.bookmarks.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val haptic = LocalHapticFeedback.current
    var renameOpen by remember { mutableStateOf(false) }
    var deleteOpen by remember { mutableStateOf(false) }
    val r = rec

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                title = { Text(r?.title ?: "", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } },
                actions = {
                    IconButton({ r?.let { onEdit(it.id) } }) { Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_cut), stringResource(R.string.edit)) }
                    IconButton({ r?.let { onFilters(it.id) } }) { Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_filters), stringResource(R.string.filters_title)) }
                    IconButton({ renameOpen = true }) { Icon(Icons.Default.Edit, stringResource(R.string.rename)) }
                    var moreOpen by remember { mutableStateOf(false) }
                    Box {
                        IconButton({ moreOpen = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.more)) }
                        DropdownMenu(expanded = moreOpen, onDismissRequest = { moreOpen = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.favorite)) },
                                leadingIcon = { Icon(if (r?.favorite == true) Icons.Default.Favorite else Icons.Default.FavoriteBorder, null) },
                                onClick = { moreOpen = false; vm.toggleFavorite() },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.share)) },
                                leadingIcon = { Icon(Icons.Default.Share, null) },
                                onClick = {
                                    moreOpen = false
                                    r?.let {
                                    val f = File(it.path)
                                    if (f.exists()) {
                                        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
                                        val send = Intent(Intent.ACTION_SEND).setType(when (it.format) { "WAV" -> "audio/wav"; "OPUS" -> "audio/ogg"; else -> "audio/mp4" })
                                            .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        ctx.startActivity(Intent.createChooser(send, ctx.getString(R.string.share_via)))
                                    }
                                }
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.delete)) },
                                leadingIcon = { Icon(Icons.Default.Delete, null) },
                                onClick = { moreOpen = false; deleteOpen = true },
                            )
                        }
                    }
                },
            )
        },
    ) { pad ->
        LazyColumn(
            Modifier.fillMaxSize().padding(pad).widthIn(max = if (androidx.compose.ui.platform.LocalConfiguration.current.smallestScreenWidthDp >= 600) 920.dp else 720.dp).wrapContentWidth(Alignment.CenterHorizontally),
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            if (ui.fileMissing) item { Text(stringResource(R.string.file_missing), color = MaterialTheme.colorScheme.error) }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (ui.loadingWaveform) {
                        Text(stringResource(R.string.analyzing), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        LinearWavyProgressIndicator(Modifier.fillMaxWidth())
                        Spacer(Modifier.height(100.dp))
                    } else {
                        val frac = if (ui.durationMs > 0) ui.positionMs.toFloat() / ui.durationMs else 0f
                        ScrubWaveform(
                            peaks = ui.peaks, fraction = frac,
                            bookmarkFractions = marks.map { if (ui.durationMs > 0) it.positionMs.toFloat() / ui.durationMs else 0f },
                            played = MaterialTheme.colorScheme.primary,
                            remaining = MaterialTheme.colorScheme.outlineVariant,
                            tick = MaterialTheme.colorScheme.tertiary,
                            description = stringResource(R.string.waveform),
                            onSeek = vm::seekToFraction,
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(Formatters.duration(ui.positionMs), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.titleMedium)
                        Text(Formatters.duration(ui.durationMs), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.titleMedium)
                    }
                    if (ui.isPlaying) {
                        LinearWavyProgressIndicator(
                            progress = { if (ui.durationMs > 0) ui.positionMs.toFloat() / ui.durationMs else 0f },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
            item {
                // 1s steps for short clips (< 30s), 10s otherwise. LTR row so rewind is
                // always on the left and forward on the right, matching the editor.
                val stepMs = if (ui.durationMs in 1..29_999) 1_000L else 10_000L
                val stepSec = (stepMs / 1000).toInt()
                val skipColors = ButtonDefaults.filledTonalButtonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurface)
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        FilledTonalButton(
                            onClick = { vm.skip(-stepMs) },
                            modifier = Modifier.heightIn(min = 48.dp), colors = skipColors,
                        ) { Icon(painterResource(R.drawable.ic_rewind), stringResource(if (stepSec == 1) R.string.skip_back_1s else R.string.skip_back_10), Modifier.size(20.dp)); Spacer(Modifier.width(4.dp)); Text(stepSec.toString()) }
                        Spacer(Modifier.width(12.dp))
                        Button(
                            onClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); vm.togglePlay() },
                            modifier = Modifier.heightIn(min = 56.dp).widthIn(min = 88.dp),
                            shape = if (ui.isPlaying) RoundedCornerShape(24.dp) else RoundedCornerShape(50),
                        ) {
                            Icon(
                                if (ui.isPlaying) painterResource(R.drawable.ic_pause) else painterResource(R.drawable.ic_play),
                                stringResource(if (ui.isPlaying) R.string.pause else R.string.player_play), Modifier.size(28.dp),
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        FilledTonalButton(
                            onClick = { vm.skip(stepMs) },
                            modifier = Modifier.heightIn(min = 48.dp), colors = skipColors,
                        ) { Text(stepSec.toString()); Spacer(Modifier.width(4.dp)); Icon(painterResource(R.drawable.ic_forward), stringResource(if (stepSec == 1) R.string.skip_fwd_1s else R.string.skip_fwd_10), Modifier.size(20.dp)) }
                    }
                }
            }
            item {
                Column {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(stringResource(R.string.speed), style = MaterialTheme.typography.titleMedium)
                        Text(String.format(java.util.Locale.US, "%.2fx", ui.speed), style = MaterialTheme.typography.titleMedium)
                    }
                    Slider(
                        value = ui.speed, onValueChange = { vm.setSpeed(Math.round(it * 4) / 4f) },
                        valueRange = 0.5f..2f, steps = 5,
                    )
                }
            }
            item {
                Column {
                    ToggleRow(stringResource(R.string.loop), ui.loop) { vm.setLoop(it) }
                    ToggleRow(stringResource(R.string.skip_silence), ui.skipSilence) { vm.setSkipSilence(it) }
                }
            }
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.bookmarks), style = MaterialTheme.typography.titleLarge)
                    FilledTonalButton({ vm.addBookmarkHere() }) {
                        Icon(painterResource(R.drawable.ic_bookmark), null); Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.add_bookmark))
                    }
                }
            }
            if (marks.isEmpty()) item { Text(stringResource(R.string.no_bookmarks), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(marks, key = { it.id }) { b ->
                Card(
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                    modifier = Modifier.fillMaxWidth().clickable { vm.seekToMs(b.positionMs) },
                ) {
                    Row(Modifier.padding(start = 20.dp, end = 8.dp).heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(painterResource(R.drawable.ic_bookmark), null, tint = MaterialTheme.colorScheme.tertiary)
                        Spacer(Modifier.width(12.dp))
                        Text(b.label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        Text(Formatters.duration(b.positionMs), fontFamily = FontFamily.Monospace)
                        IconButton({ vm.deleteBookmark(b) }) { Icon(Icons.Default.Close, stringResource(R.string.delete)) }
                    }
                }
            }
        }
    }

    if (renameOpen && r != null) {
        var text by remember { mutableStateOf(r.title) }
        AlertDialog(
            onDismissRequest = { renameOpen = false },
            title = { Text(stringResource(R.string.rename_title)) },
            text = { OutlinedTextField(text, { text = it }, singleLine = true) },
            confirmButton = { TextButton({ vm.rename(text); renameOpen = false }) { Text(stringResource(R.string.save)) } },
            dismissButton = { TextButton({ renameOpen = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (deleteOpen) {
        AlertDialog(
            onDismissRequest = { deleteOpen = false },
            title = { Text(stringResource(R.string.delete_title)) },
            text = { Text(stringResource(R.string.delete_body)) },
            confirmButton = { TextButton({ vm.pause(); vm.delete(); deleteOpen = false; onBack() }) { Text(stringResource(R.string.delete)) } },
            dismissButton = { TextButton({ deleteOpen = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Switch) { onChange(!checked) },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.titleMedium)
        Switch(checked, null)
    }
}
