package io.github.pahwaranger.podcasts.ui

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import io.github.pahwaranger.podcasts.Covers
import io.github.pahwaranger.podcasts.Layout
import io.github.pahwaranger.podcasts.PodcastsApp
import io.github.pahwaranger.podcasts.R
import io.github.pahwaranger.podcasts.data.Download
import io.github.pahwaranger.podcasts.data.DownloadState
import io.github.pahwaranger.podcasts.data.SubscribeResult
import io.github.pahwaranger.podcasts.data.feedKey
import io.github.pahwaranger.podcasts.directory.StoredEpisodes
import io.github.pahwaranger.podcasts.playback.FASTEST_ON_SPEAKER
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.merge

private const val EXPLORE = "explore"
private const val POPULAR = "popular"
private const val SEARCH = "search"
private const val SHOW = "show?feed={feed}"
private const val EPISODE = "episode?id={id}&found={found}"
private const val HOME = "home"
private const val SUBSCRIPTIONS = "subscriptions"
private const val QUEUE = "queue"
private const val DOWNLOADS = "downloads"
private const val SETTINGS = "settings"
private const val AUTO_DOWNLOADING = "auto-downloading"
private const val DATABASE_SIZE = "database-size"
private val TABS = listOf(HOME, EXPLORE, QUEUE, SETTINGS)
private const val PAGE_FADE_MS = 700

private fun showRoute(feedUrl: String) = "show?feed=${Uri.encode(feedUrl)}"

private fun episodeRoute(id: Long) = "episode?id=$id"

