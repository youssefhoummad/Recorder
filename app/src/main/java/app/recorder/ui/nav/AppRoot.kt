package app.recorder.ui.nav

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.compose.animation.slideIn
import androidx.compose.animation.slideOut
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.recorder.IconSwitch
import app.recorder.R
import app.recorder.audio.RecEvent
import app.recorder.audio.RecorderStateHolder
import app.recorder.data.SettingsRepository
import app.recorder.domain.AppSettings
import app.recorder.ui.library.LibraryScreen
import app.recorder.ui.onboarding.OnboardingScreen
import app.recorder.ui.player.PlayerScreen
import app.recorder.ui.record.RecordScreen
import app.recorder.ui.settings.SettingsScreen
import app.recorder.ui.trash.TrashScreen
import app.recorder.ui.theme.RecorderTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

object Routes {
    const val ONBOARDING = "onboarding"
    const val RECORD = "record"
    const val LIBRARY = "library"
    const val TRASH = "trash"
    const val SETTINGS = "settings"
    const val PLAYER = "player/{id}"
    const val EDITOR = "editor/{id}"
    const val FILTERS = "filters/{id}"
    fun filters(id: Long) = "filters/$id"
    fun editor(id: Long) = "editor/$id"
    fun player(id: Long) = "player/$id"
}

