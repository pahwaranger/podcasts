package io.github.pahwaranger.podcasts.feed

import java.time.DateTimeException
import java.time.OffsetDateTime
import java.time.LocalDateTime
import java.time.ZoneOffset

private val date = Regex("""(\d{1,2})\s+([A-Za-z]{3})[a-z]*\s+(\d{2,4})\s+(\d{1,2}):(\d{2})(?::(\d{2}))?\s*([+-]\d{2}:?\d{2}|[A-Za-z]+)?""")
private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
private val zones = mapOf(
    "EST" to "-05:00", "EDT" to "-04:00", "CST" to "-06:00", "CDT" to "-05:00",
    "MST" to "-07:00", "MDT" to "-06:00", "PST" to "-08:00", "PDT" to "-07:00",
)

/** Reads the date styles real feeds use, in epoch milliseconds. Returns null when it can't. */
fun parseFeedDate(text: String): Long? {
    val match = date.find(text)
    return try {
        if (match == null) return OffsetDateTime.parse(text.trim()).toInstant().toEpochMilli()
        val (day, month, year, hour, minute, second, zone) = match.destructured
        val monthNumber = months.indexOf(month.lowercase()) + 1
        val fullYear = year.toInt().let { if (it < 100) it + 2000 else it }
        val offset = when {
            zone.startsWith("+") || zone.startsWith("-") -> ZoneOffset.of(zone)
            else -> ZoneOffset.of(zones[zone.uppercase()] ?: "Z")
        }
        LocalDateTime.of(fullYear, monthNumber, day.toInt(), hour.toInt(), minute.toInt(), second.toIntOrNull() ?: 0)
            .toInstant(offset).toEpochMilli()
    } catch (_: DateTimeException) {
        null
    }
}

/** Reads "1:02:03", "62:03" or "3723" (seconds), in milliseconds. Returns null for anything else, and for zero. */
fun parseFeedDuration(text: String): Long? {
    val parts = text.trim().split(":").map { it.toDoubleOrNull() ?: return null }
    if (parts.size > 3 || parts.any { it < 0 || !it.isFinite() }) return null
    val seconds = parts.fold(0.0) { total, part -> total * 60 + part }
    return (seconds * 1000).toLong().takeIf { it > 0 }
}

/** Leaves out what can only be a time of day, such as "7:30 pm" and "19:00 GMT". */
private val timestampInText = Regex(
    """(?<![\d:/.,])(?:(\d{1,2}):([0-5]\d)|(\d{1,3})):([0-5]\d)(?![\d:])(?![\s\u00A0]*(?:(?i:[ap]\.?m)|GMT|UTC|[ECMP][SD]?T)\b)""",
)

/** A place in the audio that a text mentions, as in "(32:55) The storm", and where in the text that is. */
data class Timestamp(val range: IntRange, val ms: Long)

/** Finds the timestamps in a description. One past the end of the episode, if its length is known, is something else. */
fun timestampsIn(text: String, lengthMs: Long?): List<Timestamp> = timestampInText.findAll(text).mapNotNull { match ->
    val ms = parseFeedDuration(match.value) ?: 0
    Timestamp(match.range, ms).takeIf { lengthMs == null || ms < lengthMs }
}.toList()

