package app.recorder.ui.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.recorder.domain.*
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

data class LibraryUi(
    val items: List<Recording> = emptyList(),
    val totalCount: Int = 0,
    val query: String = "",
    val order: SortOrder = SortOrder.DATE,
    val favoritesOnly: Boolean = false,
    val selected: Set<Long> = emptySet(),
)

@HiltViewModel
class LibraryViewModel @Inject constructor(
    private val repo: RecordingRepository,
    private val filterSort: FilterSortRecordingsUseCase,
    private val softDelete: SoftDeleteRecordingsUseCase,
    private val restore: RestoreRecordingsUseCase,
) : ViewModel() {
    private val query = MutableStateFlow("")
    private val order = MutableStateFlow(SortOrder.DATE)
    private val favOnly = MutableStateFlow(false)
    private val selected = MutableStateFlow<Set<Long>>(emptySet())

    val ui: StateFlow<LibraryUi> = combine(repo.observeActive(), query, order, favOnly, selected) { all, q, o, f, sel ->
        val items = filterSort(all, q, f, o)
        LibraryUi(items, all.size, q, o, f, sel.intersect(items.map { it.id }.toSet()))
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), LibraryUi())

    fun setQuery(q: String) { query.value = q }
    fun setOrder(o: SortOrder) { order.value = o }
    fun toggleFavoritesOnly() { favOnly.value = !favOnly.value }

    fun toggleSelect(id: Long) { selected.value = selected.value.let { if (id in it) it - id else it + id } }
    fun selectAll() { selected.value = ui.value.items.map { it.id }.toSet() }
    fun clearSelection() { selected.value = emptySet() }

    fun toggleFavorite(r: Recording) { viewModelScope.launch { repo.setFavorite(r.id, !r.favorite) } }

    /** Soft delete; returns the ids so the UI can offer Undo. */
    fun deleteIds(ids: List<Long>) { viewModelScope.launch { softDelete(ids) }; selected.value = emptySet() }
    fun undoDelete(ids: List<Long>) { viewModelScope.launch { restore(ids) } }
}
