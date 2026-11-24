package scooper.util

import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.style.TextDecoration
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource
import org.junit.jupiter.api.Test
import java.util.stream.Stream

class LinkifyTest {

    companion object {
        @JvmStatic
        fun cases(): Stream<Arguments> = Stream.of(
            Arguments.of("\"homepage\": \"https://roomy.krezio.xyz\",", "https://roomy.krezio.xyz"),
            Arguments.of(
                "https://github.com/x/y/releases/download/v1/a.zip#/dl.7z",
                "https://github.com/x/y/releases/download/v1/a.zip#/dl.7z",
            ),
            Arguments.of(
                "see https://en.wikipedia.org/wiki/A_(tool) now",
                "https://en.wikipedia.org/wiki/A_(tool)",
            ),
            Arguments.of("(https://a.com)", "https://a.com"),
            Arguments.of("https://a.com/x\u3002\u4e0b\u4e00\u53e5", "https://a.com/x"),
            Arguments.of("https://a.com/f\u001B[0m", "https://a.com/f"),
            Arguments.of("https://a.com/a.,;!?)]}\"'", "https://a.com/a"),
            Arguments.of("https://a.com/x)", "https://a.com/x"),
        )
    }

    @ParameterizedTest
    @MethodSource("cases")
    fun `extractUrls trims surrounding punctuation but keeps the URL body`(input: String, expected: String) {
        val matches = extractUrls(input)
        assertEquals(1, matches.size, input)
        val (range, url) = matches.single()
        assertEquals(expected, url, input)
        assertEquals(expected, input.substring(range), input)
    }

    @ParameterizedTest
    @ValueSource(strings = ["sk-abc123", "file:///C:/x", "javascript:alert(1)", "no link here"])
    fun `extractUrls ignores non http urls`(input: String) {
        assertEquals(emptyList<Pair<IntRange, String>>(), extractUrls(input))
    }

    @Test
    fun `extractUrls returns separate ordered ranges for multiple urls`() {
        val text = "go https://a.com/one then https://b.com/two"
        val matches = extractUrls(text)
        assertEquals(2, matches.size)
        assertEquals("https://a.com/one", matches[0].second)
        assertEquals("https://b.com/two", matches[1].second)
        assertEquals(text.indexOf("https://a.com/one"), matches[0].first.first)
        assertEquals(text.indexOf("https://b.com/two"), matches[1].first.first)
    }

    @Test
    fun `linkify creates one annotation per url with the trimmed text`() {
        val text = "see https://a.com/a, and https://b.com/b#/dl.7z"
        val annotated = linkify(text)
        val annotations = annotated.getLinkAnnotations(0, annotated.length)
        assertEquals(2, annotations.size)
        val urls = annotations.map { (it.item as LinkAnnotation.Url).url }
        assertEquals(listOf("https://a.com/a", "https://b.com/b#/dl.7z"), urls)
        urls.forEach { url ->
            val annotation = annotations.first { (it.item as LinkAnnotation.Url).url == url }
            assertEquals(url, text.substring(annotation.start, annotation.end))
        }
    }

    @Test
    fun `linkify installs a click listener and the default underline style`() {
        val annotated = linkify("https://a.com")
        val link = annotated.getLinkAnnotations(0, annotated.length).single().item as LinkAnnotation.Url
        assertNotNull(link.linkInteractionListener)
        assertEquals(TextDecoration.Underline, link.styles?.style?.textDecoration)
    }

    @Test
    fun `linkify keeps the full text unchanged`() {
        val text = "prefix https://a.com/x, suffix"
        assertEquals(text, linkify(text).text)
    }
}