private val blocks = Regex("""<\s*(?:br|/p|/div|/li|/h[1-6]|/tr)\b[^>]*>""", RegexOption.IGNORE_CASE)
private val hidden = Regex("""<(script|style)\b.*?</\1\s*>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val tags = Regex("""<[/!a-zA-Z][^>]*>""")
private val entity = Regex("""&(#x[0-9a-fA-F]+|#\d+|[a-zA-Z]+);""")
private val named = mapOf(
    "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ", "hellip" to "…",
    "ndash" to "–", "mdash" to "—", "lsquo" to "‘", "rsquo" to "’", "ldquo" to "“", "rdquo" to "”", "bull" to "•",
)

/** Turns show notes, which are usually HTML, into one line of readable text. */
fun plainText(html: String): String {
    val bare = html.replace(hidden, " ").replace(blocks, " ").replace(tags, "")
    val decoded = entity.replace(bare) { match ->
        val name = match.groupValues[1]
        val code = when {
            name.startsWith("#x") -> name.drop(2).toIntOrNull(16)
            name.startsWith("#") -> name.drop(1).toIntOrNull()
            else -> return@replace named[name.lowercase()] ?: match.value
        }
        if (code != null && Character.isValidCodePoint(code)) String(Character.toChars(code)) else match.value
    }
    return decoded.replace(Regex("\\s+"), " ").trim()
}

private val pictures = Regex("""<\s*(?:img|picture|source|iframe)\b[^>]*>""", RegexOption.IGNORE_CASE)

private val anyCase = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
private val paragraphTag = Regex("""<(/?)p\b[^>]*>""", RegexOption.IGNORE_CASE)
private val lineBreak = Regex("""<br\b[^>]*>""", RegexOption.IGNORE_CASE)
private val heading = Regex("""<h[1-6]\b[^>]*>(.*?)</h[1-6]\s*>""", anyCase)
private val numberedList = Regex("""<ol\b([^>]*)>(.*?)</ol\s*>""", anyCase)
private val innerList = Regex("""<[ou]l\b""", RegexOption.IGNORE_CASE)
private val firstNumber = Regex("""\bstart\s*=\s*["']?(\d{1,6})""", RegexOption.IGNORE_CASE)
private val listItem = Regex("""<li\b[^>]*>(.*?)(?=</li\b|<li\b|$)""", anyCase)
private val timestamp = Regex("""[(\[]?\d{1,2}:\d{2}\b.*""")
private val marks = Regex("[\uE000-\uE003]")

/** A line with only this is a small gap that the app adds between two paragraphs. */
const val PARAGRAPH_GAP = '\uE000'

/** Starts a line that holds a heading. */
const val HEADING = '\uE001'

/** Starts a line that holds a numbered item, and also ends its number. */
const val NUMBERED_ITEM = '\uE002'

/** Starts a line that carries on the numbered item above it. */
const val ITEM_CONTINUES = '\uE003'

/**
 * Show notes ready to be displayed as HTML. Notes written as plain text keep their line breaks.
 *
 * Android's HTML has no space between paragraphs, no numbers in lists, and headings that touch the text above them.
 * The characters above mark those places, for the screen to lay out.
 */
fun notesHtml(notes: String): String {
    val clean = notes.replace(marks, "")
    if (!tags.containsMatchIn(clean)) return clean.trim().replace("\n", "<br>")
    return spaceParagraphs(
        clean.replace(hidden, " ")
            .replace(numberedList) { list -> numbered(list.groupValues[1], list.groupValues[2]) ?: list.value }
            .replace(heading) { "<p>$HEADING<b>${it.groupValues[1].replace(lineBreak, " ")}</b></p>" },
    )
}

/** Writes out the numbers of a list, or returns null for one with other lists in it, which keeps Android's bullets. */
private fun numbered(attributes: String, items: String): String? {
    if (innerList.containsMatchIn(items)) return null
    val first = firstNumber.find(attributes)?.groupValues?.get(1)?.toInt() ?: 1
    return listItem.findAll(items).mapIndexed { i, item ->
        val text = item.groupValues[1].replace(paragraphTag, "").trim().replace(lineBreak, "<br>$ITEM_CONTINUES")
        "$NUMBERED_ITEM${first + i}. $NUMBERED_ITEM$text"
    }.joinToString("<br>", "<p>", "</p>")
}

/**
 * Puts a small gap between paragraphs, except in a run of timestamps or credits, which authors write as a paragraph
 * each but mean as a list. Empty paragraphs are the author's own space: they stay, and get no gap on top.
 */
private fun spaceParagraphs(html: String): String {
    val result = StringBuilder()
    var above: String? = null
    var inside = false
    var start = 0

    fun add(text: String, closed: Boolean) {
        val shown = text.replace(pictures, "")
        val empty = plainText(shown).isEmpty()
        when {
            // Between two paragraphs, or where a picture was.
            empty && (!inside || !closed || shown != text) -> Unit
            !inside -> {
                // A space after a list would get a line of its own.
                result.append(shown.trim())
                above = null
            }
            empty -> {
                val lines = lineBreak.findAll(shown).count().coerceAtLeast(1)
                result.append("<p>").append("<br>".repeat(lines)).append("</p>")
                above = null
            }
            else -> {
                val over = above
                if (over != null && !over.startsWith(HEADING) && !(isListLine(over) && isListLine(shown))) {
                    result.append("<p>$PARAGRAPH_GAP</p>")
                }
                result.append("<p>").append(shown).append("</p>")
                above = shown
            }
        }
    }
    paragraphTag.findAll(html).forEach { tag ->
        val closes = tag.groupValues[1].isNotEmpty()
        add(html.substring(start, tag.range.first), closed = closes)
        inside = !closes
        start = tag.range.last + 1
    }
    add(html.substring(start), closed = false)
    return result.toString()
}

private fun isListLine(html: String): Boolean {
    if (html.startsWith(HEADING) || lineBreak.containsMatchIn(html)) return false
    val text = plainText(html)
    // A short line that ends like a sentence is more likely a short paragraph.
    return timestamp.matches(text) || (text.length in 1..60 && text.last() !in ".!?”\"")
}
