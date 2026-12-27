package io.github.pahwaranger.podcasts.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import io.github.pahwaranger.podcasts.R
import io.github.pahwaranger.podcasts.data.SubscribeResult
import kotlinx.coroutines.delay

private const val HOME = "home"
private const val LIBRARY = "library"
private const val SUBSCRIPTIONS = "subscriptions"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PodcastsRoot(model: PodcastsViewModel = viewModel(factory = PodcastsViewModel.Factory)) {
    val home by model.home.collectAsStateWithLifecycle()
    val shows by model.shows.collectAsStateWithLifecycle()
    val nowPlaying by model.nowPlaying.collectAsStateWithLifecycle()
    val refreshing by model.refreshing.collectAsStateWithLifecycle()
    val dialog by model.rssDialog.collectAsStateWithLifecycle()
    // Keeps "3 hours ago" true while the app stays open.
    val minute by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(60_000)
            value = System.currentTimeMillis()
        }
    }
    var playerOpen by rememberSaveable { mutableStateOf(false) }
    val navigation = rememberNavController()
    val snackbar = remember { SnackbarHostState() }
    val resources = LocalResources.current

    LifecycleStartEffect(model) {
        model.refreshIfStale()
        onStopOrDispose {}
    }
    LaunchedEffect(model) {
        model.messages.collect { message ->
            snackbar.showSnackbar(
                when (message) {
                    is Message.Subscribed -> resources.getString(R.string.subscribed_to, message.title)
                    is Message.AlreadySubscribed -> resources.getString(R.string.already_subscribed, message.title)
                    is Message.RefreshFailed ->
                        resources.getQuantityString(R.plurals.refresh_failed, message.shows, message.shows)
                },
            )
        }
    }

    val entry by navigation.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    fun tab(target: String) = navigation.navigate(target) {
        popUpTo(navigation.graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            Column {
                nowPlaying?.let { now ->
                    MiniPlayer(now, onOpen = { playerOpen = true }, onToggle = { model.togglePlay(now.row.episode.id) })
                }
                NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                    val onHome = route == null || route == HOME
                    NavigationBarItem(
                        selected = onHome,
                        onClick = { tab(HOME) },
                        icon = { Icon(painterResource(if (onHome) R.drawable.ic_home_filled else R.drawable.ic_home), null) },
                        label = { Text(stringResource(R.string.home)) },
                    )
                    NavigationBarItem(
                        selected = !onHome,
                        onClick = { if (route == SUBSCRIPTIONS) navigation.popBackStack(LIBRARY, false) else tab(LIBRARY) },
                        icon = { Icon(painterResource(R.drawable.ic_library), null) },
                        label = { Text(stringResource(R.string.library)) },
                    )
                }
            }
        },
    ) { padding ->
        // Only the bottom: each screen's top bar makes room for the status bar itself.
        Box(Modifier.fillMaxSize().padding(bottom = padding.calculateBottomPadding())) {
            NavHost(navigation, startDestination = HOME) {
                composable(HOME) {
                    HomeScreen(
                        home = home,
                        playingId = nowPlaying?.takeIf { it.playing }?.row?.episode?.id,
                        refreshing = refreshing,
                        now = minute,
                        onRefresh = model::refresh,
                        onToggle = model::togglePlay,
                        onMore = {
                            tab(LIBRARY)
                            navigation.navigate(SUBSCRIPTIONS) { launchSingleTop = true }
                        },
                        onAdd = model::openRssDialog,
                    )
                }
                composable(LIBRARY) { LibraryScreen { navigation.navigate(SUBSCRIPTIONS) } }
                composable(SUBSCRIPTIONS) {
                    SubscriptionsScreen(shows, onBack = { navigation.popBackStack() }, onAdd = model::openRssDialog)
                }
            }
        }
    }

    (dialog as? RssDialog.Open)?.let { AddByRss(it, onDismiss = model::closeRssDialog, onSubscribe = model::subscribe) }

    val current = nowPlaying
    if (playerOpen && current != null) {
        ModalBottomSheet(
            onDismissRequest = { playerOpen = false },
            sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
            shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
            containerColor = MaterialTheme.colorScheme.surface,
        ) {
            PlayerContent(
                current,
                onToggle = { model.togglePlay(current.row.episode.id) },
                onBack = model::skipBack,
                onForward = model::skipForward,
                onSeek = model::seekTo,
            )
        }
    }
}

@Composable
private fun AddByRss(state: RssDialog.Open, onDismiss: () -> Unit, onSubscribe: (String) -> Unit) {
    val link = rememberTextFieldState()
    val submit = { onSubscribe(link.text.toString()) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val problem = when (state.problem) {
        SubscribeResult.InvalidLink -> stringResource(R.string.error_invalid)
        SubscribeResult.NotAPodcast -> stringResource(R.string.error_not_podcast)
        SubscribeResult.Unreachable -> stringResource(R.string.error_unreachable)
        else -> null
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.rss_title), style = MaterialTheme.typography.titleLarge) },
        text = {
            TextField(
                state = link,
                modifier = Modifier.focusRequester(focus),
                label = { Text(stringResource(R.string.rss_field)) },
                lineLimits = TextFieldLineLimits.SingleLine,
                enabled = !state.busy,
                isError = problem != null,
                supportingText = problem?.let { { Text(it) } },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                onKeyboardAction = { submit() },
            )
        },
        confirmButton = {
            TextButton(onClick = submit, enabled = !state.busy) { Text(stringResource(R.string.subscribe)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
