package com.decentespresso.dcamp.ui.trix

import com.decentespresso.dcamp.api.AppConfig

/**
 * Parses the Trix HTML dcamp stores into native block structures. Ported from iOS
 * TrixParser.swift. Blocks keep raw inner-HTML strings for text; the renderer styles
 * them (and wires links) at composition time via [TrixInline].
 */
sealed class TrixBlock {
    data class Paragraph(val html: String) : TrixBlock()
    data class Heading(val html: String, val level: Int) : TrixBlock()
    data class Quote(val children: List<TrixBlock>) : TrixBlock()
    data class ListBlock(val itemsHtml: List<String>, val ordered: Boolean) : TrixBlock()
    data class Image(val url: String) : TrixBlock()
    data class Video(val url: String) : TrixBlock()
    data class YouTube(val id: String) : TrixBlock()
    data class Table(val rowsHtml: List<List<String>>) : TrixBlock()
    data object Rule : TrixBlock()
}

object TrixParser {

    fun parse(html: String): List<TrixBlock> {
        val blocks = mutableListOf<TrixBlock>()
        val scanner = BlockScanner(html)
        var node = scanner.next()
        while (node != null) {
            val (tag, inner, attrs) = node
            when (tag) {
                "p", "div" -> {
                    // A whole-element embed (its attrs mark a video / YouTube) is one media
                    // block. Otherwise text and media are split IN ORDER: Trix keeps a post's
                    // text and its photos in ONE <div>, which used to collapse to just the
                    // first photo, dropping every word and every other photo (as iOS v1.19).
                    val embed = if (isEmbedElement(attrs)) mediaBlock(inner, attrs) else null
                    when {
                        embed != null -> blocks.add(embed)
                        tag == "div" && wrapperRe.containsMatchIn(inner) -> blocks.addAll(parse(inner))
                        else -> blocks.addAll(splitMixed(inner))
                    }
                }
                "h1", "h2", "h3" -> blocks.add(TrixBlock.Heading(inner, tag.drop(1).toIntOrNull() ?: 2))
                "ul", "ol" -> {
                    val items = listItems(inner)
                    if (items.isNotEmpty()) blocks.add(TrixBlock.ListBlock(items, tag == "ol"))
                }
                "blockquote" -> blocks.add(TrixBlock.Quote(parse(inner)))
                "figure" -> {
                    val m = mediaBlock(inner, attrs)
                    when {
                        m != null -> blocks.add(m)
                        hasText(inner) -> blocks.add(TrixBlock.Paragraph(inner))   // e.g. a file attachment's link
                    }
                }
                "table" -> {
                    val rows = tableRows(inner)
                    if (rows.isNotEmpty()) blocks.add(TrixBlock.Table(rows))
                }
                "hr" -> blocks.add(TrixBlock.Rule)
                "img" -> attrValue(attrs, "src")?.let { AppConfig.absUrl(it) }?.let { blocks.add(TrixBlock.Image(it)) }
                "iframe" -> youtubeID("", attrs)?.let { blocks.add(TrixBlock.YouTube(it)) }
                else -> if (hasText(inner)) blocks.add(TrixBlock.Paragraph(inner))
            }
            node = scanner.next()
        }
        if (blocks.isEmpty() && hasText(html)) blocks.add(TrixBlock.Paragraph(html))
        return blocks
    }

    /** A div whose children are blocks: parse them, don't treat it as one paragraph. */
    private val wrapperRe = Regex("<(div|p|ul|ol|h[1-3]|blockquote|table)\\b", RegexOption.IGNORE_CASE)

    private val vidExt = "mov|mp4|m4v|m2ts|mts|webm|avi|mkv|3gp|wmv|flv"
    private val vidHrefRe = Regex("<a[^>]+href=\"([^\"]+\\.(?:$vidExt)(?:\\?[^\"]*)?)\"", RegexOption.IGNORE_CASE)

