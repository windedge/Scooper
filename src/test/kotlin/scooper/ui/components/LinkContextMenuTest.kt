package scooper.ui.components

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

class LinkContextMenuTest {
    private fun url(url: String, start: Int, end: Int) =
        AnnotatedString.Range<LinkAnnotation>(LinkAnnotation.Url(url), start, end)

    private fun clickable(tag: String, start: Int, end: Int) =
        AnnotatedString.Range<LinkAnnotation>(LinkAnnotation.Clickable(tag, null, null), start, end)

    @Test
    fun `offset inside url annotation returns the link`() {
        val annotations = listOf(url("https://x.com/a", 0, 5))
        assertEquals(
            "https://x.com/a",
            (linkAt(annotations, 2) as LinkAnnotation.Url).url,
        )
    }

    @Test
    fun `offset at start is included and offset at end is excluded`() {
        val annotations = listOf(url("https://x.com/a", 4, 9))
        assertEquals("https://x.com/a", (linkAt(annotations, 4) as LinkAnnotation.Url).url)
        assertNull(linkAt(annotations, 9))
        assertNull(linkAt(annotations, 3))
    }

    @Test
    fun `adjacent links do not overlap at their shared boundary`() {
        val annotations = listOf(url("https://x.com/a", 0, 5), url("https://x.com/b", 5, 10))
        assertEquals("https://x.com/a", (linkAt(annotations, 4) as LinkAnnotation.Url).url)
        assertEquals("https://x.com/b", (linkAt(annotations, 5) as LinkAnnotation.Url).url)
        assertNull(linkAt(listOf(url("https://x.com/a", 0, 5)), 5))
    }

    @Test
    fun `clickable annotations are ignored`() {
        val annotations = listOf(clickable("action", 0, 5))
        assertNull(linkAt(annotations, 2))
    }

    @Test
    fun `clickable annotation does not shadow an overlapping url`() {
        val annotations = listOf(
            clickable("action", 0, 8),
            url("https://x.com/a", 2, 5),
        )
        assertEquals("https://x.com/a", (linkAt(annotations, 3) as LinkAnnotation.Url).url)
    }

    @Test
    fun `empty annotations return null`() {
        assertNull(linkAt(emptyList<AnnotatedString.Range<LinkAnnotation>>(), 0))
    }

    @Test
    fun `link text contributes to the native context menu without consuming input`() {
        val source = File("src/main/kotlin/scooper/ui/components/LinkContextMenu.kt").readText()
        assertTrue(source.contains("ContextMenuDataProvider("))
        assertTrue(source.contains("LocalLinkHit"))
        assertTrue(source.contains("fun LinkContextArea("))
        assertFalse(source.contains("ContextMenuArea("))
        assertTrue(source.contains("ContextMenuItem("))
        assertTrue(source.contains("PointerEventPass.Initial"))
        assertTrue(source.contains("copy link", ignoreCase = true))
        assertFalse(source.contains("DropdownMenu"))
        assertFalse(source.contains(".consume()"))
    }

    @Test
    fun `link area hides disabled text context menu items`() {
        val source = File("src/main/kotlin/scooper/ui/components/LinkContextMenu.kt").readText()
        assertTrue(source.contains("import androidx.compose.foundation.text.LocalTextContextMenu"))
        assertTrue(source.contains("import androidx.compose.foundation.text.TextContextMenu"))
        assertTrue(source.contains("LocalTextContextMenu provides TextContextMenu.HideDisabledMenuItems"))
        val providers = Regex(
            "CompositionLocalProvider\\((.*?)\\) \\{",
            RegexOption.DOT_MATCHES_ALL,
        ).find(source)?.groupValues?.get(1)
            ?: error("CompositionLocalProvider not found in LinkContextArea")
        assertTrue(providers.contains("LocalTextContextMenu"))
        assertTrue(providers.contains("LocalLinkHit"))
    }

    @Test
    fun `items lambda copies the url recorded by the text press handler`() {
        val source = File("src/main/kotlin/scooper/ui/components/LinkContextMenu.kt").readText()
        val itemsBody = Regex(
            "items\\s*=\\s*\\{(.*?)\\n\\s*\\},",
            RegexOption.DOT_MATCHES_ALL,
        ).find(source)?.groupValues?.get(1)
            ?: error("ContextMenuDataProvider items lambda not found")
        assertTrue(itemsBody.contains("hit.url"))
        assertTrue(itemsBody.contains("Copy link"))
        assertFalse(itemsBody.contains("lastPressPosition"))
        assertTrue(source.contains("hit?.url = layoutRef.value?.let"))
        assertFalse(source.contains("mutableStateOf<TextLayoutResult"))
        assertTrue(source.contains("var value: TextLayoutResult?"))
    }
}
