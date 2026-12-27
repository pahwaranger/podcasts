package io.github.pahwaranger.podcasts.feed

import io.github.pahwaranger.podcasts.data.feedKey
import io.github.pahwaranger.podcasts.data.feedUrl
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.StringReader
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler

data class ListedShow(val feedUrl: String, val title: String)

class NotASubscriptionListException(cause: Throwable? = null) : Exception("Not an OPML file", cause)

/** Reads and writes OPML, the file that podcast apps export subscriptions to. */
object SubscriptionList {
    private const val MAX_BYTES = 10 * 1024 * 1024
    private val bareAmpersand = Regex("&(?!(?:#\\d+|#x[0-9a-fA-F]+|amp|lt|gt|quot|apos);)")

    /** The shows in the file, each once, in the file's order. Folders are ignored. */
    fun parse(input: InputStream): List<ListedShow> {
        val bytes = input.readNBytesCompat(MAX_BYTES + 1)
        if (bytes.size > MAX_BYTES) throw NotASubscriptionListException()
        return try {
            read(InputSource(ByteArrayInputStream(bytes)))
        } catch (_: SAXException) {
            // Some apps write links and names with a bare "&", which isn't valid XML.
            try {
                val repaired = bytes.toString(Charsets.UTF_8).trimStart('\uFEFF', ' ', '\n', '\r', '\t')
                read(InputSource(StringReader(repaired.replace(bareAmpersand, "&amp;"))))
            } catch (e: SAXException) {
                throw NotASubscriptionListException(e)
            }
        }
    }

    /** A file with these shows that [parse] and other podcast apps can read. */
    fun write(shows: List<ListedShow>): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<opml version=\"2.0\">\n")
        append("  <head><title>Podcast subscriptions</title></head>\n  <body>\n")
        for (show in shows) {
            val title = escape(show.title)
            append("    <outline type=\"rss\" text=\"$title\" title=\"$title\" xmlUrl=\"${escape(show.feedUrl)}\"/>\n")
        }
        append("  </body>\n</opml>\n")
    }

    /** Leaves out control characters, which XML can't hold. */
    private fun escape(text: String) = text.filter { it >= ' ' && it != '\uFFFE' && it != '\uFFFF' }
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun read(source: InputSource): List<ListedShow> {
        val handler = Handler()
        SAXParserFactory.newInstance().newSAXParser().parse(source, handler)
        if (!handler.isOpml) throw NotASubscriptionListException()
        return handler.shows.distinctBy { feedKey(it.feedUrl) }
    }

    /** InputStream.readNBytes needs Android 13. */
    private fun InputStream.readNBytesCompat(limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (out.size() < limit) {
            val count = read(buffer, 0, minOf(buffer.size, limit - out.size()))
            if (count < 0) break
            out.write(buffer, 0, count)
        }
        return out.toByteArray()
    }

    private class Handler : DefaultHandler() {
        val shows = mutableListOf<ListedShow>()
        var isOpml = false

        override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes) {
            if (qName.equals("opml", ignoreCase = true)) isOpml = true
            if (!qName.equals("outline", ignoreCase = true)) return
            // Apps disagree on capitals: xmlUrl, xmlURL and xmlurl are all in use.
            val fields = (0 until attributes.length).associate { attributes.getQName(it).lowercase() to attributes.getValue(it) }
            val url = fields["xmlurl"]?.let(::feedUrl) ?: return
            val name = listOf(fields["title"], fields["text"]).firstNotNullOfOrNull { it?.let(::plainText)?.ifEmpty { null } }
            shows += ListedShow(url.toString(), name ?: url.host)
        }

        /** The file is untrusted, so it may not pull in other files or addresses while it is being read. */
        override fun resolveEntity(publicId: String?, systemId: String?) = InputSource(StringReader(""))
    }
}
