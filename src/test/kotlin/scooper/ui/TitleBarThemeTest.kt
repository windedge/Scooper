package scooper.ui

import kotlin.test.Test

class TitleBarThemeTest {

    @Test
    fun `Windows implementation apply is safe without a window`() {
        WindowsTitleBarTheme().apply(null, dark = true)
    }
}
