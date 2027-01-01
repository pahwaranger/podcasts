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

private val paragraph = Regex("""<p\b[^>]*>((?:(?!</?p\b).)*)</p\s*>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val lineBreak = Regex("""<br\b""", RegexOption.IGNORE_CASE)
private val anyLineBreak = Regex("""<br\b[^>]*>""", RegexOption.IGNORE_CASE)
private val timestamp = Regex("""[(\[]?\d{1,2}:\d{2}\b.*""")

/** Timestamps and credits, which authors write as a paragraph each but mean as a list. */
private fun isListLine(html: String): Boolean {
    if (lineBreak.containsMatchIn(html)) return false
    val text = plainText(html)
    return timestamp.matches(text) || (text.length in 1..60 && text.last() !in ".!?”\"")
}

private val anyCase = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
private val pictureParagraph = Regex("""<p\b[^>]*>(?:\s|&nbsp;|<br\s*/?>|</?a\b[^>]*>|<img\b[^>]*>)*<img\b[^>]*>(?:\s|&nbsp;|<br\s*/?>|</?a\b[^>]*>|<img\b[^>]*>)*</p\s*>""", RegexOption.IGNORE_CASE)
private val headingAboveText = Regex("""<h[1-6]\b[^>]*>((?:(?!</h[1-6]).)*)</h[1-6]\s*>\s*<p\b[^>]*>""", anyCase)
private val heading = Regex("""<h[1-6]\b[^>]*>(.*?)</h[1-6]\s*>""", anyCase)
private val numberedList = Regex("""<ol\b[^>]*>(.*?)</ol\s*>""", anyCase)
private val listItem = Regex("""<li\b[^>]*>(.*?)(?:</li\s*>|(?=<li\b)|$)""", anyCase)
private val paragraphTag = Regex("""</?p\b[^>]*>""", RegexOption.IGNORE_CASE)

/** Starts a line that holds a numbered item, and ends its number. */
const val NUMBERED_ITEM = '\uE001'

/** Starts a line that holds a heading. */
const val HEADING = '\uE003'

/** Starts a line that carries on the numbered item above it. */
const val ITEM_CONTINUES = '\uE002'

/** Android shows numbered lists with bullets, so the numbers are written out. */
private fun numbered(items: String): String = listItem.findAll(items)
    .mapIndexed { i, item ->
        val text = item.groupValues[1].replace(paragraphTag, "").trim().replace(anyLineBreak, "<br>$ITEM_CONTINUES")
        "$NUMBERED_ITEM${i + 1}. $NUMBERED_ITEM$text"
    }
    .joinToString("<br>", "<p>", "</p>")

/** Stands on a line of its own where the app adds a small gap between two paragraphs. */
const val PARAGRAPH_GAP = '\uE000'

/** Show notes ready to be displayed as HTML. Notes written as plain text keep their line breaks. */
fun notesHtml(notes: String): String {
    if (!tags.containsMatchIn(notes)) return notes.trim().replace("\n", "<br>")
    val shown = notes.replace(hidden, " ").replace(pictureParagraph, "").replace(pictures, "")
        .replace(numberedList) { numbered(it.groupValues[1]) }
        .replace(headingAboveText, "<p>$HEADING<b>$1</b><br>").replace(heading, "<p>$HEADING<b>$1</b></p>")
    val result = StringBuilder()
    var end = 0
    var above: String? = null
    paragraph.findAll(shown).forEach { match ->
        val between = shown.substring(end, match.range.first)
        val html = match.groupValues[1]
        val blank = plainText(html).isEmpty()
        val previous = above.takeIf { between.isBlank() }
        result.append(between)
        // An empty paragraph is the author's own space, so nothing is added to it.
        if (previous != null && previous.isNotEmpty() && !blank && !(isListLine(previous) && isListLine(html))) {
            result.append("<p>$PARAGRAPH_GAP</p>")
        }
        result.append(if (blank) "<p><br></p>" else match.value)
        above = if (blank) "" else html
        end = match.range.last + 1
    }
    return result.append(shown.substring(end)).toString()
}
