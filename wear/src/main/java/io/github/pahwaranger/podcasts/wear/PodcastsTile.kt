package io.github.pahwaranger.podcasts.wear

import androidx.wear.protolayout.ActionBuilders.AndroidActivity
import androidx.wear.protolayout.ActionBuilders.AndroidStringExtra
import androidx.wear.protolayout.ActionBuilders.LaunchAction
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.LayoutElementBuilders.Box
import androidx.wear.protolayout.LayoutElementBuilders.Column
import androidx.wear.protolayout.LayoutElementBuilders.LayoutElement
import androidx.wear.protolayout.LayoutElementBuilders.Row
import androidx.wear.protolayout.LayoutElementBuilders.Spacer
import androidx.wear.protolayout.ModifiersBuilders.Clickable
import androidx.wear.protolayout.ModifiersBuilders.Padding
import androidx.wear.protolayout.TimelineBuilders.Timeline
import androidx.wear.protolayout.layout.androidImageResource
import androidx.wear.protolayout.layout.imageResource
import androidx.wear.protolayout.material3.ButtonDefaults.filledTonalButtonColors
import androidx.wear.protolayout.material3.ColorScheme
import androidx.wear.protolayout.material3.MaterialScope
import androidx.wear.protolayout.material3.Typography
import androidx.wear.protolayout.material3.card
import androidx.wear.protolayout.material3.icon
import androidx.wear.protolayout.material3.primaryLayout
import androidx.wear.protolayout.material3.text
import androidx.wear.protolayout.material3.textEdgeButton
import androidx.wear.protolayout.modifiers.LayoutModifier
import androidx.wear.protolayout.modifiers.background
import androidx.wear.protolayout.modifiers.clip
import androidx.wear.protolayout.modifiers.toProtoLayoutModifiers
import androidx.wear.protolayout.types.argb
import androidx.wear.protolayout.types.layoutString
import androidx.wear.tiles.Material3TileService
import androidx.wear.tiles.RequestBuilders.TileRequest
import androidx.wear.tiles.TileBuilders.Tile
import io.github.pahwaranger.podcasts.watch.Library
import io.github.pahwaranger.podcasts.watch.Now
import io.github.pahwaranger.podcasts.wear.ui.QUEUE
import io.github.pahwaranger.podcasts.wear.ui.lengthOf
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** What the tile says. It is drawn again when this changes. */
data class TileContent(val title: String?, val playing: Boolean, val durationMs: Long?, val positionMs: Long, val queued: Int)

/** What the queue screen lists: the episode in the player, which leaves it when it is finished, and the ones that come next. */
fun queueCount(now: Now?, library: Library?) = library?.queue.orEmpty().map { it.id }.plus(listOfNotNull(now?.episode?.id)).distinct().size

/** As on the phone's Queue tab. The phone only tells of the start of a long queue. */
fun shortCount(count: Int) = if (count > 99) "99+" else "$count"

/** Times are cut to the minute, because that is all that shows. */
fun tileOf(now: Now?, library: Library?, time: Long) = TileContent(
    now?.episode?.title, now?.playing == true, now?.durationMs,
    now?.positionAt(time)?.let { it - it % 60_000 } ?: 0, queueCount(now, library),
)

/** One swipe from the watch face: go on with your podcast, or pick something from the queue. */
class PodcastsTile : Material3TileService(allowDynamicTheme = false, defaultColorScheme = TileColors) {
    override suspend fun MaterialScope.tileResponse(requestParams: TileRequest): Tile {
        val model = (application as WatchApp).model
        // The app may only just have started.
        val now = withTimeoutOrNull(2_000) { model.now.filterNotNull().first() }
        val content = tileOf(now, model.library.value, System.currentTimeMillis())
        return Tile.Builder().setTileTimeline(Timeline.fromLayoutElement(layoutOf(content)))
            // The time left moves on by itself while it plays.
            .setFreshnessIntervalMillis(if (content.playing) 60_000 else 0).build()
    }
}

fun MaterialScope.layoutOf(content: TileContent): LayoutElement = primaryLayout(
    titleSlot = { text(context.getString(R.string.app_name).layoutString) },
    mainSlot = {
        card(
            onClick = open(MainActivity.PLAY), width = expand(), height = expand(),
            modifier = LayoutModifier.background(colorScheme.primaryContainer).clip(shapes.extraLarge),
            contentPadding = Padding.Builder().setStart(dp(18f)).setEnd(dp(14f)).setTop(dp(4f)).setBottom(dp(4f)).build(),
        ) { episode(content) }
    },
    bottomSlot = {
        textEdgeButton(onClick = open(QUEUE), colors = filledTonalButtonColors()) {
            text(context.getString(R.string.tile_queue, shortCount(content.queued)).layoutString)
        }
    },
)

/** The title and what is left of it, beside a round button. Tapping anywhere on it plays, or opens the player if it plays already. */
private fun MaterialScope.episode(content: TileContent): LayoutElement {
    val left = context.resources.lengthOf(content.durationMs, content.positionMs).orEmpty()
    val words = Column.Builder().setWidth(expand()).setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_START)
        .addContent(
            text(
                (content.title ?: context.getString(R.string.queue_empty)).layoutString, color = colorScheme.onPrimaryContainer,
                typography = Typography.TITLE_SMALL, maxLines = 3, alignment = LayoutElementBuilders.TEXT_ALIGN_START,
            ),
        )
        .addContent(text(left.layoutString, color = colorScheme.onPrimaryContainer, typography = Typography.BODY_SMALL)).build()
    if (content.title == null) return words
    val button = Box.Builder().setWidth(dp(BUTTON)).setHeight(dp(BUTTON))
        .setModifiers(LayoutModifier.background(colorScheme.primary).clip(shapes.full).toProtoLayoutModifiers())
        .addContent(
            icon(
                imageResource(androidImageResource(if (content.playing) R.drawable.ic_podcasts else R.drawable.ic_play_arrow_filled)),
                width = dp(28f), height = dp(28f), tintColor = colorScheme.onPrimary,
            ),
        ).build()
    return Row.Builder().setWidth(expand()).setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
        .addContent(words).addContent(Spacer.Builder().setWidth(dp(8f)).build()).addContent(button).build()
}

private const val BUTTON = 48f

private fun MaterialScope.open(what: String): Clickable = Clickable.Builder().setId(what).setOnClick(
    LaunchAction.Builder().setAndroidActivity(
        AndroidActivity.Builder().setPackageName(context.packageName).setClassName(MainActivity::class.java.name)
            .addKeyToExtraMapping(MainActivity.OPEN, AndroidStringExtra.Builder().setValue(what).build()).build(),
    ).build(),
).build()

/** The app's own colours, instead of the watch face's. */
val TileColors = ColorScheme(
    primary = 0xFF88CFFC.toInt().argb, onPrimary = 0xFF00344B.toInt().argb,
    primaryContainer = 0xFF004C6C.toInt().argb, onPrimaryContainer = 0xFFC7E7FF.toInt().argb,
    secondaryContainer = 0xFF364954.toInt().argb, onSecondaryContainer = 0xFFD3E5F2.toInt().argb,
    surfaceContainer = 0xFF364954.toInt().argb, onSurface = 0xFFE1E2E5.toInt().argb,
)
