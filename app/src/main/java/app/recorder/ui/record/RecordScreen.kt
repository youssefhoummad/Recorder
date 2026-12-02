package app.recorder.ui.record

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.recorder.R
import app.recorder.audio.Phase
import app.recorder.audio.RecorderStateHolder
import app.recorder.domain.Formatters
import app.recorder.ui.components.LiveWaveform
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun RecordScreen(
    snackbar: SnackbarHostState,
    onOpenLibrary: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenFilters: () -> Unit,
    vm: RecordViewModel = hiltViewModel(),
) {
    val st by vm.state.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val denied = stringResource(R.string.mic_permission_needed)

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res[Manifest.permission.RECORD_AUDIO] == true) { vm.start() }
        else scope.launch { snackbar.showSnackbar(denied) }
    }

    fun startWithPermission() {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        val hasMic = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (hasMic) vm.start() else {
            val perms = buildList {
                add(Manifest.permission.RECORD_AUDIO)
                if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            }
            permLauncher.launch(perms.toTypedArray())
        }
    }

    val active = st.phase == Phase.RECORDING || st.phase == Phase.PAUSED
    val label = when (st.phase) {
        Phase.IDLE -> stringResource(R.string.tap_to_record)
        Phase.RECORDING -> stringResource(R.string.recording)
        Phase.PAUSED -> stringResource(R.string.paused)
        Phase.SAVING -> stringResource(R.string.saving)
    }
    val bookmarkMsg = stringResource(R.string.bookmark_added, Formatters.duration(st.elapsedMs))

    Box(Modifier.fillMaxSize()) {
        // Settings and Library live at the physical top-left, even in RTL
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(Modifier.align(AbsoluteAlignment.TopLeft).statusBarsPadding().padding(start = 4.dp, top = 4.dp)) {
                IconButton(onClick = onOpenSettings) {
                    Icon(androidx.compose.ui.graphics.vector.ImageVector.vectorResource(id = R.drawable.ic_settings), stringResource(R.string.nav_settings))
                }
                IconButton(onClick = onOpenLibrary) {
                    Icon(painterResource(R.drawable.ic_library), stringResource(R.string.nav_library))
                }
                IconButton(onClick = onOpenFilters) {
                    Icon(painterResource(R.drawable.ic_filters), stringResource(R.string.filters_title))
                }
            }
        }
        val contentMax = if (androidx.compose.ui.platform.LocalConfiguration.current.smallestScreenWidthDp >= 600) 760.dp else 640.dp
        Column(
            Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 16.dp).widthIn(max = contentMax)
                .wrapContentWidth(Alignment.CenterHorizontally).safeDrawingPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
        // Timer + state
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(top = 56.dp)) {
            Text(
                Formatters.timer(st.elapsedMs),
                style = MaterialTheme.typography.displayLarge,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.semantics { contentDescription = Formatters.duration(st.elapsedMs) },
            )
            Spacer(Modifier.height(4.dp))
            Text(label, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        // Waveform + level
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            LiveWaveform(st.history, RecorderStateHolder.HISTORY, MaterialTheme.colorScheme.primary)
        }

        // Big button + controls
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(24.dp)) {
            if (st.phase == Phase.SAVING) {
                LoadingIndicator(Modifier.size(96.dp))
                LinearWavyProgressIndicator(progress = { st.saveProgress }, modifier = Modifier.fillMaxWidth())
            } else {
                RecordButton(recording = active, onClick = {
                    if (active) { haptic.performHapticFeedback(HapticFeedbackType.LongPress); vm.stop() } else startWithPermission()
                })
            }
            if (active) {
                ButtonGroup(overflowIndicator = {}) {
                    customItem(buttonGroupContent = {
                        val src = remember { MutableInteractionSource() }
                        FilledTonalButton(
                            onClick = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); vm.bookmark()
                                scope.launch { snackbar.showSnackbar(bookmarkMsg) } },
                            modifier = Modifier.heightIn(min = 56.dp).animateWidth(src), interactionSource = src,
                        ) {
                            Icon(painterResource(R.drawable.ic_bookmark), null)
                            Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.add_bookmark))
                        }
                    }, menuContent = {})
                    customItem(buttonGroupContent = {
                        val src = remember { MutableInteractionSource() }
                        val paused = st.phase == Phase.PAUSED
                        Button(
                            onClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); if (paused) vm.resume() else vm.pause() },
                            modifier = Modifier.heightIn(min = 56.dp).animateWidth(src), interactionSource = src,
                        ) {
                            if (paused) Icon(painterResource(R.drawable.ic_mic), null) else Icon(painterResource(R.drawable.ic_pause), null)
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(if (paused) R.string.resume else R.string.pause))
                        }
                    }, menuContent = {})
                }
            }
            Spacer(Modifier.height(48.dp))
        }
    }
    }
}

/** Circle while idle, rounded square while recording. The corner radius and colour animate with expressive springs. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun RecordButton(recording: Boolean, onClick: () -> Unit) {
    val spatial = MaterialTheme.motionScheme.defaultSpatialSpec<androidx.compose.ui.unit.Dp>()
    val corner by animateDpAsState(if (recording) 44.dp else 100.dp, spatial, label = "corner")
    val size by animateDpAsState(if (recording) 168.dp else 200.dp, spatial, label = "size")
    val container by animateColorAsState(
        if (recording) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        MaterialTheme.motionScheme.defaultEffectsSpec(), label = "color",
    )
    val desc = stringResource(if (recording) R.string.stop_recording else R.string.start_recording)
    Box(Modifier.size(200.dp), contentAlignment = Alignment.Center) {
        Surface(
            onClick = onClick,
            shape = RoundedCornerShape(corner),
            color = container,
            contentColor = if (recording) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onPrimary,
            shadowElevation = 6.dp,
            modifier = Modifier.size(size).semantics { contentDescription = desc },
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    painterResource(if (recording) R.drawable.ic_stop else R.drawable.ic_mic), null,
                    Modifier.size(if (recording) 64.dp else 88.dp),
                )
            }
        }
    }
}
