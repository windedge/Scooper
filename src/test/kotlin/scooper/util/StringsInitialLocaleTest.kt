package scooper.util

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Locale

/** Startup localization tests based on the initial-instance factory, not process-global state. */
class StringsInitialLocaleTest {

    @Test
    fun `initialGettext has no language tag`() {
        val tag = initialGettext().locale.toLanguageTag()

        assertTrue(
            tag == "und" || tag == Locale.ROOT.toLanguageTag(),
            "initial instance must be untagged, got $tag",
        )
        assertNotEquals(Locale.getDefault().toLanguageTag(), tag)
        assertNotEquals("en", tag)
        assertNotEquals("zh-CN", tag)
    }

    @Test
    fun `update loads the Chinese catalog`() {
        try {
            Strings.update(Locale.SIMPLIFIED_CHINESE)
            assertEquals("设置", tr("Settings"))
        } finally {
            Strings.update(Locale.ENGLISH)
        }
    }

    @Test
    fun `repeated update for same locale keeps same instance`() {
        Strings.update(Locale.ENGLISH)
        val instance = Strings.current

        Strings.update(Locale.ENGLISH)

        assertSame(instance, Strings.current)
    }
}
