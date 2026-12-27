package io.github.haige120.cloudreader.core.reader

import org.jsoup.Jsoup

/** Keep the Readium and sanitized desktop renderers on the same typography rules. */
object EpubFormatting {
    // HTML parsers can treat <a id="page1"/> as an opening link and reconstruct it
    // around subsequent paragraphs. Match the end of the tag outside quoted attributes.
    private val anchor = Regex("""<a(?=\s|/)(?:[^<>"']++|"[^"<]*"|'[^'<]*')*+>""", RegexOption.IGNORE_CASE)

    internal fun expandMarkers(html: String): String = anchor.replace(html) { match ->
        val tag = match.value
        if (tag.endsWith("/>")) tag.dropLast(2) + "></a>" else tag
    }

    val typography = """
        html { scroll-behavior:auto!important; overflow-anchor:none!important; }
        html body :is(p,li,blockquote,dd) { text-indent:0!important; overflow-wrap:anywhere; }
        html body p { font-size:inherit!important; margin-block:0 0.55em!important; }
        html body :is(p,li,blockquote,dd,div):is([align="justify" i],[style*="text-align:justify" i],[style*="text-align: justify" i]) { text-align:start!important; }
        html body :is(h1,h2,h3,h4,h5,h6,strong,b,th) { font-weight:600!important; }
        html body :is(h1,h2,h3,h4,h5,h6,strong,b,th) :is(a,span) { font-weight:inherit!important; }
        html body :is(h1,h2,h3,h4,h5,h6) { line-height:1.2!important; break-after:avoid; text-wrap:balance; }
        html body > :is(h1,h2,h3,h4,h5,h6):first-child { margin-block-start:0!important; }
        html body h1 { font-size:1.7em!important; }
        html body h2 { font-size:1.45em!important; }
        html body h3 { font-size:1.25em!important; }
        html body :is(h4,h5,h6) { font-size:1.1em!important; }
        html body :is(sup,sub) { font-size:0.75em!important; line-height:0!important; }
        html body a:not([href]) { text-decoration:none!important; }
        html body a[href] { text-decoration:underline; text-underline-offset:0.12em; }
        html body :is(h1,h2,h3,h4,h5,h6) a[href] { text-decoration:none!important; }
        html body :is(pre,code) { white-space:pre-wrap; overflow-wrap:anywhere; }
    """.trimIndent()

    val coverRules = """
        html body :is(div,p,span,figure) { display:contents!important; }
        html body :is(img,svg) { display:block!important; width:100%!important; height:100vh!important; object-fit:contain!important; }
    """.trimIndent()

    /** Readium receives temporary, UTF-8 chapter bytes. Do not reserialize publisher markup. */
    fun readiumChapter(bytes: ByteArray, first: Boolean): ByteArray {
        if (bytes.size > 16 * 1024 * 1024) return bytes
        val original = runCatching { bytes.decodeToString(throwOnInvalidSequence = true) }.getOrNull() ?: return bytes
        if ('\u0000' in original) return bytes
        val html = expandMarkers(original)
        val head = html.indexOf("</head>", ignoreCase = true)
        if (head < 0) return html.toByteArray()
        val cover = if (first) {
            val body = Jsoup.parse(html).body()
            body.select("img,svg").size == 1 && body.text().isBlank()
        } else false
        val rules = if (cover) coverRules else ""
        return (html.substring(0, head) + """<style data-cloudreader-cover="$cover">$typography$rules</style>""" + html.substring(head)).toByteArray()
    }
}
