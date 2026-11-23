package scooper.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.LinkAnnotation
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class MarkdownLinkTest {
    private val style = MarkdownStyle(
        bodyColor = Color.Black,
        mutedColor = Color.Gray,
        linkColor = Color.Blue,
        codeBackgroundColor = Color.White,
    )

    private fun linkUrls(markdown: String): List<String> {
        val annotated = parseMarkdown(markdown, style)
        return annotated.getLinkAnnotations(0, annotated.length).map {
            (it.item as LinkAnnotation.Url).url
        }
    }

    @Test
    fun `markdown link produces one url annotation`() {
        assertEquals(listOf("https://x.com/release"), linkUrls("[t](https://x.com/release)"))
    }

    @Test
    fun `bare url produces one url annotation`() {
        assertEquals(listOf("https://x.com/raw"), linkUrls("see https://x.com/raw now"))
    }

    @Test
    fun `javascript scheme produces no link annotation`() {
        assertEquals(emptyList<String>(), linkUrls("[t](javascript:alert(1))"))
    }
}