@HiltViewModel
class RootViewModel @Inject constructor(
    private val holder: RecorderStateHolder,
    private val settingsRepo: SettingsRepository,
    private val repo: app.recorder.domain.RecordingRepository,
    @dagger.hilt.android.qualifiers.ApplicationContext private val app: android.content.Context,
) : ViewModel() {
    val events: SharedFlow<RecEvent> = holder.events
    /** A recording saved while the screen was not open, still waiting for its name. */
    val pendingRename: StateFlow<Long?> = holder.pendingRename
    val settings: StateFlow<AppSettings?> = settingsRepo.settings.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    init {
        // Reconcile the launcher alias on every start: an update can retire the
        // previously enabled variant (or the user had a removed color), and the
        // enabled alias must always match the stored choice.
        viewModelScope.launch {
            runCatching { IconSwitch.apply(app, settingsRepo.current().appIcon) }
        }
    }
    fun rename(id: Long, title: String) { viewModelScope.launch { repo.rename(id, title) } }
    fun nameDone() { holder.clearRequestName() }
    fun finishOnboarding() { viewModelScope.launch { settingsRepo.update { it.copy(onboardingDone = true) } } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppRoot(vm: RootViewModel = hiltViewModel()) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val s = settings ?: return // wait for DataStore so we pick the right start destination
    RecorderTheme(s.theme, s.accent) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            val nav = rememberNavController()
            val snackbar = remember { SnackbarHostState() }
            val ctx = LocalContext.current
            val openLabel = stringResource(R.string.open)
            var renameId by remember { mutableStateOf<Long?>(null) }
            var renameText by remember { mutableStateOf("") }
            val pendingName by vm.pendingRename.collectAsStateWithLifecycle()
            // The prompt also appears when the recording was stopped while the app was
            // in the background (notification), not only right after saving on screen.
            LaunchedEffect(pendingName) {
                pendingName?.let { if (renameId == null) { renameId = it; renameText = "" } }
            }

            LaunchedEffect(Unit) {
                vm.events.collect { e ->
                    when (e) {
                        is RecEvent.Saved -> if (vm.settings.value?.askName != true) {
                            val r = snackbar.showSnackbar(ctx.getString(R.string.saved_snackbar), openLabel, duration = SnackbarDuration.Short)
                            if (r == SnackbarResult.ActionPerformed) nav.navigate(Routes.player(e.id))
                        }
                        RecEvent.StorageLow -> snackbar.showSnackbar(ctx.getString(R.string.storage_low))
                        RecEvent.FocusLost -> snackbar.showSnackbar(ctx.getString(R.string.focus_lost))
                        RecEvent.Recovered -> snackbar.showSnackbar(ctx.getString(R.string.recovered_snackbar))
                        is RecEvent.Error -> snackbar.showSnackbar(ctx.getString(R.string.error_generic, e.message))
                    }
                }
            }

            // Record is home; Library and Settings open on top of it, so the
            // system back button always returns to Record.
            renameId?.let { rid ->
                AlertDialog(
                    onDismissRequest = { renameId = null; vm.nameDone() },
                    title = { Text(stringResource(R.string.rename_title)) },
                    text = { OutlinedTextField(renameText, { renameText = it }, singleLine = true) },
                    confirmButton = { TextButton({ if (renameText.isNotBlank()) vm.rename(rid, renameText.trim()); renameId = null; vm.nameDone() }) { Text(stringResource(R.string.rename)) } },
                    dismissButton = { TextButton({ renameId = null; vm.nameDone() }) { Text(stringResource(R.string.cancel)) } },
                )
            }

            Scaffold(
                modifier = Modifier.fillMaxSize(),
                containerColor = MaterialTheme.colorScheme.surface,
                contentWindowInsets = WindowInsets(0),
                snackbarHost = { SnackbarHost(snackbar) },
            ) { pad ->
                val ltr = LocalLayoutDirection.current == LayoutDirection.Ltr
                NavHost(
                    nav,
                    startDestination = if (s.onboardingDone) Routes.RECORD else Routes.ONBOARDING,
                    modifier = Modifier.padding(pad),
                    // Clearly noticeable slide+fade between pages, RTL-aware: in Arabic
                    // (RTL) the new page comes in from the left, in English from the right.
                    enterTransition = { slideIn(tween(300)) { sz -> IntOffset(if (ltr) sz.width else -sz.width, 0) } + fadeIn(tween(300)) },
                    exitTransition = { slideOut(tween(300)) { sz -> IntOffset(if (ltr) -sz.width / 3 else sz.width / 3, 0) } + fadeOut(tween(300)) },
                    popEnterTransition = { slideIn(tween(300)) { sz -> IntOffset(if (ltr) -sz.width / 3 else sz.width / 3, 0) } + fadeIn(tween(300)) },
                    popExitTransition = { slideOut(tween(300)) { sz -> IntOffset(if (ltr) sz.width else -sz.width, 0) } + fadeOut(tween(300)) },
                ) {
                    composable(Routes.ONBOARDING) {
                        OnboardingScreen(onDone = {
                            vm.finishOnboarding()
                            nav.navigate(Routes.RECORD) { popUpTo(Routes.ONBOARDING) { inclusive = true } }
                        })
                    }
                    composable(Routes.RECORD) {
                        RecordScreen(
                            snackbar,
                            onOpenLibrary = { nav.navigate(Routes.LIBRARY) },
                            onOpenSettings = { nav.navigate(Routes.SETTINGS) },
                        )
                    }
                    composable(Routes.LIBRARY) {
                        LibraryScreen(snackbar, onOpen = { nav.navigate(Routes.player(it)) }, onBack = { nav.popBackStack() })
                    }
                    composable(Routes.SETTINGS) { SettingsScreen(onOpenTrash = { nav.navigate(Routes.TRASH) }, onBack = { nav.popBackStack() }) }
                    composable(Routes.TRASH) { TrashScreen(onBack = { nav.popBackStack() }) }
                    composable(Routes.PLAYER, arguments = listOf(androidx.navigation.navArgument("id") { type = androidx.navigation.NavType.LongType })) {
                        PlayerScreen(onBack = { nav.popBackStack() }, onEdit = { nav.navigate(Routes.editor(it)) }, onFilters = { nav.navigate(Routes.filters(it)) })
                    }
                    composable(Routes.FILTERS, arguments = listOf(androidx.navigation.navArgument("id") { type = androidx.navigation.NavType.LongType })) {
                        app.recorder.filters.FiltersScreen(
                            onBack = { nav.popBackStack() },
                            onSaved = { id -> nav.navigate(Routes.player(id)) },
                        )
                    }
                    composable(Routes.EDITOR, arguments = listOf(androidx.navigation.navArgument("id") { type = androidx.navigation.NavType.LongType })) {
                        app.recorder.ui.editor.EditorScreen(
                            onBack = { nav.popBackStack() },
                            onSaved = { id -> nav.navigate(Routes.player(id)) { popUpTo(Routes.LIBRARY) } },
                        )
                    }
                }
            }
        }
    }
}
