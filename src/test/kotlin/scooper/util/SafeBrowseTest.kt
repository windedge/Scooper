package scooper.util

import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.NullAndEmptySource
import org.junit.jupiter.params.provider.ValueSource
import org.junit.jupiter.api.Test

class SafeBrowseTest {

    @ParameterizedTest
    @ValueSource(strings = ["file:///C:/x", "javascript:alert(1)", "https://a.com/x y", "ftp://a.com"])
    fun `safeBrowse rejects unsupported or malformed urls`(url: String) {
        assertFalse(safeBrowse(url))
    }

    @ParameterizedTest
    @NullAndEmptySource
    fun `safeBrowse rejects blank urls`(url: String?) {
        assertFalse(safeBrowse(url))
    }

    @Test
    fun `safeBrowse does not throw for a normal http url even without a desktop`() {
        val result = assertDoesNotThrow<Boolean> { safeBrowse("https://a.com") }
        assertNotNull(result)
    }
}
