package io.github.pahwaranger.podcasts.ui

import android.text.format.Formatter
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Badge
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import io.github.pahwaranger.podcasts.R
import io.github.pahwaranger.podcasts.Storage
import io.github.pahwaranger.podcasts.data.Download
import io.github.pahwaranger.podcasts.data.DownloadRow
import io.github.pahwaranger.podcasts.data.DownloadState
import io.github.pahwaranger.podcasts.data.EpisodeWithShow
import io.github.pahwaranger.podcasts.data.HISTORY_MS
import io.github.pahwaranger.podcasts.data.LEAST_HISTORY
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * How many episodes you have to listen to: what is in the player, unless it has finished, and what comes after it.
 * The watch counts the same way.
 */
fun queueCount(playing: EpisodeWithShow?, queue: List<EpisodeWithShow>): Int =
    queue.count { it.episode.id != playing?.episode?.id } + if (playing != null && !playing.episode.played) 1 else 0

/** The number on the Queue tab. Its colour sets it apart from the red dot on Settings. */
@Composable
fun QueueBadge(count: Int) {
    if (count > 0) Badge(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary) {
        Text(if (count > 99) "99+" else "$count")
    }
}

/** What is playing, what comes after it, and what came before. Its rows are short in both layouts. */
@Composable
fun QueueScreen(
    playing: EpisodeWithShow?,
    queue: List<EpisodeWithShow>?,
    history: List<EpisodeWithShow>?,
    showHistory: Boolean,
    actions: EpisodeActions,
    now: Long,
    onShowHistory: (Boolean) -> Unit,
    onReorder: (List<Long>) -> Unit,
    onClearQueue: () -> Unit,
    onClearHistory: () -> Unit,
    onEpisode: (Long) -> Unit,
) {
    // Each episode has one place on the page, although what is playing can be in the queue and is always in the history.
    val playingId = playing?.episode?.id
    val next = remember(queue, playingId) { queue?.filter { it.episode.id != playingId } }
    val past = remember(history, next, playingId, now) {
        val above = next.orEmpty().mapTo(mutableSetOf(playingId)) { it.episode.id }
        history?.filter { it.episode.id !in above }?.recent(now)
    }
    Column(Modifier.fillMaxSize()) {
        MainBar(stringResource(R.string.queue)) {
            if (!next.isNullOrEmpty() || !past.isNullOrEmpty()) MoreMenu { close ->
                if (!next.isNullOrEmpty()) MenuItem(R.drawable.ic_playlist_remove, stringResource(R.string.clear_queue)) { close(); onClearQueue() }
                if (!past.isNullOrEmpty()) MenuItem(R.drawable.ic_delete, stringResource(R.string.clear_history)) { close(); onClearHistory() }
            }
        }
        if (next == null) return@Column
        val list = rememberLazyListState()
        val scope = rememberCoroutineScope()
        val reorder by rememberUpdatedState { ids: List<Long> ->
            // What is playing stays in front if it is queued.
            onReorder(queue.orEmpty().map { it.episode.id }.filter { it == playingId } + ids)
        }
        val order = remember(list) { DragOrder(list, ABOVE_QUEUE) { reorder(it) } }
        LaunchedEffect(next) { order.follow(next.map { it.episode.id }) }
        LaunchedEffect(order) { snapshotFlow { list.layoutInfo to order.offset }.collect { order.swap() } }
        LaunchedEffect(order) {
            snapshotFlow { order.pastEdge() != 0f }.collectLatest { past ->
                while (past && order.scrollAtEdge()) withFrameNanos { }
            }
        }
        val rows = order.arrange(next) { it.episode.id }
        LazyColumn(Modifier.fillMaxSize().testTag("queue"), list) {
            // Always there, even if empty. The list would otherwise keep its place, and leave what starts playing above the top.
            item(key = "now-playing") {
                if (playing != null) QueueCard(
                    playing, actions, now, onEpisode, Modifier.background(MaterialTheme.colorScheme.secondaryContainer), line = false,
                ) { Listening(actions.status(playing.episode.id).playing) }
            }
            items(rows, key = { it.episode.id }) { row ->
                val id = row.episode.id
                val held = order.dragged == id
                val modifier = if (held) {
                    Modifier.zIndex(1f).graphicsLayer { translationY = order.offset }.shadow(6.dp)
                } else {
                    Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null)
                }
                QueueCard(row, actions, now, onEpisode, modifier.background(MaterialTheme.colorScheme.surface)) {
                    Handle(row.episode.title, id, order, rows.map { it.episode.id }, reorder)
                }
            }
            if (rows.isEmpty()) item(key = "nothing-queued") { Note(R.string.queue_empty, top = 18.dp) }
            item(key = HISTORY_HEADING) {
                HistoryHeading(showHistory) {
                    onShowHistory(!showHistory)
                    if (!showHistory) scope.launch { list.makeRoomBelow(HISTORY_HEADING) }
                }
            }
            if (showHistory && past != null) {
                items(past, key = { it.episode.id }) { row ->
                    val done = row.episode.played
                    QueueCard(
                        row, actions, now, onEpisode,
                        Modifier.animateItem().background(if (done) completedColor else MaterialTheme.colorScheme.surface),
                        label = dayLabel(row.episode.lastPlayedAt ?: 0, now), done = done,
                    )
                }
                if (past.isEmpty()) item(key = "no-history") { Note(R.string.history_empty) }
            }
        }
    }
}

