package scooper.util

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.util.Locale

class LocalizedCatalogEncodingTest {
    @Test
    fun `escaped catalogs decode to the original translations`() {
        assertEquals("\u65e0\u7ed3\u679c", loadLocale(Locale.SIMPLIFIED_CHINESE).tr("No Results"))
        assertEquals("\u7121\u7d50\u679c", loadLocale(Locale.TRADITIONAL_CHINESE).tr("No Results"))
    }
}
