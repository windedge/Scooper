package scooper.util

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.LinkInteractionListener
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration

internal val URL_REGEX = Regex("""https?://[^\s<>"'`\u001B\u3000-\u303F\uFF00-\uFFEF]+""")

private val trailingPunctuation = setOf('.', ',', ';', ':', '!', '?', ')', ']', '}', '"', '\'')

private fun trimTrailingPunctuation(url: String): String {
    var end = url.length
    while (end > 0) {
        val char = url[end - 1]
        if (char !in trailingPunctuation) break
        when (char) {
            ')', ']', '}' -> {
                val opener = when (char) {
                    ')' -> '('
                    ']' -> '['
                    else -> '{'
                }
                val candidate = url.substring(0, end)
                if (candidate.count { it == opener } >= candidate.count { it == char }) break
            }
        }
        end--
    }
    return url.substring(0, end)
}

fun extractUrls(text: String): List<Pair<IntRange, String>> =
    URL_REGEX.findAll(text).mapNotNull { match ->
        val url = trimTrailingPunctuation(match.value)
        if (url.isEmpty()) null else (match.range.first..(match.range.first + url.length - 1)) to url
    }.toList()

fun AnnotatedString.Builder.appendLinkified(text: String, linkStyle: SpanStyle? = null) {
    val style = linkStyle ?: SpanStyle(
        color = Color(0xFF3B82F6),
        textDecoration = TextDecoration.Underline,
    )
    var cursor = 0
    extractUrls(text).forEach { (range, url) ->
        if (range.first > cursor) append(text.substring(cursor, range.first))
        pushLink(
            LinkAnnotation.Url(
                url = url,
                styles = TextLinkStyles(style = style),
                linkInteractionListener = LinkInteractionListener { safeBrowse(url) },
            ),
        )
        append(url)
        pop()
        cursor = range.last + 1
    }
    if (cursor < text.length) append(text.substring(cursor))
}

fun linkify(text: String, linkStyle: SpanStyle? = null): AnnotatedString =
    buildAnnotatedString { appendLinkified(text, linkStyle) }
