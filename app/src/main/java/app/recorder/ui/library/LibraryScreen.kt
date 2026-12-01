package app.recorder.ui.library

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.content.Intent
import androidx.core.content.FileProvider
import app.recorder.R
import app.recorder.domain.Formatters
import app.recorder.domain.Recording
import app.recorder.domain.SortOrder
import java.io.File
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LibraryScreen(
    snackbar: SnackbarHostState,
    onOpen: (Long) -> Unit,
    onBack: () -> Unit,
    vm: LibraryViewModel = hiltViewModel(),
) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val selecting = ui.selected.isNotEmpty()
    // System Back while selecting only exits the selection; it must not leave the page.
    BackHandler(enabled = selecting) { vm.clearSelection() }

    val context = androidx.compose.ui.platform.LocalContext.current
    val undoLabel = stringResource(R.string.undo)

    /** Shares the selected audio files through the system share sheet (on-device, no internet). */
    fun share(ids: List<Long>) {
        val uris = ui.items.filter { it.id in ids }.mapNotNull { r ->
            val f = File(r.path)
            if (f.exists()) FileProvider.getUriForFile(context, context.packageName + ".files", f) else null
        }
        if (uris.isEmpty()) return
        val send = if (uris.size == 1) Intent(Intent.ACTION_SEND) else Intent(Intent.ACTION_SEND_MULTIPLE)
        send.type = "audio/*"
        if (uris.size == 1) send.putExtra(Intent.EXTRA_STREAM, uris[0])
        else send.putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(send, context.getString(R.string.share_via)))
    }

    fun delete(ids: List<Long>) {
        vm.deleteIds(ids)
        scope.launch {
            val r = snackbar.showSnackbar(context.getString(R.string.deleted_count, ids.size), undoLabel, duration = SnackbarDuration.Short)
            if (r == SnackbarResult.ActionPerformed) vm.undoDelete(ids)
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp)) {
            // Fixed-height header slot: the selection bar replaces the search row without
            // moving the list underneath (same height for both).
            Box(Modifier.fillMaxWidth().padding(top = 8.dp).height(64.dp), contentAlignment = Alignment.CenterStart) {
                if (selecting) {
                    SelectionBar(
                        count = ui.selected.size,
                        onClose = vm::clearSelection, onAll = vm::selectAll,
                        onShare = { share(ui.selected.toList()) },
                        onDelete = { delete(ui.selected.toList()) },
                    )
                } else {
                    SearchRow(ui.query, vm::setQuery, ui.order, vm::setOrder, ui.favoritesOnly, vm::toggleFavoritesOnly, onBack)
                }
            }
            if (ui.items.isEmpty()) {
                EmptyState(searching = ui.totalCount > 0)
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 24.dp, top = 8.dp),
                ) {
                    items(ui.items, key = { it.id }) { r ->
                        RecordingRow(
                            r, selected = r.id in ui.selected, selecting = selecting,
                            onClick = { if (selecting) vm.toggleSelect(r.id) else onOpen(r.id) },
                            onLongClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); vm.toggleSelect(r.id) },
                            onFavorite = { vm.toggleFavorite(r) },
                            onDelete = { delete(listOf(r.id)) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchRow(query: String, onQuery: (String) -> Unit, order: SortOrder, onOrder: (SortOrder) -> Unit, favoritesOnly: Boolean, onToggleFavorites: () -> Unit, onBack: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
        OutlinedTextField(
            value = query, onValueChange = onQuery, singleLine = true,
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(28.dp),
            placeholder = { Text(stringResource(R.string.search_recordings)) },
            leadingIcon = { Icon(Icons.Default.Search, null) },
            trailingIcon = { if (query.isNotEmpty()) IconButton({ onQuery("") }) { Icon(Icons.Default.Clear, stringResource(R.string.cancel)) } },
            keyboardOptions = KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
            keyboardActions = KeyboardActions(),
        )
        Box {
            IconButton(onClick = { menu = true }, modifier = Modifier.size(56.dp)) {
                Icon(painterResource(R.drawable.ic_sort), stringResource(R.string.sort))
            }
            DropdownMenu(menu, { menu = false }) {
                listOf(SortOrder.DATE to R.string.sort_date, SortOrder.NAME to R.string.sort_name, SortOrder.DURATION to R.string.sort_duration)
                    .forEach { (o, label) ->
                        DropdownMenuItem(
                            text = { Text(stringResource(label)) },
                            onClick = { onOrder(o); menu = false },
                            trailingIcon = { if (o == order) Icon(Icons.Default.Check, null) },
                        )
                    }
                HorizontalDivider()
                // Filter, not a sort: stays on together with any chosen order.
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.favorites_only)) },
                    onClick = onToggleFavorites,
                    leadingIcon = { Icon(Icons.Default.Favorite, null) },
                    trailingIcon = { if (favoritesOnly) Icon(Icons.Default.Check, null) },
                )
            }
        }
    }
}

