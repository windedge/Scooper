package scooper.ui

import com.formdev.flatlaf.ui.FlatNativeWindowsLibrary
import com.formdev.flatlaf.util.SystemInfo
import org.slf4j.LoggerFactory
import java.awt.Window

interface TitleBarTheme {
    fun apply(window: Window?, dark: Boolean)
}

private val logger = LoggerFactory.getLogger("TitleBarTheme")

/** Applies dark mode to the native Windows title bar via DWM.
 * FlatNativeWindowsLibrary is internal, undocumented FlatLaf API; recheck symbols when upgrading FlatLaf (pinned to 3.7 in libs.versions.toml). */
class WindowsTitleBarTheme : TitleBarTheme {
    override fun apply(window: Window?, dark: Boolean) {
        runCatching {
            if (!SystemInfo.isWindows) return@runCatching
            if (!FlatNativeWindowsLibrary.isLoaded()) {
                logger.debug("Skip native title bar theme: FlatNativeWindowsLibrary is not loaded")
                return@runCatching
            }
            if (window == null) {
                logger.debug("Skip native title bar theme: no window")
                return@runCatching
            }
            val hwnd = FlatNativeWindowsLibrary.getHWND(window)
            if (hwnd == 0L) {
                logger.debug("Skip native title bar theme: null HWND")
                return@runCatching
            }
            FlatNativeWindowsLibrary.dwmSetWindowAttributeBOOL(
                hwnd,
                FlatNativeWindowsLibrary.DWMWA_USE_IMMERSIVE_DARK_MODE,
                dark,
            )
        }.onFailure { logger.warn("Failed to set native title bar theme", it) }
    }
}

var titleBarTheme: TitleBarTheme = WindowsTitleBarTheme()
