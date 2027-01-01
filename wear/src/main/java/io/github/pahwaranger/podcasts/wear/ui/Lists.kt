package io.github.pahwaranger.podcasts.wear.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnItemScope
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnScope
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonColors
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.LocalContentColor
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import io.github.pahwaranger.podcasts.update.UpdateState
import io.github.pahwaranger.podcasts.update.UpdateStep
import io.github.pahwaranger.podcasts.watch.Now
import io.github.pahwaranger.podcasts.watch.Peer
import io.github.pahwaranger.podcasts.watch.WatchEpisode
import io.github.pahwaranger.podcasts.wear.R
import io.github.pahwaranger.podcasts.wear.Saving
import io.github.pahwaranger.podcasts.wear.WatchModel

@Composable
fun HomeScreen(
    model: WatchModel, version: String, saving: Saving?, update: UpdateState, allowUpdates: Boolean, onUpdate: () -> Unit, go: (String) -> Unit,
) {
    val library by model.library.collectAsStateWithLifecycle()
    val now by model.now.collectAsStateWithLifecycle()
    val saved by model.saved.collectAsStateWithLifecycle()
    val peer by model.peer.collectAsStateWithLifecycle()
    val told = library ?: return if (peer == null) Unit else NoPhone()
    if (peer != Peer.NEAR && peer != null && saved.isEmpty()) return NothingSaved()
    val queued = shownQueue(model).size + if (now == null) 0 else 1
    ListScreen {
        heading(R.string.app_name, version)
        now?.let { item(key = "now") { NowRow(model, it) { go(PLAYER) } } }
        update.available?.let {
            item(key = "update") {
                Row(
                    stringResource(R.string.update_available, it),
                    stringResource(
                        when (update.step) {
                            UpdateStep.DOWNLOADING -> R.string.update_downloading
                            UpdateStep.INSTALLING -> R.string.update_installing
                            UpdateStep.INSTALL_FAILED -> R.string.update_failed
                            else -> if (allowUpdates) R.string.update_allow else R.string.update_tap
                        },
                    ),
                    { SymbolOf(R.drawable.ic_watch) }, onClick = onUpdate,
                )
            }
        }
        if (saving != null) item(key = "saving") {
            Row(
                stringResource(R.string.saving_queue), stringResource(R.string.saving_count, saving.done + 1, saving.total),
                { SymbolOf(R.drawable.ic_check) },
            ) { go(SAVING) }
        }
        item(key = "queue") {
            Row(
                stringResource(R.string.queue), pluralStringResource(R.plurals.episodes, queued, queued),
                { SymbolOf(R.drawable.ic_playlist_play) },
            ) { go(QUEUE) }
        }
        // The rest only plays through the phone.
        if (peer == Peer.NEAR) {
            item(key = "new") {
                Row(
                    stringResource(R.string.new_episodes), stringResource(R.string.this_week, told.thisWeek), { SymbolOf(R.drawable.ic_home) },
                ) { go(NEW) }
            }
            item(key = "shows") {
                Row(
                    stringResource(R.string.shows), pluralStringResource(R.plurals.show_count, told.shows.size, told.shows.size),
                    { SymbolOf(R.drawable.ic_podcasts) },
                ) { go(SHOWS) }
            }
        }
    }
}

/** What plays next, without what is in the player. Away from the phone, that is only what is saved. */
@Composable
private fun shownQueue(model: WatchModel): List<WatchEpisode> {
    val library by model.library.collectAsStateWithLifecycle()
    val now by model.now.collectAsStateWithLifecycle()
    val saved by model.saved.collectAsStateWithLifecycle()
    val peer by model.peer.collectAsStateWithLifecycle()
    val here = saved.mapTo(mutableSetOf()) { it.episode.id }
    return library?.queue.orEmpty().filter { it.id != now?.episode?.id && (peer == Peer.NEAR || it.id in here) }
}

@Composable
fun QueueScreen(model: WatchModel, go: (String) -> Unit, onPlay: (Long) -> Unit) {
    val now by model.now.collectAsStateWithLifecycle()
    val peer by model.peer.collectAsStateWithLifecycle()
    val saved by model.saved.collectAsStateWithLifecycle()
    if (peer != Peer.NEAR && peer != null && saved.isEmpty()) return NothingSaved()
    val queue = shownQueue(model)
    ListScreen {
        heading(R.string.queue)
        now?.let { item(key = "now") { NowRow(model, it) { go(PLAYER) } } }
        if (queue.isNotEmpty() && now != null) item(key = "next") {
            Text(
                stringResource(R.string.up_next), Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 2.dp), textAlign = TextAlign.Center,
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary,
            )
        }
        // Without the phone there is nothing to do with an episode but play it.
        items(queue, key = { it.id }) { EpisodeRow(model, it, withAge = false) { if (peer == Peer.NEAR) go(episodeRoute(it.id)) else onPlay(it.id) } }
        if (queue.isEmpty()) item(key = "empty") {
            Note(stringResource(if (now == null) R.string.queue_empty else R.string.queue_empty_body))
        }
    }
}

