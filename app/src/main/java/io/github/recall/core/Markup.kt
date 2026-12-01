package io.github.recall.core

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.em

/**
 * Converts the Pango markup that `recall-core` produces for card text (`<b>`, `<i>`,
 * `<u>`, `<s>`, `<sub>`, `<sup>`, `<tt>`, `<small>`, `<big>`, `<a href>` and `<span>`
 * with colour, size, weight, style and decoration attributes) to an [AnnotatedString].
 */
object Markup {
    private val TAG = Regex("""<(/?)([a-zA-Z]+)((?:\s+[a-zA-Z_]+\s*=\s*"[^"]*")*)\s*/?>""")
    private val ATTR = Regex("""([a-zA-Z_]+)\s*=\s*"([^"]*)"""")
    private val ENTITY = Regex("""&(#x[0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);""")

    fun unescape(s: String): String = ENTITY.replace(s) { m ->
        val e = m.groupValues[1]
        when {
            e.startsWith("#x") -> e.substring(2).toIntOrNull(16)?.let { String(Character.toChars(it)) }
            e.startsWith("#") -> e.substring(1).toIntOrNull()?.let { String(Character.toChars(it)) }
            else -> when (e) { "amp" -> "&"; "lt" -> "<"; "gt" -> ">"; "quot" -> "\""; "apos" -> "'"; "nbsp" -> " "; else -> null }
        } ?: m.value
    }

    /** Plain text with all tags removed. */
    fun strip(markup: String) = unescape(TAG.replace(markup, ""))

    fun color(value: String): Color? {
        var v = value.trim()
        if (v.length == 4 && v.startsWith("#")) v = "#" + v.drop(1).map { "$it$it" }.joinToString("")
        return runCatching { Color(android.graphics.Color.parseColor(v)) }.getOrNull()
    }

    /** [dark]: drop near-black text colours that would vanish on a dark background (and vice versa). */
    fun parse(markup: String, link: Color, dark: Boolean): AnnotatedString = buildAnnotatedString {
        // Each open tag pushes how many style/link scopes it opened.
        val opened = ArrayDeque<Int>()
        var pos = 0
        fun foreground(c: Color): SpanStyle? {
            val luminance = 0.2126f * c.red + 0.7152f * c.green + 0.0722f * c.blue
            if (dark && luminance < 0.15f || !dark && luminance > 0.92f) return null
            return SpanStyle(color = c)
        }
        for (m in TAG.findAll(markup)) {
            if (m.range.first > pos) append(unescape(markup.substring(pos, m.range.first)))
            pos = m.range.last + 1
            val closing = m.groupValues[1] == "/"
            val name = m.groupValues[2].lowercase()
            if (closing) {
                repeat(opened.removeLastOrNull() ?: 0) { pop() }
                continue
            }
            val attrs = ATTR.findAll(m.groupValues[3]).associate { it.groupValues[1].lowercase() to unescape(it.groupValues[2]) }
            val styles = mutableListOf<SpanStyle>()
            var url: String? = null
            when (name) {
                "b" -> styles += SpanStyle(fontWeight = FontWeight.Bold)
                "i" -> styles += SpanStyle(fontStyle = FontStyle.Italic)
                "u" -> styles += SpanStyle(textDecoration = TextDecoration.Underline)
                "s" -> styles += SpanStyle(textDecoration = TextDecoration.LineThrough)
                "sub" -> styles += SpanStyle(baselineShift = BaselineShift.Subscript, fontSize = 0.75.em)
                "sup" -> styles += SpanStyle(baselineShift = BaselineShift.Superscript, fontSize = 0.75.em)
                "tt" -> styles += SpanStyle(fontFamily = FontFamily.Monospace)
                "small" -> styles += SpanStyle(fontSize = 0.83.em)
                "big" -> styles += SpanStyle(fontSize = 1.2.em)
                "a" -> url = attrs["href"]
                "span" -> {
                    val background = attrs["background"]?.let(::color)
                    attrs["foreground"]?.let(::color)?.let { if (background != null) SpanStyle(color = it) else foreground(it) }?.let { styles += it }
                    background?.let { styles += SpanStyle(background = it) }
                    when (attrs["size"]) {
                        "xx-large" -> styles += SpanStyle(fontSize = 1.6.em)
                        "x-large" -> styles += SpanStyle(fontSize = 1.4.em)
                        "large" -> styles += SpanStyle(fontSize = 1.2.em)
                        "small" -> styles += SpanStyle(fontSize = 0.83.em)
                    }
                    if (attrs["weight"] == "bold") styles += SpanStyle(fontWeight = FontWeight.Bold)
                    if (attrs["style"] == "italic") styles += SpanStyle(fontStyle = FontStyle.Italic)
                    val decorations = listOfNotNull(
                        TextDecoration.Underline.takeIf { attrs["underline"] == "single" },
                        TextDecoration.LineThrough.takeIf { attrs["strikethrough"] == "true" },
                    )
                    if (decorations.isNotEmpty()) styles += SpanStyle(textDecoration = TextDecoration.combine(decorations))
                }
            }
            var count = 0
            if (url != null) {
                pushLink(LinkAnnotation.Url(url, TextLinkStyles(SpanStyle(color = link, textDecoration = TextDecoration.Underline))))
                count++
            }
            for (s in styles) { pushStyle(s); count++ }
            opened.addLast(count)
        }
        if (pos < markup.length) append(unescape(markup.substring(pos)))
        while (opened.isNotEmpty()) repeat(opened.removeLast()) { pop() }
    }
}