    /** A figure / image / rule / video / YouTube element inside a text block. Figures and
     *  anchors run to their FIRST close (they don't nest in Trix or Basecamp output). */
    private val mediaElementRe = Regex(
        "<figure\\b[^>]*>.*?</figure>" +
            "|<a\\b[^>]*(?:dc-youtube|dc-embed|data-yt=|youtube\\.com/|youtu\\.be/)[^>]*>.*?</a>" +
            "|<a\\b[^>]*href=\"[^\"]+\\.(?:$vidExt)(?:\\?[^\"]*)?\"[^>]*>.*?</a>" +
            "|<iframe\\b[^>]*>(?:.*?</iframe>)?" +
            "|<img\\b[^>]*>|<hr\\b[^>]*>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    /** The element's own attrs mark it as ONE embed (offloaded YouTube / Trix video). */
    private fun isEmbedElement(attrs: String): Boolean =
        listOf("dc-youtube", "data-yt=", "data-trix-content-type=\"video").any { attrs.contains(it, ignoreCase = true) }

    /** A block's inner HTML → its text and media blocks, in document order. */
    private fun splitMixed(inner: String): List<TrixBlock> {
        val out = mutableListOf<TrixBlock>()
        fun text(t: String) { if (hasText(t)) out.add(TrixBlock.Paragraph(t.trim().removeSuffix("<br>"))) }
        var last = 0
        for (m in mediaElementRe.findAll(inner)) {
            if (m.range.first > last) text(inner.substring(last, m.range.first))
            val el = m.value
            if (isBareYouTubeLink(el)) text(el)
            else mediaBlock(el, "")?.let { out.add(it) } ?: text(el)   // a file attachment keeps its link text
            last = m.range.last + 1
        }
        if (last < inner.length) text(inner.substring(last))
        return out
    }

    /** The web's embed rule: a YouTube link whose visible text is just its URL stays a link. */
    private fun isBareYouTubeLink(el: String): Boolean {
        if (!el.startsWith("<a", ignoreCase = true)) return false
        if (listOf("dc-youtube", "dc-embed", "data-yt=").any { el.contains(it) }) return false
        return Regex("^https?://\\S+$", RegexOption.IGNORE_CASE).matches(com.decentespresso.dcamp.api.PlainText.strip(el).trim())
    }

    /** The media block for one element (or a whole figure's inner HTML), if any. */
    private fun mediaBlock(html: String, attrs: String): TrixBlock? {
        if (Regex("^\\s*<hr\\b", RegexOption.IGNORE_CASE).containsMatchIn(html)) return TrixBlock.Rule
        if (isEmbedElement(attrs) || isEmbedElement(html.substringBefore('>'))) youtubeID(html, attrs)?.let { return TrixBlock.YouTube(it) }
        firstImageURL(html)?.let { return TrixBlock.Image(it) }
        firstVideoURL(html, attrs)?.let { return TrixBlock.Video(it) }
        youtubeID(html, attrs)?.let { return TrixBlock.YouTube(it) }
        if (html.contains("<hr", ignoreCase = true)) return TrixBlock.Rule   // <figure><hr></figure>
        return null
    }

    private fun hasText(inner: String): Boolean =
        com.decentespresso.dcamp.api.PlainText.strip(inner).isNotEmpty() ||
            inner.contains("<img", ignoreCase = true)

    private val liRe = Regex("<li[^>]*>(.*?)</li>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val trRe = Regex("<tr[^>]*>(.*?)</tr>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val cellRe = Regex("<t[dh][^>]*>(.*?)</t[dh]>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))

    private fun listItems(inner: String): List<String> =
        liRe.findAll(inner).map { it.groupValues[1] }.filter { hasText(it) }.toList()

    private fun tableRows(inner: String): List<List<String>> =
        trRe.findAll(inner).map { m ->
            cellRe.findAll(m.groupValues[1]).map { it.groupValues[1] }.toList()
        }.filter { it.isNotEmpty() }.toList()

    private val imgSrcRe = Regex("<img[^>]+src=\"([^\"]+)\"", RegexOption.IGNORE_CASE)
    private fun firstImageURL(html: String): String? =
        imgSrcRe.find(html)?.groupValues?.get(1)?.let { AppConfig.absUrl(it) }

    // A video attachment, in either shape dcamp emits: a native Trix upload
    // (<figure data-trix-content-type="video/…"><a href="…/attachments/u…/clip.mov">)
    // or a Basecamp-imported one (<a class="dc-file" href="…/clip.mp4" download>).
    // Videos already offloaded to YouTube arrive as YouTube blocks (handled above).
    private val anyHrefRe = Regex("href=\"([^\"]+)\"", RegexOption.IGNORE_CASE)
    private fun firstVideoURL(html: String, attrs: String): String? {
        vidHrefRe.find(html)?.groupValues?.get(1)?.let { return AppConfig.absUrl(it) }
        if ((attrs + html).contains("data-trix-content-type=\"video", ignoreCase = true))
            anyHrefRe.find(html)?.groupValues?.get(1)?.let { return AppConfig.absUrl(it) }
        return null
    }

    private val ytRe = Regex("(?:youtube\\.com/(?:embed/|watch\\?v=)|youtu\\.be/)([A-Za-z0-9_-]{6,})", RegexOption.IGNORE_CASE)
    private fun youtubeID(html: String, attrs: String): String? {
        for (hay in listOf(attrs, html)) ytRe.find(hay)?.let { return it.groupValues[1] }
        return null
    }

    fun attrValue(attrs: String, name: String): String? =
        Regex("$name=\"([^\"]*)\"", RegexOption.IGNORE_CASE).find(attrs)?.groupValues?.get(1)
}

/**
 * Splits HTML into top-level (tag, innerHTML, attrs) tuples in document order.
 * Ported from iOS BlockScanner. Nestable tags (blockquote/ul/ol/table) find their
 * LAST balanced close so nested content re-parses correctly.
 */
private class BlockScanner(private val s: String) {
    private var i = 0
    private val blockTags = setOf("p", "ul", "ol", "h1", "h2", "h3", "blockquote", "figure", "div", "hr", "img", "iframe", "table")

    data class Node(val tag: String, val inner: String, val attrs: String)

    fun next(): Node? {
        val looseStart = i
        while (i < s.length) {
            val lt = s.indexOf('<', i)
            if (lt < 0) { i = s.length; break }
            val gt = s.indexOf('>', lt)
            if (gt < 0) { i = s.length; break }
            val tagContent = s.substring(lt + 1, gt)
            val tag = tagName(tagContent)
            if (tagContent.startsWith("/") || tag !in blockTags) { i = gt + 1; continue }   // inline: loose content
            // Loose inline content before this block (DM "text<br><br>text", or text
            // before a <div>) is its own paragraph: emit it first, rescan the tag next call.
            looseContent(looseStart, lt)?.let { i = lt; return Node("p", it, "") }
            i = gt + 1
            val attrs = tagContent

            if (tag == "hr" || tag == "img" || tagContent.endsWith("/")) {
                return Node(tag, "", attrs)
            }
            val close = "</$tag>"
            val cr = s.indexOf(close, i, ignoreCase = true)
            if (cr < 0) {
                val inner = s.substring(i); i = s.length
                return Node(tag, inner, attrs)
            }
            var end = cr
            // Nestable tags take the BALANCED close: a nested <div> used to end its parent early.
            if (tag == "blockquote" || tag == "ul" || tag == "ol" || tag == "table" || tag == "div") {
                end = lastBalancedClose("<$tag", close, i) ?: cr
            }
            val inner = s.substring(i, end)
            i = end + close.length
            return Node(tag, inner, attrs)
        }
        return looseContent(looseStart, s.length)?.let { Node("p", it, "") }   // trailing loose content
    }

    private fun looseContent(from: Int, to: Int): String? {
        if (to <= from) return null
        val seg = s.substring(from, to)
        return if (seg.isBlank()) null else seg
    }

    private fun lastBalancedClose(open: String, close: String, start: Int): Int? {
        var depth = 1
        var pos = start
        while (pos < s.length) {
            val o = s.indexOf(open, pos, ignoreCase = true)
            val c = s.indexOf(close, pos, ignoreCase = true)
            if (c < 0) return null
            if (o in 0 until c) { depth++; pos = o + open.length }
            else { depth--; pos = c + close.length; if (depth == 0) return c }
        }
        return null
    }

    private fun tagName(content: String): String {
        var t = content
        if (t.startsWith("/")) t = t.substring(1)
        val sb = StringBuilder()
        for (ch in t) {
            if (ch == ' ' || ch == '>' || ch == '/' || ch == '\n') break
            sb.append(ch)
        }
        return sb.toString().lowercase()
    }
}