@Composable
fun NewEpisodesScreen(model: WatchModel, go: (String) -> Unit) {
    val library by model.library.collectAsStateWithLifecycle()
    val now by model.now.collectAsStateWithLifecycle()
    val latest = library?.latest.orEmpty()
    ListScreen {
        heading(R.string.new_episodes)
        items(latest, key = { it.id }) { EpisodeRow(model, it.placed(now), withAge = true) { go(episodeRoute(it.id)) } }
        if (latest.isEmpty()) item(key = "empty") { Note(stringResource(R.string.no_new_episodes)) }
    }
}

@Composable
fun ShowsScreen(model: WatchModel, go: (String) -> Unit) {
    val library by model.library.collectAsStateWithLifecycle()
    ListScreen {
        heading(R.string.shows)
        items(library?.shows.orEmpty(), key = { it.id }) { show ->
            val new = show.newEpisodes
            Row(
                show.title, if (new > 0) stringResource(R.string.new_count, new) else stringResource(R.string.up_to_date),
                { Artwork(model, show.id) }, end = { if (new > 0) Box(Modifier.size(8.dp).background(MaterialTheme.colorScheme.error, CircleShape)) },
            ) { go(showRoute(show.id)) }
        }
    }
}

@Composable
fun ShowScreen(model: WatchModel, showId: Long, go: (String) -> Unit) {
    val library by model.library.collectAsStateWithLifecycle()
    val now by model.now.collectAsStateWithLifecycle()
    var episodes by remember { mutableStateOf<List<WatchEpisode>?>(null) }
    LaunchedEffect(showId) {
        // The new ones are here already, for when the phone doesn't answer.
        episodes = model.episodesOf(showId) ?: library?.latest.orEmpty().filter { it.showId == showId }
    }
    val title = library?.shows?.firstOrNull { it.id == showId }?.title.orEmpty()
    ListScreen {
        item(key = "title") { ListHeader { Text(title, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis) } }
        val list = episodes
        if (list == null) item(key = "loading") { CircularProgressIndicator() }
        else if (list.isEmpty()) item(key = "empty") { Note(stringResource(R.string.no_new_episodes)) }
        else items(list, key = { it.id }) { EpisodeRow(model, it.placed(now), withAge = true) { go(episodeRoute(it.id)) } }
    }
}

@Composable
fun EpisodeScreen(model: WatchModel, id: Long, onPlay: (Long) -> Unit) {
    val library by model.library.collectAsStateWithLifecycle()
    val now by model.now.collectAsStateWithLifecycle()
    val peer by model.peer.collectAsStateWithLifecycle()
    val episode = remember(id, library) { model.episode(id) }?.placed(now) ?: return
    // The phone's answer takes a moment, so the button shows at once what you asked for.
    val inQueue = library?.queue.orEmpty().any { it.id == id }
    var asked by remember(inQueue) { mutableStateOf<Boolean?>(null) }
    val queued = asked ?: inQueue
    ListScreen {
        item(key = "art") { Artwork(model, episode.showId, 36.dp) }
        item(key = "title") {
            Text(
                episode.title, Modifier.fillMaxWidth().padding(horizontal = 20.dp), textAlign = TextAlign.Center,
                style = MaterialTheme.typography.titleMedium, maxLines = 5, overflow = TextOverflow.Ellipsis,
            )
        }
        item(key = "about") { Note(listOf(episode.show, aboutEpisode(episode, withAge = false)).filter { it.isNotEmpty() }.joinToString(" · ")) }
        item(key = "play") {
            Row(stringResource(R.string.play), "", { SymbolOf(R.drawable.ic_play_arrow_filled, MaterialTheme.colorScheme.onPrimary) }, ButtonDefaults.buttonColors()) { onPlay(id) }
        }
        if (peer == Peer.NEAR) item(key = "queue") {
            Row(
                stringResource(if (queued) R.string.in_your_queue else R.string.add_to_queue), "",
                { if (queued) SymbolOf(R.drawable.ic_check_circle_filled, DoneColor) else SymbolOf(R.drawable.ic_playlist_add) },
            ) {
                asked = !queued
                model.setQueued(id, !queued)
            }
        }
    }
}

