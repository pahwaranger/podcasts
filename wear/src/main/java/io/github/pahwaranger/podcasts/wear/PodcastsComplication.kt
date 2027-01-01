package io.github.pahwaranger.podcasts.wear

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.wear.protolayout.expression.DynamicBuilders.DynamicFloat
import androidx.wear.protolayout.expression.DynamicBuilders.DynamicInstant
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.LongTextComplicationData
import androidx.wear.watchface.complications.data.MonochromaticImage
import androidx.wear.watchface.complications.data.MonochromaticImageComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.RangedValueComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService
import io.github.pahwaranger.podcasts.watch.Library
import io.github.pahwaranger.podcasts.watch.Now
import java.time.Instant
import kotlin.math.abs
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** How far an episode was at [at], while it plays. */
data class Progress(val positionMs: Long, val durationMs: Long, val speed: Float, val at: Long) {
    /** When it would have started to be where it is now. This only changes if you skip or stop. */
    private val startedAt get() = at - (positionMs / speed).toLong()

    fun goesOnAs(other: Progress) =
        durationMs == other.durationMs && speed == other.speed && abs(startedAt - other.startedAt) < 30_000
}

/** What the watch face says. [progress] is null unless something plays. [news] is a full inbox or a new version of the app. */
data class ComplicationContent(val queued: Int, val title: String?, val progress: Progress?, val news: Boolean) {
    /** Whether a watch face that shows this would show [other] by itself. */
    fun goesOnAs(other: ComplicationContent): Boolean {
        val same = if (progress == null || other.progress == null) progress == other.progress else progress.goesOnAs(other.progress)
        return same && copy(progress = null) == other.copy(progress = null)
    }
}

/**
 * What the queue screen lists: the episode in the player, which leaves it when it is finished, and the ones that come next.
 * The watch face, the tile and the home screen all show this number, as the phone's Queue tab does.
 */
fun queueCount(now: Now?, library: Library?) = library?.queue.orEmpty().map { it.id }.plus(listOfNotNull(now?.episode?.id)).distinct().size

fun complicationOf(now: Now?, library: Library?, update: Boolean, time: Long) = ComplicationContent(
    queued = queueCount(now, library),
    title = now?.episode?.title,
    progress = now?.takeIf { it.playing && it.speed > 0 }?.durationMs?.takeIf { it > 0 }?.let { Progress(now.positionAt(time), it, now.speed, time) },
    news = update || library?.latest.orEmpty().isNotEmpty(),
)

/** Podcasts on the watch face: how long the queue is, how far the episode is that plays, and a dot for something new. */
class PodcastsComplication : SuspendingComplicationDataSourceService() {
    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        val app = application as WatchApp
        // The app may only just have started.
        withTimeoutOrNull(2_000) {
            app.model.library.filterNotNull().first()
            app.model.now.filterNotNull().first()
        }
        val content = complicationOf(app.model.now.value, app.model.library.value, app.updates.value.available != null, System.currentTimeMillis())
        return dataOf(this, request.complicationType, content)
    }

    override fun getPreviewData(type: ComplicationType): ComplicationData? = dataOf(
        this, type, ComplicationContent(4, getString(R.string.complication_preview), Progress(22, 100, 1f, 0), news = false), moving = false,
    )
}

/** With [moving], the watch face moves the progress on by itself. Wear OS 3 can't, so there it moves when something changes. */
fun dataOf(
    context: Context, type: ComplicationType, content: ComplicationContent, moving: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU,
): ComplicationData? {
    fun words(text: String) = PlainComplicationText.Builder(text).build()
    val queue = context.getString(R.string.complication_queue, shortCount(content.queued))
    val spoken = words(
        listOfNotNull(
            context.getString(R.string.app_name), content.title?.takeIf { content.progress != null }, queue,
            context.getString(R.string.complication_news).takeIf { content.news },
        ).joinToString(),
    )
    val icon = MonochromaticImage.Builder(
        Icon.createWithResource(context, if (content.news) R.drawable.ic_complication_dot else R.drawable.ic_complication),
    ).build()
    val count = words(shortCount(content.queued))
    val tap = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java).putExtra(MainActivity.OPEN, MainActivity.START),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    return when (type) {
        ComplicationType.RANGED_VALUE -> {
            val progress = content.progress
            val reached = progress?.run { (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) } ?: 0f
            val data = if (moving && progress != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                RangedValueComplicationData.Builder(movingFrom(progress), reached, 0f, 1f, spoken)
            } else {
                RangedValueComplicationData.Builder(reached, 0f, 1f, spoken)
            }
            // An empty queue leaves only the icon.
            data.setMonochromaticImage(icon).setText(count.takeIf { content.queued > 0 }).setTapAction(tap).build()
        }
        ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(count, spoken).setMonochromaticImage(icon).setTapAction(tap).build()
        ComplicationType.LONG_TEXT -> {
            val text = content.title ?: if (content.queued > 0) queue else context.getString(R.string.queue_empty)
            LongTextComplicationData.Builder(words(text), spoken).setTitle(words(queue).takeIf { content.title != null })
                .setMonochromaticImage(icon).setTapAction(tap).build()
        }
        ComplicationType.MONOCHROMATIC_IMAGE -> MonochromaticImageComplicationData.Builder(icon, spoken).setTapAction(tap).build()
        else -> null
    }
}

/** From 0 to 1, worked out by the watch face from the time. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
fun movingFrom(progress: Progress): DynamicFloat {
    val seconds = DynamicInstant.withSecondsPrecision(Instant.ofEpochMilli(progress.at))
        .durationUntil(DynamicInstant.platformTimeWithSecondsPrecision()).toIntSeconds().asFloat()
    val reached = seconds.times(progress.speed * 1_000 / progress.durationMs).plus(progress.positionMs.toFloat() / progress.durationMs)
    return DynamicFloat.onCondition(reached.lt(1f)).use(reached).elseUse(1f)
}
