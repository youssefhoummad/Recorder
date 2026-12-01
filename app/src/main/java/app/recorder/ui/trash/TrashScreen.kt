package app.recorder.ui.trash

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.recorder.R
import app.recorder.domain.Formatters
import app.recorder.domain.Recording
import app.recorder.domain.RecordingRepository
import app.recorder.domain.RestoreRecordingsUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class TrashViewModel @Inject constructor(
    private val repo: RecordingRepository,
    private val restore: RestoreRecordingsUseCase,
) : ViewModel() {
    val items: StateFlow<List<Recording>> =
        repo.observeTrashed().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    fun restore(ids: List<Long>) { viewModelScope.launch { restore.invoke(ids) } }
    fun deleteForever(ids: List<Long>) { viewModelScope.launch { repo.deleteForever(ids) } }
}

/** Days left before auto purge. Pure, unit tested. */
fun daysLeft(deletedAt: Long, now: Long): Int =
    (30 - (now - deletedAt) / (24L * 3600 * 1000)).toInt().coerceIn(0, 30)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrashScreen(onBack: () -> Unit, vm: TrashViewModel = hiltViewModel()) {
    val items by vm.items.collectAsStateWithLifecycle()
    var confirmAll by remember { mutableStateOf(false) }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.trash)) },
                navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } },
                actions = { if (items.isNotEmpty()) TextButton({ confirmAll = true }) { Text(stringResource(R.string.empty_trash)) } },
            )
        },
    ) { pad ->
        if (items.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.trash_empty), style = MaterialTheme.typography.titleLarge)
            }
        } else LazyColumn(
            Modifier.padding(pad), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(items, key = { it.id }) { r ->
                Card(shape = RoundedCornerShape(28.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                    Row(Modifier.padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(r.title, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                            Text(
                                Formatters.duration(r.durationMs) + "  ·  " +
                                    app.recorder.domain.Formatters.latinDigits(stringResource(R.string.days_left, daysLeft(r.deletedAt ?: 0, System.currentTimeMillis()))),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton({ vm.restore(listOf(r.id)) }) { Icon(Icons.Default.Refresh, stringResource(R.string.restore)) }
                        IconButton({ vm.deleteForever(listOf(r.id)) }) { Icon(Icons.Default.Delete, stringResource(R.string.delete_forever)) }
                    }
                }
            }
        }
    }
    if (confirmAll) AlertDialog(
        onDismissRequest = { confirmAll = false },
        title = { Text(stringResource(R.string.empty_trash)) },
        text = { Text(stringResource(R.string.empty_trash_body)) },
        confirmButton = { TextButton({ vm.deleteForever(items.map { it.id }); confirmAll = false }) { Text(stringResource(R.string.delete_forever)) } },
        dismissButton = { TextButton({ confirmAll = false }) { Text(stringResource(R.string.cancel)) } },
    )
}