/** The lists know where you were when you last stopped. The player knows better. */
private fun WatchEpisode.placed(now: Now?) =
    if (now?.episode?.id == id) copy(positionMs = now.positionAt(System.currentTimeMillis()), durationMs = now.durationMs ?: durationMs) else this

/** A list the way Wear OS draws them: rows shrink towards the round edge, and the crown scrolls. */
@Composable
fun ListScreen(content: TransformingLazyColumnScope.() -> Unit) {
    val state = rememberTransformingLazyColumnState()
    ScreenScaffold(state) { padding ->
        TransformingLazyColumn(state = state, contentPadding = padding, horizontalAlignment = Alignment.CenterHorizontally, content = content)
    }
}

/** The [version], if any, goes in small print after the title. */
fun TransformingLazyColumnScope.heading(text: Int, version: String? = null) = item(key = "heading") {
    val spec = rememberTransformationSpec()
    ListHeader(Modifier.fillMaxWidth().transformedHeight(this, spec), transformation = SurfaceTransformation(spec)) {
        Text(stringResource(text), Modifier.alignByBaseline())
        if (version != null) {
            val spoken = stringResource(R.string.version_spoken, version)
            Text(
                stringResource(R.string.version, version),
                Modifier.padding(start = 6.dp).alignByBaseline().semantics { contentDescription = spoken },
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun Note(text: String) = Text(
    text, Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp), textAlign = TextAlign.Center,
    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
)

/** The colours of what is chosen, or in the player. */
@Composable
fun currentColors() = ButtonDefaults.buttonColors(
    containerColor = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
)

@Composable
fun TransformingLazyColumnItemScope.Row(
    title: String, detail: String, icon: @Composable () -> Unit, colors: ButtonColors = ButtonDefaults.filledTonalButtonColors(), lines: Int = 1,
    end: (@Composable () -> Unit)? = null, onClick: () -> Unit,
) {
    val spec = rememberTransformationSpec()
    Button(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
        colors = colors,
        transformation = SurfaceTransformation(spec),
    ) { RowContent(title, detail, icon, lines, end) }
}

@Composable
private fun RowScope.RowContent(title: String, detail: String, icon: @Composable () -> Unit, lines: Int, end: (@Composable () -> Unit)?) {
    Box(Modifier.align(Alignment.CenterVertically)) { icon() }
    Column(Modifier.weight(1f).align(Alignment.CenterVertically).padding(start = 10.dp)) {
        Text(title, style = MaterialTheme.typography.labelMedium, maxLines = lines, overflow = TextOverflow.Ellipsis)
        if (detail.isNotEmpty()) {
            Text(
                detail, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = LocalContentColor.current.copy(alpha = 0.8f),
            )
        }
    }
    if (end != null) Box(Modifier.align(Alignment.CenterVertically).padding(start = 6.dp)) { end() }
}

@Composable
private fun TransformingLazyColumnItemScope.NowRow(model: WatchModel, now: Now, onClick: () -> Unit) {
    val position by positionOf(now)
    Row(
        now.episode.title, LocalResources.current.lengthOf(now.durationMs, position).orEmpty(),
        { Artwork(model, now.episode.showId) }, currentColors(), lines = 2, onClick = onClick,
    )
}

@Composable
private fun TransformingLazyColumnItemScope.EpisodeRow(model: WatchModel, episode: WatchEpisode, withAge: Boolean, onClick: () -> Unit) =
    Row(episode.title, aboutEpisode(episode, withAge), { Artwork(model, episode.showId) }, lines = 2, onClick = onClick)

@Composable
fun SymbolOf(icon: Int, color: Color = MaterialTheme.colorScheme.primary, size: Dp = 24.dp) = Icon(painterResource(icon), null, Modifier.size(size), color)

/** A show's picture, as the phone sent it. */
@Composable
fun Artwork(model: WatchModel, showId: Long, size: Dp = 32.dp) {
    val picture by produceState<ImageBitmap?>(null, showId) {
        // They are so small that this takes no time.
        model.picture(showId).collect { bytes -> value = bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() } }
    }
    val shape = RoundedCornerShape(7.dp)
    val frame = Modifier.size(size).clip(shape).border(0.5.dp, Color.White.copy(alpha = 0.45f), shape)
    picture?.let { Image(it, null, frame) } ?: Box(frame.background(MaterialTheme.colorScheme.surfaceContainerHigh))
}
