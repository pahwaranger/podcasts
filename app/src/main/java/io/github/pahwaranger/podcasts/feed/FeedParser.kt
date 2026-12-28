package io.github.pahwaranger.podcasts.feed

import java.io.InputStream
import java.io.PushbackInputStream
import java.io.StringReader
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler

data class ParsedFeed(
    val title: String,
    val author: String,
    val description: String,
    val imageUrl: String?,
    val episodes: List<ParsedEpisode>,
)

data class ParsedEpisode(
    /** The feed's own id for the episode, or its audio address when the feed gives none. */
    val guid: String,
    val title: String,
    val notes: String,
    val audioUrl: String,
    val publishedAt: Long,
    /** Null when the feed doesn't say. */
    val durationMs: Long?,
    /** The size of the audio, or null when the feed doesn't say. */
    val audioBytes: Long? = null,
)

class NotAFeedException(cause: Throwable? = null) : Exception("Not a podcast feed", cause)

/** Reads a podcast RSS feed. Items without audio are skipped, because there is nothing to play. */
object FeedParser {
    fun parse(input: InputStream): ParsedFeed {
        val handler = Handler()
        try {
            SAXParserFactory.newInstance().newSAXParser().parse(InputSource(skipToMarkup(input)), handler)
        } catch (e: SAXException) {
            throw NotAFeedException(e)
        }
        return handler.result() ?: throw NotAFeedException()
    }

    /** Some feeds start with blank lines, which XML doesn't allow before its declaration. */
    private fun skipToMarkup(input: InputStream): InputStream {
        val stream = PushbackInputStream(input)
        while (true) {
            val byte = stream.read()
            if (byte == -1) return stream
            if (!byte.toChar().isWhitespace()) {
                stream.unread(byte)
                return stream
            }
        }
    }

    private class Handler : DefaultHandler() {
        private val path = ArrayDeque<String>()
        private val text = StringBuilder()
        private val channel = mutableMapOf<String, String>()
        private val episodes = mutableListOf<ParsedEpisode>()
        private var item: MutableMap<String, String>? = null
        private var sawChannel = false

        fun result(): ParsedFeed? {
            if (!sawChannel) return null
            val title = channel["title"] ?: return null
            return ParsedFeed(
                title = plainText(title),
                author = plainText(channel["itunes:author"] ?: channel["managingEditor"].orEmpty()),
                description = plainText(channel["description"] ?: channel["itunes:summary"].orEmpty()),
                imageUrl = channel["itunes:image"] ?: channel["image"],
                episodes = episodes.distinctBy { it.guid },
            )
        }

        override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes) {
            path.addLast(qName)
            text.setLength(0)
            when {
                qName == "channel" -> sawChannel = true
                qName == "item" -> item = mutableMapOf()
                qName == "itunes:image" && item == null ->
                    attributes.getValue("href")?.let { channel.putIfAbsent("itunes:image", it.trim()) }
                qName == "enclosure" -> {
                    val type = attributes.getValue("type").orEmpty()
                    val url = attributes.getValue("url")?.trim().orEmpty()
                    val fields = item
                    if (url.isNotEmpty() && isAudio(type) && fields != null && "enclosure" !in fields) {
                        fields["enclosure"] = url
                        attributes.getValue("length")?.let { fields["enclosure length"] = it.trim() }
                    }
                }
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            text.append(ch, start, length)
        }

        override fun endElement(uri: String?, localName: String?, qName: String) {
            path.removeLast()
            val parent = path.lastOrNull()
            val value = text.toString().trim()
            text.setLength(0)
            when {
                qName == "item" -> {
                    item?.let(::toEpisode)?.let(episodes::add)
                    item = null
                }
                value.isEmpty() -> Unit
                parent == "item" -> item?.putIfAbsent(qName, value)
                parent == "channel" -> channel.putIfAbsent(qName, value)
                parent == "image" && qName == "url" && item == null -> channel.putIfAbsent("image", value)
            }
        }

        /** A feed is untrusted, so it may not pull in other files or addresses while it is being read. */
        override fun resolveEntity(publicId: String?, systemId: String?) = InputSource(StringReader(""))

        private fun isAudio(type: String) =
            type.isBlank() || type.startsWith("audio/", ignoreCase = true) || type == "application/octet-stream"

        private fun toEpisode(fields: Map<String, String>): ParsedEpisode? {
            val audio = fields["enclosure"] ?: return null
            return ParsedEpisode(
                guid = fields["guid"] ?: audio,
                title = plainText(fields["title"] ?: fields["itunes:title"] ?: "Untitled episode"),
                notes = fields["content:encoded"] ?: fields["description"] ?: fields["itunes:summary"].orEmpty(),
                audioUrl = audio,
                publishedAt = fields["pubDate"]?.let(::parseFeedDate) ?: 0L,
                durationMs = fields["itunes:duration"]?.let(::parseFeedDuration),
                audioBytes = fields["enclosure length"]?.toLongOrNull()?.takeIf { it > 0 },
            )
        }
    }
}
