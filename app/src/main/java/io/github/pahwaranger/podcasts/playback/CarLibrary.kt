package io.github.pahwaranger.podcasts.playback

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.annotation.DrawableRes
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaConstants
import io.github.pahwaranger.podcasts.R
import io.github.pahwaranger.podcasts.data.DownloadState
import io.github.pahwaranger.podcasts.data.Episode
import io.github.pahwaranger.podcasts.data.EpisodeWithShow
import io.github.pahwaranger.podcasts.data.PodcastDao
import io.github.pahwaranger.podcasts.data.Show
import io.github.pahwaranger.podcasts.ui.WEEK
import io.github.pahwaranger.podcasts.ui.ageText
import io.github.pahwaranger.podcasts.ui.lengthText
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/** What Android Auto lists. It draws the screens itself, from the names, pictures and marks given here. */
@OptIn(UnstableApi::class)
class CarLibrary(
    private val context: Context,
    private val dao: PodcastDao,
    private val playing: Flow<Long?>,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val text = context.resources

    val root: MediaItem = folder(ROOT, text.getString(R.string.app_name))

    /** At most four, which is all a car shows. */
    private val tabs = listOf(
        tab(HOME, R.string.home, R.drawable.ic_home),
        tab(QUEUE, R.string.queue, R.drawable.ic_playlist_play),
        tab(SHOWS, R.string.shows, R.drawable.ic_podcasts, grid = true),
        tab(DOWNLOADS, R.string.downloads, R.drawable.ic_arrow_circle_down),
    )

    private val downloaded = dao.downloads()
        .map { rows -> rows.filter { it.download.state == DownloadState.DONE }.mapTo(mutableSetOf()) { it.download.episodeId } }
        .distinctUntilChanged()

    /** What is listed under [parent], or null if there is no such list. */
    fun children(parent: String): Flow<List<MediaItem>>? = when (parent) {
        ROOT -> flowOf(tabs)
        HOME -> home()
        QUEUE -> queue()
        SHOWS -> shows()
        DOWNLOADS -> downloads()
        else -> showId(parent)?.let(::episodesOf)
    }

    /** One list or episode by its id. */
    fun item(id: String): Flow<MediaItem?> {
        if (id == ROOT) return flowOf(root)
        tabs.firstOrNull { it.mediaId == id }?.let { return flowOf(it) }
        showId(id)?.let { show -> return dao.show(show).map { it?.let { found -> show(found, 0) } } }
        val episode = id.toLongOrNull() ?: return flowOf(null)
        return combine(dao.episode(episode), downloaded) { row, stored -> row?.let { row(it, null, stored) } }
    }

    private fun home() = combine(dao.shows(), dao.history(0), dao.newEpisodes(), downloaded) { shows, history, new, stored ->
        val started = history.filter { !it.episode.played && it.episode.positionMs > 0 }.take(STARTED)
        val ids = started.mapTo(mutableSetOf()) { it.episode.id }
        val rest = new.filter { it.episode.id !in ids }.take(LISTED)
        when {
            started.isNotEmpty() || rest.isNotEmpty() ->
                started.map { row(it, R.string.continue_listening, stored) } + rest.map { row(it, R.string.new_episodes, stored) }
            shows.isEmpty() -> listOf(noShows())
            else -> listOf(message(R.string.caught_up_title, R.string.caught_up_body))
        }
    }

    @kotlin.OptIn(ExperimentalCoroutinesApi::class)
    private fun queue(): Flow<List<MediaItem>> {
        val current = playing.distinctUntilChanged().flatMapLatest { if (it == null) dao.lastPlayed() else dao.episode(it) }
        return combine(current, dao.queue(), downloaded) { first, queue, stored ->
            listOfNotNull(first).map { row(it, R.string.now_playing, stored) } +
                queue.filter { it.episode.id != first?.episode?.id }.take(LISTED).map { row(it, R.string.up_next, stored) }
        }
    }

    private fun shows() = combine(dao.shows(), dao.newEpisodes()) { shows, episodes ->
        val new = episodes.filter { it.episode.lastPlayedAt == null && now() - it.episode.publishedAt < WEEK }
            .groupingBy { it.episode.showId }.eachCount()
        if (shows.isEmpty()) listOf(noShows()) else shows.map { show(it, new[it.id] ?: 0) }
    }

    private fun downloads() = dao.downloads().map { rows ->
        val done = rows.filter { it.download.state == DownloadState.DONE }
        val ids = done.mapTo(mutableSetOf()) { it.download.episodeId }
        if (done.isEmpty()) listOf(message(R.string.downloads_empty_title, R.string.downloads_empty_body))
        else done.take(LISTED).map { row(it.row, R.string.on_your_phone, ids) }
    }

    private fun episodesOf(showId: Long) = combine(dao.catalogue(showId), downloaded) { episodes, stored ->
        if (episodes.isEmpty()) listOf(message(R.string.no_episodes, null))
        else episodes.take(LISTED).map { episode(it, text.ageText(it.publishedAt, now()), R.string.episodes_heading, stored) }
    }

    private fun row(row: EpisodeWithShow, group: Int?, downloaded: Set<Long>) = episode(row.episode, row.showTitle, group, downloaded)

    private fun episode(episode: Episode, about: String?, group: Int?, downloaded: Set<Long>): MediaItem {
        val length = episode.durationMs?.takeIf { it > 0 }
        val time = when {
            length == null -> null
            episode.positionMs > 0 && !episode.played ->
                text.getString(R.string.time_left, text.lengthText((length - episode.positionMs).coerceAtLeast(0)))
            else -> text.lengthText(length)
        }
        val marks = Bundle().apply {
            if (group != null) putString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE, text.getString(group))
            putInt(
                MediaConstants.EXTRAS_KEY_COMPLETION_STATUS,
                when {
                    episode.played -> MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_FULLY_PLAYED
                    episode.positionMs > 0 -> MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_PARTIALLY_PLAYED
                    else -> MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_NOT_PLAYED
                },
            )
            if (length != null && episode.positionMs > 0 && !episode.played) putDouble(
                MediaConstants.EXTRAS_KEY_COMPLETION_PERCENTAGE, (episode.positionMs.toDouble() / length).coerceIn(0.0, 1.0),
            )
            if (episode.id in downloaded) {
                putLong(MediaConstants.EXTRAS_KEY_DOWNLOAD_STATUS, MediaConstants.EXTRAS_VALUE_STATUS_DOWNLOADED)
            }
        }
        return item(
            episode.id.toString(), episode.title, listOfNotNull(about, time).joinToString(" • "),
            playable = true, type = MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE,
            picture = ShowArt.uri(context, episode.showId), extras = marks,
        )
    }

    private fun show(show: Show, new: Int) = item(
        SHOW + show.id, show.title,
        if (new > 0) text.getQuantityString(R.plurals.new_count, new, new) else text.getString(R.string.up_to_date),
        browsable = true, type = MediaMetadata.MEDIA_TYPE_PODCAST, picture = ShowArt.uri(context, show.id),
    )

    private fun noShows() = message(R.string.car_empty_title, R.string.car_empty_body)

    /** Words in place of a list. Tapping it does nothing. */
    private fun message(title: Int, body: Int?) =
        item("message", text.getString(title), body?.let(text::getString), type = MediaMetadata.MEDIA_TYPE_MIXED)

    private fun folder(id: String, title: String, picture: Uri? = null, extras: Bundle? = null) =
        item(id, title, null, browsable = true, type = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED, picture = picture, extras = extras)

    private fun tab(id: String, title: Int, @DrawableRes icon: Int, grid: Boolean = false) = folder(
        id, text.getString(title),
        Uri.Builder().scheme(ContentResolver.SCHEME_ANDROID_RESOURCE).authority(context.packageName)
            .appendPath(text.getResourceTypeName(icon)).appendPath(text.getResourceEntryName(icon)).build(),
        Bundle().apply {
            putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE, MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM)
            putInt(
                MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE,
                if (grid) MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM
                else MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM,
            )
        },
    )

    private fun item(
        id: String, title: String, subtitle: String?, type: Int, playable: Boolean = false, browsable: Boolean = false,
        picture: Uri? = null, extras: Bundle? = null,
    ) = MediaItem.Builder().setMediaId(id).setMediaMetadata(
        MediaMetadata.Builder().setTitle(title).setDisplayTitle(title).setSubtitle(subtitle).setArtworkUri(picture)
            .setIsPlayable(playable).setIsBrowsable(browsable).setMediaType(type).setExtras(extras).build(),
    ).build()

    companion object {
        const val ROOT = "root"
        const val HOME = "home"
        const val QUEUE = "queue"
        const val SHOWS = "shows"
        const val DOWNLOADS = "downloads"
        private const val SHOW = "show/"

        /** More than anyone looks through in a car. */
        private const val LISTED = 100
        private const val STARTED = 10

        private fun showId(id: String) = if (id.startsWith(SHOW)) id.removePrefix(SHOW).toLongOrNull() else null

        /** What has to change for a car to load a list again. Your place in an episode changes all the time, and doesn't count. */
        fun outline(items: List<MediaItem>): List<Any?> = items.map {
            val marks = it.mediaMetadata.extras
            listOf(
                it.mediaId, it.mediaMetadata.title,
                marks?.getString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE),
                marks?.getInt(MediaConstants.EXTRAS_KEY_COMPLETION_STATUS),
                marks?.containsKey(MediaConstants.EXTRAS_KEY_DOWNLOAD_STATUS),
                if (it.mediaMetadata.isBrowsable == true) it.mediaMetadata.subtitle else null,
            )
        }
    }
}