/** For an episode that may not be stored yet. The [key] is from [PodcastsViewModel.open]. */
private fun foundEpisodeRoute(key: String) = "episode?found=${Uri.encode(key)}"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PodcastsRoot(
    model: PodcastsViewModel = viewModel(factory = PodcastsViewModel.Factory),
    explore: ExploreViewModel = viewModel(factory = ExploreViewModel.Factory),
) {
    val app = LocalContext.current.applicationContext as PodcastsApp
    val version = app.version
    val update by app.updater.state.collectAsStateWithLifecycle()
    val home by model.home.collectAsStateWithLifecycle()
    val shows by model.shows.collectAsStateWithLifecycle()
    val nowPlaying by model.nowPlaying.collectAsStateWithLifecycle()
    val refreshing by model.refreshing.collectAsStateWithLifecycle()
    val refreshed by model.refreshed.collectAsStateWithLifecycle()
    val dialog by model.rssDialog.collectAsStateWithLifecycle()
    val subscribed by model.subscribed.collectAsStateWithLifecycle()
    val subscribing by model.subscribing.collectAsStateWithLifecycle()
    val importOffer by model.importOffer.collectAsStateWithLifecycle()
    val queue by model.queue.collectAsStateWithLifecycle()
    val downloaded by model.downloaded.collectAsStateWithLifecycle()
    val heard by model.heard.collectAsStateWithLifecycle()
    val layout by model.settings.layout.flow.collectAsStateWithLifecycle()
    val covers by model.settings.covers.flow.collectAsStateWithLifecycle()
    val speaker by model.casting.speaker.collectAsStateWithLifecycle()
    val downloadSizes by model.downloadSizes.collectAsStateWithLifecycle()
    val downloadProgress by model.downloadProgress.collectAsStateWithLifecycle()
    // Keeps "3 hours ago" true while the app stays open.
    val minute by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(60_000)
            value = System.currentTimeMillis()
        }
    }
    var episodeMenu by rememberSaveable { mutableStateOf<Long?>(null) }
    var showMenu by rememberSaveable { mutableStateOf<Long?>(null) }
    var playerOpen by rememberSaveable { mutableStateOf(false) }
    var showUpdate by rememberSaveable { mutableStateOf(false) }
    val navigation = rememberNavController()
    val snackbar = remember { SnackbarHostState() }
    val resources = LocalResources.current

    LifecycleStartEffect(model) {
        model.refreshIfStale()
        onStopOrDispose {}
    }
    LaunchedEffect(model, explore) {
        merge(model.messages, explore.messages).collectLatest { message ->
            val text = when (message) {
                is Message.Subscribed -> resources.getString(R.string.subscribed_to, message.title)
                is Message.AlreadySubscribed -> resources.getString(R.string.already_subscribed, message.title)
                is Message.RefreshFailed -> {
                    snackbar.showSnackbar(Boxes(refreshFailures(message.shows, resources)))
                    return@collectLatest
                }
                Message.PopularFailed -> resources.getString(R.string.popular_failed)
                is Message.Unsubscribed -> resources.getString(R.string.unsubscribed_from, message.title)
                Message.SubscribeFailed -> resources.getString(R.string.subscribe_failed)
                Message.EpisodeUnavailable -> resources.getString(R.string.episode_failed)
                is Message.Imported -> resources.getQuantityString(R.plurals.imported, message.shows, message.shows)
                Message.NothingToImport -> resources.getString(R.string.import_nothing_new)
                Message.NotASubscriptionList -> resources.getString(R.string.import_not_a_list)
                is Message.AddedToQueue -> resources.getString(R.string.added_to_queue)
                is Message.RemovedFromQueue -> resources.getString(
                    if (message.episodes.size == 1) R.string.removed_from_queue else R.string.queue_cleared,
                )
                is Message.RemovedDownloads ->
                    resources.getQuantityString(R.plurals.downloads_removed, message.downloads.size, message.downloads.size)
                Message.NothingToRemove -> resources.getString(R.string.nothing_to_remove)
                is Message.Marked -> resources.getString(
                    when {
                        message.wholeShow -> R.string.marked_all_played
                        message.played -> R.string.marked_played
                        else -> R.string.marked_unplayed
                    },
                )
                is Message.InboxCleared -> resources.getString(if (message.episodes.size == 1) R.string.removed_from_inbox else R.string.inbox_cleared)
                is Message.HistoryCleared -> resources.getString(R.string.history_cleared)
                is Message.Exported -> resources.getQuantityString(R.plurals.exported, message.shows, message.shows)
                Message.ExportFailed -> resources.getString(R.string.export_failed)
                is Message.SpeakerLost -> if (message.positionMs == null) resources.getString(R.string.speaker_lost, message.name)
                else resources.getString(R.string.speaker_lost_at, message.name, clock(message.positionMs))
                is Message.SpeakerUnreachable -> resources.getString(R.string.speaker_unreachable, message.name)
            }
            val undoable = message is Message.Unsubscribed || message is Message.AddedToQueue ||
                message is Message.RemovedFromQueue || message is Message.RemovedDownloads ||
                message is Message.InboxCleared || message is Message.HistoryCleared || (message is Message.Marked && message.before.isNotEmpty())
            var undone = false
            try {
                val undo = if (undoable) resources.getString(R.string.undo) else null
                undone = snackbar.showSnackbar(text, undo, duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed
            } finally {
                // The next message replaces this one, which counts as no.
                if (undone) model.undo(message) else model.dismissed(message)
            }
        }
    }

    val files = LocalContext.current.contentResolver
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) model.offerImport({ files.nameOf(uri) }) { files.openInputStream(uri) }
    }
    // Apps label OPML files in many ways, so every file is offered and the contents decide.
    val chooseFile = { picker.launch(arrayOf("*/*")) }

    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/x-opml")) { uri ->
        // "t" empties a file that is being replaced.
        if (uri != null) model.export { files.openOutputStream(uri, "wt") }
    }

    val entry by navigation.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    // Show and episode pages open inside whichever tab you are in.
    var tab by rememberSaveable { mutableStateOf(HOME) }
    LaunchedEffect(route) { if (route in TABS) tab = route!! }
    // Which tab each page was opened in, by back stack entry.
    val tabOfPage = rememberSaveable { HashMap<String, String>() }
    DisposableEffect(navigation) {
        val listener = NavController.OnDestinationChangedListener { controller, _, _ ->
            controller.currentBackStackEntry?.let { tabOfPage.getOrPut(it.id) { tab } }
        }
        navigation.addOnDestinationChangedListener(listener)
        onDispose { navigation.removeOnDestinationChangedListener(listener) }
    }
    fun placeOf(page: NavBackStackEntry) = TABS.indexOf(page.destination.route.takeIf { it in TABS } ?: tabOfPage[page.id])
    /** How many tabs to the end this change goes, or 0 when it stays in one. */
    fun AnimatedContentTransitionScope<NavBackStackEntry>.tabSteps(): Int {
        val from = placeOf(initialState)
        val to = placeOf(targetState)
        return if (from < 0 || to < 0) 0 else to - from
    }
    fun open(target: String) {
        val from = tab
        tab = target
        if (target == HOME) {
            navigation.popBackStack(HOME, inclusive = false, saveState = from != HOME)
        } else if (target == from) {
            navigation.popBackStack(target, inclusive = false)
        } else {
            navigation.navigate(target) {
                popUpTo(navigation.graph.findStartDestination().id) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }
    }
    LaunchedEffect(app) {
        app.showUpdate.collect {
            if (!it) return@collect
            app.showUpdate.value = false
            showUpdate = true
            playerOpen = false
            if (tab != SETTINGS) open(SETTINGS)
            // The tab comes back with whatever page was open in it.
            navigation.popBackStack(SETTINGS, inclusive = false)
        }
    }
    val openShow = { feedUrl: String -> navigation.navigate(showRoute(feedUrl)) }
    val openEpisode = { id: Long -> navigation.navigate(episodeRoute(id)) }
    val playingRow = nowPlaying?.takeIf { it.playing }?.row
    val playing = playingRow?.episode
    val queued = remember(nowPlaying?.row, queue) { queue?.let { queueCount(nowPlaying?.row, it) } }
    val episodes = EpisodeActions(
        playingId = playing?.id,
        queued = remember(queue) { queue.orEmpty().mapTo(mutableSetOf()) { it.episode.id } },
        downloads = remember(downloaded) { downloaded.orEmpty().associate { it.download.episodeId to it.download } },
        progress = downloadProgress,
        onToggle = model::togglePlay,
        onQueue = model::toggleQueue,
        onDownload = model::toggleDownload,
        onMenu = { episodeMenu = it },
        compact = layout == Layout.COMPACT,
        episodeCovers = covers == Covers.EPISODE,
    )
    val found = FoundActions(
        subscribed = subscribed,
        subscribing = subscribing,
        stored = remember(playingRow, queue, downloaded, heard) {
            StoredEpisodes(listOfNotNull(playingRow) + queue.orEmpty() + downloaded.orEmpty().map { it.row } + heard)
        }::find,
        episodes = episodes,
        now = minute,
        onShow = openShow,
        onSubscribe = model::toggleSubscription,
        withEpisode = model::withEpisode,
        // Two quick taps open it once.
        onOpen = { navigation.navigate(foundEpisodeRoute(model.open(it))) { launchSingleTop = true } },
        onUnplayed = { model.markPlayed(it, false) },
    )

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        snackbarHost = { MessageHost(snackbar) },
        bottomBar = {
            Column {
                nowPlaying?.let { now ->
                    MiniPlayer(now, speaker, onOpen = { playerOpen = true }, onToggle = { model.togglePlay(now.row.episode.id) })
                }
                val queuedLabel = queued?.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.episodes, it, it) }
                NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                    NavigationBarItem(
                        selected = tab == HOME,
                        onClick = { open(HOME) },
                        icon = { Icon(painterResource(if (tab == HOME) R.drawable.ic_home_filled else R.drawable.ic_home), null) },
                        label = { Text(stringResource(R.string.home)) },
                    )
                    NavigationBarItem(
                        selected = tab == EXPLORE,
                        onClick = { open(EXPLORE) },
                        icon = { Icon(painterResource(R.drawable.ic_search), null) },
                        label = { Text(stringResource(R.string.explore)) },
                    )
                    NavigationBarItem(
                        selected = tab == QUEUE,
                        onClick = { open(QUEUE) },
                        icon = { BadgedBox({ QueueBadge(queued ?: 0) }) { Icon(painterResource(R.drawable.ic_playlist_play), null) } },
                        modifier = Modifier.semantics { if (queuedLabel != null) stateDescription = queuedLabel },
                        label = { Text(stringResource(R.string.queue)) },
                    )
                    NavigationBarItem(
                        selected = tab == SETTINGS,
                        onClick = { open(SETTINGS) },
                        icon = {
                            BadgedBox({ if (update.available != null) Badge() }) { Icon(painterResource(R.drawable.ic_settings), null) }
                        },
                        label = { Text(stringResource(R.string.settings)) },
                    )
                }
            }
        },
    ) { padding ->
        // Only the bottom: each screen's top bar makes room for the status bar itself.
        Box(Modifier.fillMaxSize().padding(bottom = padding.calculateBottomPadding())) {
            NavHost(
                navigation,
                startDestination = HOME,
                enterTransition = { tabSteps().let { if (it == 0) fadeIn(tween(PAGE_FADE_MS)) else tabEnters(it) } },
                exitTransition = { tabSteps().let { if (it == 0) fadeOut(tween(PAGE_FADE_MS)) else tabLeaves(it) } },
                predictivePopEnterTransition = { revealed() },
                predictivePopExitTransition = { edge -> swipedAway(edge) },
            ) {
                page(HOME) {
                    HomeScreen(
                        version = version,
                        home = home,
                        queued = queued,
                        actions = episodes,
                        refreshing = refreshing,
                        refreshed = refreshed,
                        now = minute,
                        onRefresh = model::refresh,
                        onClear = model::clearInbox,
                        onRemove = model::removeFromInbox,
                        onMore = { navigation.navigate(SUBSCRIPTIONS) { launchSingleTop = true } },
                        onQueue = { open(QUEUE) },
                        onFind = { open(EXPLORE) },
                        onImport = chooseFile,
                        onAdd = model::openRssDialog,
                        onShow = openShow,
                        onEpisode = openEpisode,
                        castButton = { CastButton(model.casting, speaker) },
                    )
                }
                page(QUEUE) {
                    val history by model.history.collectAsStateWithLifecycle()
                    val showHistory by model.settings.showHistory.flow.collectAsStateWithLifecycle()
                    QueueScreen(
                        nowPlaying?.row, queue, history, showHistory, episodes, minute,
                        onShowHistory = model.settings.showHistory::set,
                        onReorder = model::reorderQueue,
                        onClearQueue = model::clearQueue,
                        onClearHistory = model::clearHistory,
                        onEpisode = openEpisode,
                    )
                }
                page(DOWNLOADS) {
                    val storage by app.storage.collectAsStateWithLifecycle()
                    DownloadsScreen(
                        downloaded, downloadSizes, storage, episodes,
                        onBack = { navigation.popBackStack() },
                        onRemove = model::removeDownloads,
                        onRemoveOne = model::removeDownload,
                        onEpisode = openEpisode,
                    )
                }
                page(SETTINGS) {
                    val hasWatch by model.hasWatch.collectAsStateWithLifecycle()
                    val storage by app.storage.collectAsStateWithLifecycle()
                    SettingsScreen(
                        model.settings, shows.orEmpty(),
                        downloaded = downloaded.orEmpty().count { it.download.state == DownloadState.DONE },
                        downloadedBytes = downloadSizes.values.sum(),
                        storage = storage,
                        hasWatch = hasWatch,
                        updater = app.updater,
                        version = version,
                        contents = app.episodeLimit.contents,
                        onDatabaseSize = { navigation.navigate(DATABASE_SIZE) },
                        onDownloads = { navigation.navigate(DOWNLOADS) },
                        onAutoDownloading = { navigation.navigate(AUTO_DOWNLOADING) },
                        onImport = chooseFile,
                        onExport = { saver.launch("podcasts.opml") },
                        showUpdate = showUpdate,
                        onUpdateShown = { showUpdate = false },
                    )
                }
                page(AUTO_DOWNLOADING) {
                    AutoDownloadingScreen(
                        model.settings, shows.orEmpty(),
                        onBack = { navigation.popBackStack() },
                        onQueue = model::setAutoDownloadQueue,
                        onWifiOnly = model::setWifiOnly,
                        onShow = model::setAutoDownload,
                    )
                }
                page(DATABASE_SIZE) {
                    val database: DatabaseViewModel = viewModel(factory = DatabaseViewModel.Factory)
                    val contents by database.contents.collectAsStateWithLifecycle()
                    val older by database.older.collectAsStateWithLifecycle()
                    val auto by model.settings.autoEpisodeLimit.flow.collectAsStateWithLifecycle()
                    val limit by database.limit.collectAsStateWithLifecycle()
                    DatabaseSizeScreen(
                        contents, older, auto, limit,
                        autoLimit = database::autoLimit,
                        onBack = { navigation.popBackStack() },
                        onAuto = database::setAuto,
                        onLimit = database::setLimit,
                    )
                }
                page(SUBSCRIPTIONS) {
                    SubscriptionsScreen(
                        shows,
                        onBack = { navigation.popBackStack() },
                        onAdd = model::openRssDialog,
                        onFind = { open(EXPLORE) },
                        onImport = chooseFile,
                        onShow = openShow,
                        onMenu = { showMenu = it },
                    )
                }
                page(EXPLORE) {
                    ExploreScreen(
                        explore, found,
                        onSearch = {
                            explore.query.clearText()
                            navigation.navigate(SEARCH) { launchSingleTop = true }
                        },
                        onMore = { navigation.navigate(POPULAR) { launchSingleTop = true } },
                    )
                }
                page(POPULAR) { PopularScreen(explore, found, onBack = { navigation.popBackStack() }) }
                page(SEARCH) {
                    SearchScreen(explore, found, onBack = { navigation.popBackStack() }, onAddByRss = model::openRssDialog)
                }
                page(SHOW) { entry ->
                    val feedUrl = entry.arguments?.getString("feed").orEmpty()
                    val show: ShowViewModel = viewModel(factory = ShowViewModel.factory(feedUrl))
                    val page by show.page.collectAsStateWithLifecycle()
                    val older by show.older.collectAsStateWithLifecycle()
                    val downloadAll by model.settings.autoDownloadAll.flow.collectAsStateWithLifecycle()
                    ShowScreen(
                        page,
                        older = older,
                        onOlder = show::showOlder,
                        actions = episodes,
                        subscribing = feedKey(feedUrl) in subscribing,
                        downloadAll = downloadAll,
                        now = minute,
                        onBack = { navigation.popBackStack() },
                        onRetry = show::load,
                        onSubscribe = { model.toggleSubscription(feedUrl) },
                        onAutoDownload = model::setAutoDownload,
                        onAutoQueue = model::setAutoQueue,
                        onEpisode = openEpisode,
                        onMenu = { showMenu = it },
                    )
                }
                page(
                    EPISODE,
                    listOf(
                        navArgument("id") { type = NavType.LongType; defaultValue = 0L },
                        navArgument("found") { type = NavType.StringType; nullable = true },
                    ),
                ) { entry ->
                    val episode: EpisodeViewModel = viewModel(
                        factory = EpisodeViewModel.factory(
                            entry.arguments!!.getLong("id").takeIf { it > 0 }, entry.arguments!!.getString("found")?.let(model::found), model::store,
                        ),
                    )
                    val page by episode.page.collectAsStateWithLifecycle()
                    val loaded = page as? Load.Done
                    if (loaded != null && loaded.value == null) LaunchedEffect(Unit) { navigation.popBackStack() }
                    EpisodeScreen(
                        loaded?.value,
                        episodes,
                        now = minute,
                        onBack = { navigation.popBackStack() },
                        onRetry = episode::loadNotes,
                        onShow = openShow,
                        withEpisode = model::withEpisode,
                        onPlayFrom = model::playFrom,
                    )
                }
            }
        }
    }

    (dialog as? RssDialog.Open)?.let { AddByRss(it, onDismiss = model::closeRssDialog, onSubscribe = model::subscribe) }

    importOffer?.let { ConfirmImport(it, onDismiss = model::declineImport, onImport = model::acceptImport) }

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
                speaker,
                castButton = { CastButton(model.casting, speaker) },
                onPlayHere = { model.playOnPhone(current.row.episode.id) },
                onToggle = { model.togglePlay(current.row.episode.id) },
                onBack = model::skipBack,
                onForward = model::skipForward,
                onSeek = model::seekTo,
                onEpisode = { playerOpen = false; openEpisode(current.row.episode.id) },
                onShow = { playerOpen = false; openShow(current.row.showFeedUrl) },
                onQueue = {
                    playerOpen = false
                    open(QUEUE)
                    // The tab comes back with whatever page was open in it.
                    navigation.popBackStack(QUEUE, inclusive = false)
                },
                controls = playerControls(model, episodes.downloads[current.row.episode.id], onMore = { episodeMenu = current.row.episode.id }),
            )
        }
    }

    // After the player, to open on top of it.
    episodeMenu?.let { id ->
        val row by remember(id) { model.episode(id) }.collectAsStateWithLifecycle(null)
        fun leaveFor(open: () -> Unit) { episodeMenu = null; playerOpen = false; open() }
        row?.let {
            EpisodeMenu(
                it,
                episodes.status(id),
                allButtons = layout == Layout.COMPACT || (route == QUEUE || route == DOWNLOADS) && !playerOpen,
                onDismiss = { episodeMenu = null },
                onPlayed = { played ->
                    episodeMenu = null
                    // Marking what is in the player takes it out.
                    if (played) playerOpen = false
                    model.markPlayed(id, played)
                },
                onNotes = if (route == EPISODE && !playerOpen) null else ({ leaveFor { openEpisode(id) } }),
                onShow = if (route == SHOW && !playerOpen) null else ({ leaveFor { openShow(it.showFeedUrl) } }),
            )
        }
    }
    showMenu?.let { id ->
        val show by remember(id) { model.show(id) }.collectAsStateWithLifecycle(null)
        show?.let {
            ShowMenu(
                it,
                onDismiss = { showMenu = null },
                onSubscribe = { showMenu = null; model.toggleSubscription(it.feedUrl) },
                onAllPlayed = { showMenu = null; model.markAllPlayed(id) },
            )
        }
    }
}

