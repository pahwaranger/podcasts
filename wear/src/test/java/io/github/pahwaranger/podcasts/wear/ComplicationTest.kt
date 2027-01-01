package io.github.pahwaranger.podcasts.wear

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.wear.protolayout.expression.DynamicBuilders.DynamicFloat
import androidx.wear.protolayout.expression.pipeline.DynamicTypeBindingRequest
import androidx.wear.protolayout.expression.pipeline.DynamicTypeEvaluator
import androidx.wear.protolayout.expression.pipeline.DynamicTypeValueReceiver
import androidx.wear.watchface.complications.data.ComplicationText
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.LongTextComplicationData
import androidx.wear.watchface.complications.data.RangedValueComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import io.github.pahwaranger.podcasts.watch.Library
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

@RunWith(AndroidJUnit4::class)
class ComplicationTest {
    private val app = ApplicationProvider.getApplicationContext<TestWatchApp>()
    private val start = 1_000_000_000L
    private val now = sampleNow.copy(asOf = start, positionMs = 10 * MINUTE, durationMs = 40 * MINUTE)
    private val quiet = sampleLibrary.copy(latest = emptyList())

    @Test fun `counts what is in the player with the queue, and only once`() {
        assertEquals(3, complicationOf(now, sampleLibrary, false, start).queued)
        assertEquals(3, complicationOf(now.copy(playing = false), sampleLibrary, false, start).queued)
        assertEquals(3, complicationOf(now, sampleLibrary.copy(queue = listOf(keeper, bread, moons)), false, start).queued)
        assertEquals(1, complicationOf(now, sampleLibrary.copy(queue = emptyList()), false, start).queued)
        assertEquals(2, complicationOf(null, sampleLibrary, false, start).queued)
        assertEquals(0, complicationOf(null, null, false, start).queued)
    }

    @Test fun `progress only while it plays`() {
        assertEquals(Progress(12 * MINUTE, 40 * MINUTE, 1f, start + 2 * MINUTE), complicationOf(now, quiet, false, start + 2 * MINUTE).progress)
        assertNull(complicationOf(now.copy(playing = false), quiet, false, start).progress)
        assertNull(complicationOf(now.copy(durationMs = null), quiet, false, start).progress)
    }

    @Test fun `dot for the inbox or a new version`() {
        assertFalse(complicationOf(now, quiet, false, start).news)
        assertTrue(complicationOf(now, sampleLibrary, false, start).news)
        assertTrue(complicationOf(now, quiet, true, start).news)
        assertFalse(complicationOf(null, null, false, start).news)
    }

    @Test fun `asks for nothing while it just plays on`() {
        val fast = now.copy(speed = 1.5f)
        val first = complicationOf(fast, quiet, false, start)
        assertTrue(first.goesOnAs(complicationOf(fast, quiet, false, start + 15 * MINUTE)))
        assertFalse(first.goesOnAs(complicationOf(fast.copy(positionMs = 12 * MINUTE), quiet, false, start)))
        assertFalse(first.goesOnAs(complicationOf(fast.copy(playing = false), quiet, false, start)))
        assertFalse(first.goesOnAs(complicationOf(fast, sampleLibrary, false, start)))
        assertFalse(first.goesOnAs(complicationOf(fast, quiet.copy(queue = listOf(bread)), false, start)))
    }

    @Test fun `the watch face moves the progress on`() {
        fun after(minutes: Long, speed: Float = 1f): Float {
            val time = System.currentTimeMillis()
            return valueOf(movingFrom(Progress(10 * MINUTE, 40 * MINUTE, speed, time - minutes * MINUTE)))
        }
        assertEquals(0.25f, after(0), 0.01f)
        assertEquals(0.5f, after(10), 0.01f)
        assertEquals(0.75f, after(10, speed = 2f), 0.01f)
        assertEquals(1f, after(60), 0f)
    }

    private fun valueOf(value: DynamicFloat): Float {
        var result: Float? = null
        val receiver = object : DynamicTypeValueReceiver<Float> {
            override fun onData(newData: Float) { result = newData }
            override fun onInvalidated() = Unit
        }
        val bound = DynamicTypeEvaluator(DynamicTypeEvaluator.Config.Builder().build())
            .bind(DynamicTypeBindingRequest.forDynamicFloat(value, { it.run() }, receiver))
        bound.startEvaluation()
        shadowOf(Looper.getMainLooper()).idle()
        bound.close()
        return result!!
    }

    @Test fun `what each space gets`() {
        val content = complicationOf(now, sampleLibrary, false, start)
        val ring = dataOf(app, ComplicationType.RANGED_VALUE, content, moving = false) as RangedValueComplicationData
        assertEquals(0.25f, ring.value, 0f)
        assertEquals("3", ring.text.say())
        assertEquals("Podcasts, ${keeper.title}, 3 in queue, something new", ring.contentDescription.say())
        assertNotNull((dataOf(app, ComplicationType.RANGED_VALUE, content, moving = true) as RangedValueComplicationData).dynamicValue)

        val wide = dataOf(app, ComplicationType.LONG_TEXT, content) as LongTextComplicationData
        assertEquals(keeper.title, wide.text.say())
        assertEquals("3 in queue", wide.title.say())
        assertEquals("3", (dataOf(app, ComplicationType.SHORT_TEXT, content) as ShortTextComplicationData).text.say())
        assertNotNull(dataOf(app, ComplicationType.MONOCHROMATIC_IMAGE, content))
        assertNull(dataOf(app, ComplicationType.SMALL_IMAGE, content))
    }

    @Test fun `the tile counts only what comes after the episode it shows`() {
        assertEquals(2, tileOf(now, sampleLibrary, start).queued)
        assertEquals(2, tileOf(now, sampleLibrary.copy(queue = listOf(keeper, bread, moons)), start).queued)
        assertEquals(2, tileOf(null, sampleLibrary, start).queued)
    }

    @Test fun `a long queue fits`() {
        assertEquals("99", shortCount(99))
        assertEquals("99+", shortCount(100))
    }

    @Test fun `empty queue leaves the icon`() {
        val content = complicationOf(null, Library(), false, start)
        val ring = dataOf(app, ComplicationType.RANGED_VALUE, content) as RangedValueComplicationData
        assertNull(ring.text)
        assertNotNull(ring.monochromaticImage)
        assertEquals(0f, ring.value, 0f)
        assertEquals("Your queue is empty", (dataOf(app, ComplicationType.LONG_TEXT, content) as LongTextComplicationData).text.say())
    }

    private fun ComplicationText?.say() = this?.getTextAt(app.resources, Instant.EPOCH)?.toString()

    private companion object {
        const val MINUTE = 60_000L
    }
}
