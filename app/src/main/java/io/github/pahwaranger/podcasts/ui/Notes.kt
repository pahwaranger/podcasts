package io.github.pahwaranger.podcasts.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.ParagraphStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import io.github.pahwaranger.podcasts.feed.HEADING
import io.github.pahwaranger.podcasts.feed.ITEM_CONTINUES
import io.github.pahwaranger.podcasts.feed.NUMBERED_ITEM
import io.github.pahwaranger.podcasts.feed.PARAGRAPH_GAP
import io.github.pahwaranger.podcasts.feed.notesHtml
import io.github.pahwaranger.podcasts.feed.timestampsIn

/** Show notes with their paragraphs, headings, lists and links. Their timestamps call [onPlayFrom]. */
@Composable
internal fun Notes(notes: String, lengthMs: Long?, onPlayFrom: (Long) -> Unit) {
    val playFrom by rememberUpdatedState(onPlayFrom)
    val context = LocalContext.current
    val link = MaterialTheme.colorScheme.primary
    val style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 20.sp)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val text = remember(notes, lengthMs, link, style, density) {
        AnnotatedString.fromHtml(notesHtml(notes), TextLinkStyles(SpanStyle(color = link))) { clicked ->
            val uri = (clicked as? LinkAnnotation.Url)?.url?.toUri()
            // Notes are written by strangers, so they may only open web pages and mail.
            if (uri?.scheme?.lowercase() in setOf("http", "https", "mailto")) {
                context.openLink(uri!!)
            }
        }.laidOut { number -> measurer.measure(number, style).size.width / with(density) { style.fontSize.toPx() } }
            .withTimestamps(lengthMs, TextLinkStyles(SpanStyle(color = link))) { playFrom(it) }
    }
    SelectionContainer { Text(text, Modifier.padding(top = 14.dp), style = style) }
}

internal fun Context.openLink(uri: Uri) {
    try {
        startActivity(Intent(Intent.ACTION_VIEW, uri))
    } catch (_: ActivityNotFoundException) {
        // Nothing on this phone opens such links.
    }
}

/** Makes timestamps tappable, except where the author already put a link. */
private fun AnnotatedString.withTimestamps(lengthMs: Long?, styles: TextLinkStyles, onTap: (Long) -> Unit): AnnotatedString {
    val source = this
    return buildAnnotatedString {
        append(source)
        timestampsIn(source.text, lengthMs).forEach { (range, ms) ->
            val end = range.last + 1
            if (!source.hasLinkAnnotations(range.first, end)) {
                addLink(LinkAnnotation.Clickable("timestamp", styles) { onTap(ms) }, range.first, end)
            }
        }
    }
}

private val gapStyle = ParagraphStyle(
    lineHeight = 10.sp, lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
)
private val headingStyle = ParagraphStyle(lineHeight = 21.sp)

/** The room to the left of a list's numbers, in em. Bullets have about the same. */
private const val LIST_MARGIN = 0.5f

/**
 * Lays out the lines that [notesHtml] marked, and puts the same small gap around bulleted lists as between paragraphs.
 * The text of numbered items lines up after the widest number. [width] measures a number, in em.
 */
private fun AnnotatedString.laidOut(width: (String) -> Float): AnnotatedString {
    val source = this
    val lines = buildList {
        var start = 0
        source.text.split('\n').forEach { add(TextRange(start, start + it.length)); start += it.length + 1 }
    }
    fun mark(line: TextRange) = if (line.collapsed) null else source.text[line.start]
    fun number(line: TextRange) = source.text.substring(line.start + 1, line.end).substringBefore(NUMBERED_ITEM)
    // Android ends no line between bullets, so a whole list is one line here.
    fun isBullets(line: TextRange) = source.paragraphStyles.any { it.start < line.end && it.end > line.start }
    val indent = LIST_MARGIN + (lines.filter { mark(it) == NUMBERED_ITEM }.maxOfOrNull { width(number(it)) } ?: 0f)

    return buildAnnotatedString {
        var plain: TextRange? = null
        // Styled lines are paragraphs of their own, so the line break on either side of them is left out.
        fun endPlain() {
            plain?.let { append(source.subSequence(it)) }
            plain = null
        }
        fun addGap() {
            endPlain()
            withStyle(gapStyle) { withStyle(SpanStyle(fontSize = 1.sp)) { append(" ") } }
        }
        lines.forEachIndexed { i, line ->
            val above = lines.getOrNull(i - 1)?.takeUnless { it.collapsed }
            if (above != null && !line.collapsed && mark(above) != HEADING && isBullets(above) != isBullets(line)) addGap()
            when (mark(line)) {
                PARAGRAPH_GAP -> addGap()
                HEADING -> {
                    endPlain()
                    withStyle(headingStyle) {
                        withStyle(SpanStyle(fontSize = 17.sp)) { append(source.subSequence(line.start + 1, line.end)) }
                    }
                }
                NUMBERED_ITEM -> {
                    endPlain()
                    val number = number(line)
                    withStyle(ParagraphStyle(textIndent = TextIndent((indent - width(number)).em, indent.em))) {
                        append(number)
                        append(source.subSequence(line.start + number.length + 2, line.end))
                    }
                }
                ITEM_CONTINUES -> {
                    endPlain()
                    withStyle(ParagraphStyle(textIndent = TextIndent(indent.em, indent.em))) {
                        append(source.subSequence(line.start + 1, line.end))
                    }
                }
                else -> plain = TextRange(plain?.start ?: line.start, line.end)
            }
        }
        endPlain()
    }
}
