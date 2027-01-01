package io.github.haige120.cloudreader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.haige120.cloudreader.domain.BookRecord
import io.github.haige120.cloudreader.sync.SyncOutcome
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn

data class LibraryScreenState(
    val books: List<BookRecord> = emptyList(),
    val searchQuery: String = "",
    val favoritesOnly: Boolean = false,
    val syncOutcome: SyncOutcome? = null,
) {
    private val presentation = io.github.haige120.cloudreader.core.application.LibraryPresentation(books, searchQuery, favoritesOnly)
    val orderedBooks get() = presentation.ordered
    val latestBook get() = presentation.continuing
    val visibleBooks get() = presentation.visible

}

data class LibraryScreenActions(
    val onSync: () -> Unit,
    val onImport: () -> Unit,
    val onOpen: (BookRecord) -> Unit,
    val onAsk: (BookRecord, String?) -> Unit,
    val onRename: (BookRecord, String) -> Unit,
    val onRemove: (BookRecord) -> Unit,
    val onToggleFavorite: (BookRecord) -> Unit,
    val onFinish: (BookRecord) -> Unit = {},
)

class LibraryViewModel(
    private val savedState: SavedStateHandle,
    books: kotlinx.coroutines.flow.Flow<List<BookRecord>>,
    syncOutcomes: kotlinx.coroutines.flow.Flow<SyncOutcome?>,
    stateScope: CoroutineScope? = null,
) : ViewModel() {
    private val searchQuery = MutableStateFlow(savedState[SEARCH_KEY] ?: "")
    private val favoritesOnly = MutableStateFlow(savedState[FAVORITES_KEY] ?: false)

    val state: StateFlow<LibraryScreenState> = combine(books, searchQuery, favoritesOnly, syncOutcomes) { currentBooks, query, favorites, outcome ->
        LibraryScreenState(currentBooks.toList(), query, favorites, outcome)
    }.stateIn(stateScope ?: viewModelScope, SharingStarted.WhileSubscribed(5_000), LibraryScreenState(
        searchQuery = searchQuery.value,
        favoritesOnly = favoritesOnly.value,
    ))

    fun search(query: String) {
        savedState[SEARCH_KEY] = query
        searchQuery.value = query
    }

    fun toggleFavorites() {
        val next = !favoritesOnly.value
        savedState[FAVORITES_KEY] = next
        favoritesOnly.value = next
    }

    companion object {
        private const val SEARCH_KEY = "library.search"
        private const val FAVORITES_KEY = "library.favoritesOnly"

        fun factory(app: CloudReaderApp): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
                require(LibraryViewModel::class.java.isAssignableFrom(modelClass))
                return LibraryViewModel(extras.createSavedStateHandle(), app.library.books, app.syncOutcome) as T
            }
        }
    }
}

@Composable
fun LibraryScreen(app: CloudReaderApp, actions: LibraryScreenActions,
    searchRequest: Int = 0, onSearchHandled: () -> Unit = {}) {
    val model: LibraryViewModel = viewModel(factory = LibraryViewModel.factory(app))
    val state by model.state.collectAsStateWithLifecycle()
    val last by androidx.compose.runtime.remember(app) {
        app.preferences.observe("sync.lastSuccess", "")
    }.collectAsStateWithLifecycle(initialValue = "")
    val status = when {
        state.syncOutcome?.failed?.isNotEmpty() == true -> "Sync needs attention"
        !state.syncOutcome?.successful.isNullOrEmpty() -> "Synced to ${state.syncOutcome!!.successful.size} destinations"
        else -> "Your shelf is ready offline"
    }
    io.github.haige120.cloudreader.ui.LibraryContent(
        books = state.books, search = state.searchQuery, favoritesOnly = state.favoritesOnly,
        elapsed = app.readingTime.timer::elapsed, searchRequest = searchRequest, onSearchHandled = onSearchHandled,
        searchBackHandler = { close -> androidx.activity.compose.BackHandler(onBack = close) },
        lastSync = last.toLongOrNull()?.let { java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it)) },
        syncStatus = status, onSearch = model::search, onFavorites = model::toggleFavorites,
        onImport = actions.onImport, onSync = actions.onSync, onOpen = actions.onOpen,
        cover = { book -> shelfArtwork(app, book) },
        onFinish = actions.onFinish,
        lookup = { book -> app.library.fileFor(book)?.let { app.library.files.shelf(it, book) } },
        onAsk = { actions.onAsk(it, null) }, onFavorite = actions.onToggleFavorite, onRemove = actions.onRemove,
        onRename = actions.onRename,
    )
}