@Composable
private fun playerControls(model: PodcastsViewModel, download: Download?, onMore: () -> Unit): PlayerControls {
    val settings = model.settings
    val timer = model.sleepTimer
    val skipBack by settings.skipBackSeconds.flow.collectAsStateWithLifecycle()
    val skipForward by settings.skipForwardSeconds.flow.collectAsStateWithLifecycle()
    val speed by settings.speed.flow.collectAsStateWithLifecycle()
    val trimSilence by settings.trimSilence.flow.collectAsStateWithLifecycle()
    val sleep by timer.state.collectAsStateWithLifecycle()
    val measuring by model.measuring.collectAsStateWithLifecycle()
    val casting = model.casting.speaker.collectAsStateWithLifecycle().value?.connected == true
    return PlayerControls(
        skipBack, skipForward, if (casting) speed.coerceAtMost(FASTEST_ON_SPEAKER) else speed, casting, trimSilence, download, measuring[download?.episodeId], sleep, timer.clock,
        onSpeed = settings.speed::set,
        onTrimSilence = settings.trimSilence::set,
        onSleepAfter = timer::start,
        onSleepAtEnd = timer::startUntilEndOfEpisode,
        onSleepOff = timer::cancel,
        onMore = onMore,
    )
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
        SubscribeResult.NeedsSignIn -> stringResource(R.string.error_sign_in)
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

@Composable
private fun ConfirmImport(offer: ImportOffer, onDismiss: () -> Unit, onImport: () -> Unit) {
    val count = offer.shows.size
    val names = offer.shows.take(4).joinToString { it.title }
    val from = offer.fileName?.let { stringResource(R.string.import_from, it) } ?: stringResource(R.string.import_from_file)
    val list = if (count > 4) pluralStringResource(R.plurals.import_more, count - 4, names, count - 4) else "$names."
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.widthIn(max = 345.dp),
        title = { Text(pluralStringResource(R.plurals.import_title, count, count), style = MaterialTheme.typography.titleLarge) },
        text = {
            Text(
                "$from\n$list\n\n${stringResource(R.string.import_keep)}",
                Modifier.verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodyMedium,
            )
        },
        confirmButton = { TextButton(onClick = onImport) { Text(stringResource(R.string.import_confirm)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** The name a person would know the file by, or null when its app doesn't say. */
private fun ContentResolver.nameOf(uri: Uri): String? =
    query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { row ->
        if (row.moveToFirst()) row.getString(0) else null
    }