/** One short row, with the line below it. History says when it was played, as its [label], instead of when it came out. */
@Composable
private fun QueueCard(
    row: EpisodeWithShow, actions: EpisodeActions, now: Long, onEpisode: (Long) -> Unit, modifier: Modifier,
    label: String? = null, done: Boolean = false, line: Boolean = true, handle: (@Composable () -> Unit)? = null,
) {
    val episode = row.episode
    val status = actions.status(episode.id)
    Column(modifier.fillMaxWidth()) {
        EpisodeRow(
            episode, status, label ?: ageLabel(episode.publishedAt, now, short = true), { onEpisode(episode.id) },
            row.cover(status.episodeCovers), row.showTitle, handle, done = done,
        )
        if (line) EpisodeDivider(done)
    }
}

/** What is playing. */
private const val ABOVE_QUEUE = 1

private const val HISTORY_HEADING = "history"

/** The last week of a history that starts with the latest, or its last ten episodes if those go back further. */
fun List<EpisodeWithShow>.recent(now: Long): List<EpisodeWithShow> =
    filterIndexed { i, row -> i < LEAST_HISTORY || now - (row.episode.lastPlayedAt ?: 0) < HISTORY_MS }

/** Shows or hides the history below it. */
@Composable
private fun HistoryHeading(open: Boolean, onToggle: () -> Unit) {
    val state = stringResource(if (open) R.string.shown else R.string.hidden)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onToggle)
            .semantics { stateDescription = state }.padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Section(R.string.history, Modifier.weight(1f))
        Icon(
            painterResource(if (open) R.drawable.ic_expand_less else R.drawable.ic_expand_more), null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Below a long queue the heading is at the end of the screen, and what it opens would be out of sight. */
private suspend fun LazyListState.makeRoomBelow(heading: String) {
    val before = layoutInfo.totalItemsCount
    snapshotFlow { layoutInfo.totalItemsCount }.first { it > before }
    val row = layoutInfo.visibleItemsInfo.firstOrNull { it.key == heading } ?: return
    val middle = (layoutInfo.viewportStartOffset + layoutInfo.viewportEndOffset) / 2
    if (row.offset > middle) animateScrollBy((row.offset - middle).toFloat())
}

/** Stands in for the rows of a part that has none. */
@Composable
private fun Note(text: Int, top: Dp = 4.dp) = Text(
    stringResource(text), Modifier.padding(start = 16.dp, end = 16.dp, top = top, bottom = 18.dp),
    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
)

/** Bars that move with the sound, where the other rows have their handle: this one always comes first. They rest while paused. */
@Composable
private fun Listening(playing: Boolean) {
    val label = stringResource(R.string.now_playing)
    val color = MaterialTheme.colorScheme.primary
    val swing by animateFloatAsState(if (playing) 1f else 0f, tween(300), label = "swing")
    // They keep moving until they have come to rest.
    val bars = if (playing || swing > 0f) {
        val sound = rememberInfiniteTransition(label = "listening")
        BARS.map {
            sound.animateFloat(it.from, it.to, infiniteRepeatable(tween(it.millis, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "bar")
        }
    } else null
    Box(Modifier.padding(start = 4.dp).size(48.dp).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(20.dp)) {
            val width = 3.5.dp.toPx()
            val gap = (size.width - width * BARS.size) / (BARS.size - 1)
            BARS.forEachIndexed { i, bar ->
                val height = size.height * lerp(bar.rest, bars?.get(i)?.value ?: bar.from, swing)
                drawRoundRect(color, Offset(i * (width + gap), size.height - height), Size(width, height), CornerRadius(1.dp.toPx()))
            }
        }
    }
}

/** How tall a bar is while paused, and between what heights it moves, in [millis]. */
private class Bar(val rest: Float, val from: Float, val to: Float, val millis: Int)

/** No two keep time with each other. */
private val BARS = listOf(Bar(0.3f, 0.45f, 1f, 430), Bar(0.55f, 0.95f, 0.3f, 520), Bar(0.4f, 0.6f, 0.2f, 370), Bar(0.25f, 0.8f, 0.35f, 610))

/** Drags the row. Screen readers get "Move up" and "Move down" instead. */
@Composable
private fun Handle(title: String, id: Long, order: DragOrder, ids: List<Long>, onReorder: (List<Long>) -> Unit) {
    val label = stringResource(R.string.reorder, title)
    val up = stringResource(R.string.move_up)
    val down = stringResource(R.string.move_down)
    val at = ids.indexOf(id)
    fun move(name: String, to: Int) = CustomAccessibilityAction(name) { onReorder(ids.moved(at, to)); true }
    Box(
        Modifier.padding(start = 4.dp).size(48.dp)
            .pointerInput(id) {
                detectDragGestures(
                    onDragStart = { order.start(id) },
                    onDragEnd = order::end,
                    onDragCancel = order::end,
                ) { change, by ->
                    change.consume()
                    order.drag(by.y)
                }
            }
            .semantics {
                contentDescription = label
                customActions = listOfNotNull(
                    if (at > 0) move(up, at - 1) else null,
                    if (at < ids.lastIndex) move(down, at + 1) else null,
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(R.drawable.ic_drag_handle), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * Follows the finger as it drags a row, and reports the new order once it lets go.
 * The list has [above] other items before the rows, and may have more after them.
 */
private class DragOrder(private val list: LazyListState, private val above: Int, private val onDone: (List<Long>) -> Unit) {
    var dragged by mutableStateOf<Long?>(null)
        private set

    /** How far the row is drawn from its place in the list. */
    var offset by mutableFloatStateOf(0f)
        private set

    /** The order on screen, from the start of a drag until the stored order has caught up. */
    private var order by mutableStateOf<List<Long>?>(null)
    private var stored: List<Long> = emptyList()

    fun <T> arrange(rows: List<T>, id: (T) -> Long): List<T> {
        val places = order?.withIndex()?.associate { (i, id) -> id to i } ?: return rows
        return rows.sortedBy { places[id(it)] ?: Int.MAX_VALUE }
    }

    /** The stored queue changed. */
    fun follow(ids: List<Long>) {
        stored = ids
        if (dragged == null) order = null
    }

    fun start(id: Long) {
        order = stored
        offset = 0f
        dragged = id
    }

    fun drag(by: Float) {
        offset += by
    }

    fun end() {
        swap()
        dragged = null
        offset = 0f
        // Keeps showing the new order while it is being stored.
        order?.let { if (it == stored) order = null else onDone(it) }
    }

    /** Moves the held row to where its middle is now. */
    fun swap() {
        val id = dragged ?: return
        val ids = order ?: return
        val visible = list.layoutInfo.visibleItemsInfo.filter { it.key in ids }
        val row = visible.firstOrNull { it.key == id } ?: return
        // The finger can move several times before the list shows the last swap. Until then its places are out of date.
        if (row.index != above + ids.indexOf(id)) return
        val middle = (row.offset + offset + row.size / 2f).coerceIn(visible.first().offset + 1f, visible.last().run { offset + size - 1f })
        val over = visible.firstOrNull { middle > it.offset && middle < it.offset + it.size }
        if (over == null || over === row) return
        val lands = if (over.index > row.index) over.offset + over.size - row.size else over.offset
        val from = ids.indexOf(id)
        val to = ids.indexOf(over.key)
        // Otherwise the list would scroll to follow its first row.
        if (row.index == list.firstVisibleItemIndex || over.index == list.firstVisibleItemIndex) {
            list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        }
        order = ids.moved(from, to)
        offset += row.offset - lands
    }

    /** How far the held row sticks out at the top (negative) or bottom of the list, while there are more rows that way. */
    fun pastEdge(): Float {
        val layout = list.layoutInfo
        val ids = order ?: return 0f
        val visible = layout.visibleItemsInfo.filter { it.key in ids }
        val row = visible.firstOrNull { it.key == dragged } ?: return 0f
        val top = row.offset + offset
        return when {
            top < layout.viewportStartOffset && visible.first().run { index > above || offset < layout.viewportStartOffset } ->
                top - layout.viewportStartOffset
            top + row.size > layout.viewportEndOffset &&
                visible.last().run { index < above + ids.lastIndex || offset + size > layout.viewportEndOffset } ->
                top + row.size - layout.viewportEndOffset
            else -> 0f
        }
    }

    /** Scrolls a little towards the edge that the row is held against. Returns false when there is no more to see. */
    suspend fun scrollAtEdge(): Boolean {
        val scrolled = list.scrollBy(pastEdge().coerceIn(-MOST_PER_FRAME, MOST_PER_FRAME))
        offset += scrolled
        return scrolled != 0f
    }

    private companion object {
        const val MOST_PER_FRAME = 24f
    }
}

private fun List<Long>.moved(from: Int, to: Int) = toMutableList().apply { add(to, removeAt(from)) }

@Composable
fun DownloadsScreen(
    downloads: List<DownloadRow>?,
    sizes: Map<Long, Long>,
    storage: Storage?,
    actions: EpisodeActions,
    onBack: () -> Unit,
    onRemove: (RemoveDownloads) -> Unit,
    onRemoveOne: (Long) -> Unit,
    onEpisode: (Long) -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        BackBar(stringResource(R.string.downloads), onBack) {
            MoreMenu { close ->
                MenuItem(R.drawable.ic_delete, stringResource(R.string.remove_all)) { close(); onRemove(RemoveDownloads.ALL) }
                MenuItem(R.drawable.ic_delete, stringResource(R.string.remove_old)) { close(); onRemove(RemoveDownloads.OLD) }
                MenuItem(R.drawable.ic_delete, stringResource(R.string.remove_played)) { close(); onRemove(RemoveDownloads.PLAYED) }
            }
        }
        if (downloads == null) return@Column
        if (downloads.isEmpty()) {
            Empty(stringResource(R.string.downloads_empty_title), stringResource(R.string.downloads_empty_body))
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize().testTag("downloads")) {
            // Always there, or the list would stay where it is and leave the bar out of sight above.
            item(key = "storage") {
                if (storage != null) {
                    StorageBar(storage, sizes.values.sum(), Modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 16.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
            items(downloads, key = { it.download.episodeId }) { (row, download) ->
                val id = row.episode.id
                DownloadedRow(row, download, sizes[id], actions.status(id), { onEpisode(id) }, { onRemoveOne(id) }, Modifier.animateItem())
            }
        }
    }
}

/** Says why an episode isn't here yet, or null if it is. */
@Composable
private fun downloadLabel(download: Download, progress: Float?): String? = when (download.state) {
    DownloadState.DONE -> null
    DownloadState.FAILED -> stringResource(R.string.download_failed)
    DownloadState.NO_SPACE -> stringResource(R.string.download_no_space)
    DownloadState.WAITING -> when {
        progress != null -> stringResource(R.string.downloading_part, (progress * 100).toInt())
        download.wifiOnly -> stringResource(R.string.download_waiting_wifi)
        else -> stringResource(R.string.download_waiting)
    }
}

/**
 * One episode on the Downloads page, the same in both layouts. Its only button takes it off the page, whether or not it has finished.
 * Playing is on the episode's page, and the rest is in the menu that pressing and holding opens.
 */
@Composable
private fun DownloadedRow(
    row: EpisodeWithShow, download: Download, size: Long?, status: EpisodeStatus, onOpen: () -> Unit, onRemove: () -> Unit, modifier: Modifier,
) {
    val episode = row.episode
    val done = episode.played && !status.playing
    val failed = download.state == DownloadState.FAILED || download.state == DownloadState.NO_SPACE
    val sizeLabel = size?.let { Formatter.formatShortFileSize(LocalContext.current, it) }
    val state = if (status.playing || done) stateLabel(episode, status.playing) else null
    val details = downloadLabel(download, status.progress)?.let(::listOf) ?: listOfNotNull(sizeLabel, state)
    Column(modifier.fillMaxWidth().background(if (done) completedColor else MaterialTheme.colorScheme.surface)) {
        Row(Modifier.fillMaxWidth().padding(end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f)
                    .combinedClickable(
                        onLongClickLabel = stringResource(R.string.options_for, episode.title), onLongClick = status.onMenu, onClick = onOpen,
                    )
                    .padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
                Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
            ) {
                Artwork(row.cover(status.episodeCovers), 40.dp, Modifier.completedFade(done), corner = 4.dp)
                Column {
                    Text(
                        episode.title, color = episodeInk(done), style = MaterialTheme.typography.titleSmall,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        (listOf(row.showTitle) + details).joinToString(DOT), Modifier.padding(top = 1.dp),
                        if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            val label = if (download.state == DownloadState.WAITING) R.string.cancel_download else R.string.remove_download
            // Not an IconButton, which would cut the corners off the square.
            Box(Modifier.size(48.dp).clickable(role = Role.Button, onClick = onRemove), Alignment.Center) {
                Box(Modifier.size(36.dp).background(deleteColor, RoundedCornerShape(4.dp)), Alignment.Center) {
                    Icon(painterResource(R.drawable.ic_delete), stringResource(label, episode.title), Modifier.size(22.dp), Color.White)
                }
            }
        }
        EpisodeDivider(done)
    }
}

@Composable
fun MoreMenu(items: @Composable (close: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconAction(R.drawable.ic_more_vert, stringResource(R.string.more_options)) { open = true }
        DropdownMenu(open, onDismissRequest = { open = false }) { items { open = false } }
    }
}

@Composable
fun MenuItem(@DrawableRes icon: Int, label: String, onClick: () -> Unit) = DropdownMenuItem(
    text = { Text(label, style = MaterialTheme.typography.bodyLarge) },
    onClick = onClick,
    leadingIcon = { Icon(painterResource(icon), null) },
)