@Composable
private fun SelectionBar(count: Int, onClose: () -> Unit, onAll: () -> Unit, onShare: () -> Unit, onDelete: () -> Unit) {
    Surface(
        Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
    ) {
        Row(Modifier.padding(horizontal = 8.dp).height(64.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClose) { Icon(Icons.Default.Close, stringResource(R.string.clear_selection)) }
            Text(Formatters.latinDigits(stringResource(R.string.selected_count, count)), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            IconButton(onAll) { Icon(Icons.Default.Done, stringResource(R.string.select_all)) }
            IconButton(onShare) { Icon(Icons.Default.Share, stringResource(R.string.share)) }
            IconButton(onDelete) { Icon(Icons.Default.Delete, stringResource(R.string.delete)) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun RecordingRow(
    r: Recording, selected: Boolean, selecting: Boolean,
    onClick: () -> Unit, onLongClick: () -> Unit, onFavorite: () -> Unit, onDelete: () -> Unit,
) {
    val dismiss = rememberSwipeToDismissBoxState(confirmValueChange = { v ->
        when (v) {
            SwipeToDismissBoxValue.StartToEnd -> { onFavorite(); false }
            SwipeToDismissBoxValue.EndToStart -> { onDelete(); true }
            else -> false
        }
    })
    SwipeToDismissBox(
        state = dismiss,
        enableDismissFromStartToEnd = !selecting, enableDismissFromEndToStart = !selecting,
        backgroundContent = {
            val toFav = dismiss.dismissDirection == SwipeToDismissBoxValue.StartToEnd
            Surface(
                Modifier.fillMaxSize(), shape = RoundedCornerShape(28.dp),
                color = if (toFav) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.errorContainer,
            ) {
                Box(Modifier.padding(horizontal = 24.dp), contentAlignment = if (toFav) Alignment.CenterStart else Alignment.CenterEnd) {
                    Icon(if (toFav) Icons.Default.Favorite else Icons.Default.Delete, null)
                }
            }
        },
    ) {
        Card(
            shape = RoundedCornerShape(28.dp),
            colors = CardDefaults.cardColors(
                containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
            ),
            modifier = Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onLongClick),
        ) {
            Row(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(r.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(4.dp))
                    Text(Formatters.date(r.createdAt), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        Formatters.duration(r.durationMs) + "  ·  " + sizeText(r.sizeBytes),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (selected) Icon(Icons.Default.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
                else if (r.favorite) Icon(Icons.Default.Favorite, stringResource(R.string.favorite), tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun sizeText(bytes: Long): String =
    Formatters.latinDigits(
        if (bytes >= 1_000_000) stringResource(R.string.size_mb, bytes / 1_000_000f)
        else stringResource(R.string.size_kb, (bytes / 1000).toInt().coerceAtLeast(1))
    )

@Composable
private fun EmptyState(searching: Boolean) {
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        val c1 = MaterialTheme.colorScheme.primary
        val c2 = MaterialTheme.colorScheme.primaryContainer
        val c3 = MaterialTheme.colorScheme.tertiary
        Canvas(Modifier.size(180.dp)) {
            val c = Offset(size.width / 2, size.height / 2)
            drawCircle(c2, radius = size.minDimension / 2)
            drawCircle(c1.copy(alpha = 0.25f), radius = size.minDimension / 2.8f, style = Stroke(6.dp.toPx()))
            drawCircle(c1.copy(alpha = 0.45f), radius = size.minDimension / 3.8f, style = Stroke(6.dp.toPx()))
            drawRoundRect(c1, Offset(c.x - 14.dp.toPx(), c.y - 34.dp.toPx()), androidx.compose.ui.geometry.Size(28.dp.toPx(), 52.dp.toPx()),
                androidx.compose.ui.geometry.CornerRadius(14.dp.toPx()))
            drawLine(c3, Offset(c.x, c.y + 26.dp.toPx()), Offset(c.x, c.y + 44.dp.toPx()), 5.dp.toPx(), StrokeCap.Round)
            drawLine(c3, Offset(c.x - 16.dp.toPx(), c.y + 44.dp.toPx()), Offset(c.x + 16.dp.toPx(), c.y + 44.dp.toPx()), 5.dp.toPx(), StrokeCap.Round)
        }
        Spacer(Modifier.height(24.dp))
        Text(stringResource(if (searching) R.string.empty_search else R.string.empty_title), style = MaterialTheme.typography.headlineSmall)
        if (!searching) {
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.empty_body), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
