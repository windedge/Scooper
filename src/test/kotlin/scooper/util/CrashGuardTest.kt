package scooper.util

import java.io.ByteArrayOutputStream
import java.io.PrintStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.expect

class CrashGuardTest {

    private val originalHandler = Thread.getDefaultUncaughtExceptionHandler()
    private val originalAwtHandlerProperty = System.getProperty("sun.awt.exception.handler")

    @AfterTest
    fun restoreHandler() {
        Thread.setDefaultUncaughtExceptionHandler(originalHandler)
        if (originalAwtHandlerProperty == null) {
            System.clearProperty("sun.awt.exception.handler")
        } else {
            System.setProperty("sun.awt.exception.handler", originalAwtHandlerProperty)
        }
    }

    // ---------------------------------------------------------------

    @Test
    fun `format includes thread name and exception message`() {
        val thread = Thread("AWT-EventQueue-0")
        val throwable = IllegalStateException("cannot open system clipboard")

        val line = formatUncaughtException(thread, throwable)

        assertEquals(
            "Uncaught exception on AWT-EventQueue-0: cannot open system clipboard",
            line,
        )
    }

    @Test
    fun `format falls back to exception class name when message is null`() {
        val line = formatUncaughtException(Thread("t"), RuntimeException())

        assertEquals("Uncaught exception on t: java.lang.RuntimeException", line)
    }

    @Test
    fun `install sets the default uncaught exception handler`() {
        installCrashGuards()

        val handler = Thread.getDefaultUncaughtExceptionHandler()
        assertNotNull(handler, "a global handler must exist after the earliest main installation")
    }

    @Test
    fun `install registers awt event thread handler class via system property`() {
        installCrashGuards()

        assertEquals(
            "scooper.util.AwtEventThreadExceptionHandler",
            System.getProperty("sun.awt.exception.handler"),
            "AWT instantiates by property value: it must be the new class name",
        )
    }

    @Test
    fun `installed handler logs to stderr without throwing or killing the thread`() {
        installCrashGuards()
        val handler = Thread.getDefaultUncaughtExceptionHandler()!!
        val stderr = ByteArrayOutputStream()
        val originalErr = System.err
        System.setErr(PrintStream(stderr))
        try {
            // The handler must not throw: that would defeat the last-resort guard.
            handler.uncaughtException(Thread("paste-edt"), IllegalStateException("boom"))
        } finally {
            System.setErr(originalErr)
        }

        val output = stderr.toString()
        assertTrue(
            output.contains("Uncaught exception on paste-edt: boom"),
            "thread name and exception message must be logged, output: $output",
        )
        assertTrue(
            output.contains("java.lang.IllegalStateException"),
            "full stack trace must be printed, output: $output",
        )
    }

    @Test
    fun `reinstall overwrites previous handler so main keeps the last one`() {
        val sentinel = Thread.UncaughtExceptionHandler { _, _ -> }
        Thread.setDefaultUncaughtExceptionHandler(sentinel)

        installCrashGuards()

        val handler = Thread.getDefaultUncaughtExceptionHandler()
        assertNotNull(handler, "reinstallation must replace the old handler")
        assertTrue(handler !== sentinel, "reinstallation must replace the old handler")
    }

    // ---------------------------------------------------------------
    // AWT EDT fallback: AWT reads sun.awt.exception.handler via reflection
    // ---------------------------------------------------------------

    @Test
    fun `AwtEventThreadExceptionHandler can be instantiated with throwable constructor`() {
        // AWT invokes the single-Throwable constructor by reflection.
        val handler = AwtEventThreadExceptionHandler(IllegalStateException("edt-boom"))

        assertNotNull(handler)
    }

    @Test
    fun `AwtEventThreadExceptionHandler handle logs and returns without throwing`() {
        val handler = AwtEventThreadExceptionHandler(IllegalStateException("edt-boom"))
        val stderr = ByteArrayOutputStream()
        val originalErr = System.err
        System.setErr(PrintStream(stderr))
        try {
            handler.handle(RuntimeException("paste failed"))
        } finally {
            System.setErr(originalErr)
        }

        val output = stderr.toString()
        expect("Uncaught exception on AWT-EventQueue-0: paste failed") {
            formatUncaughtException(Thread("AWT-EventQueue-0"), RuntimeException("paste failed"))
        }
        assertTrue(
            output.contains("Uncaught exception on"),
            "handle must reuse the shared log format, output: $output",
        )
        assertTrue(
            output.contains("java.lang.RuntimeException"),
            "handle must print the full stack, output: $output",
        )
    }
}
