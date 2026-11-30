package scooper.util

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.NullAndEmptySource
import org.junit.jupiter.params.provider.ValueSource
import org.junit.jupiter.api.Test
import java.net.URI

private class RecordingBrowseOpener {
    val uris = mutableListOf<URI>()
    val callCount: Int get() = uris.size

    fun record(uri: URI) {
        uris.add(uri)
    }
}

class SafeBrowseTest {
    private lateinit var originalBrowseOpener: (URI) -> Unit
    private lateinit var opener: RecordingBrowseOpener

    @BeforeEach
    fun setUp() {
        originalBrowseOpener = browseOpener
        opener = RecordingBrowseOpener()
        browseOpener = opener::record
    }

    @AfterEach
    fun tearDown() {
        browseOpener = originalBrowseOpener
    }

    @ParameterizedTest
    @ValueSource(strings = ["file:///C:/x", "javascript:alert(1)", "https://a.com/x y", "ftp://a.com"])
    fun `safeBrowse rejects unsupported or malformed urls`(url: String) {
        assertFalse(safeBrowse(url))
        assertEquals(0, opener.callCount)
    }

    @ParameterizedTest
    @NullAndEmptySource
    fun `safeBrowse rejects blank urls`(url: String?) {
        assertFalse(safeBrowse(url))
        assertEquals(0, opener.callCount)
    }

    @Test
    fun `safeBrowse opens a normal http url through the browse opener`() {
        val result = assertDoesNotThrow<Boolean> { safeBrowse("https://example.com") }
        assertTrue(result)
        assertEquals(1, opener.callCount)
        assertEquals(URI.create("https://example.com"), opener.uris.single())
    }
}
