package scooper.util

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.slf4j.LoggerFactory
import java.awt.Desktop
import java.awt.HeadlessException
import java.io.File
import java.io.IOException
import java.net.URI
import java.nio.file.Files
import java.util.Locale

private val miscLogger = LoggerFactory.getLogger("scooper.util.misc")

/** Locale-aware file size; see [formatFileSize] for thresholds and units. */
fun Double.readableSize(locale: Locale = currentLocale()): String = formatFileSize(this, locale)

/** Locale-aware file size; see [formatFileSize] for thresholds and units. */
fun Long.readableSize(locale: Locale = currentLocale()): String = formatFileSize(this, locale)

fun File.dirSize(noFollowLink: Boolean = true): Long {
    var treeWalk = this.walkTopDown()
    if (noFollowLink) {
        treeWalk = treeWalk.onEnter {
            !Files.isSymbolicLink(it.toPath()) &&
                    it.toPath().parent.toRealPath() == it.toPath().toRealPath().parent.toRealPath()
        }
    }
    return treeWalk.filter { it.isFile }.map { it.length() }.sum()
}

fun JsonObject.getString(key: String): String {
    return when (val element = this[key]) {
        null, is JsonNull -> ""
        is JsonPrimitive -> element.content
        // Non-primitive values (nested objects like license) - keep raw JSON text
        else -> element.toString()
    }
}

@Suppress("unused")
fun removeAnsiColor(text: String): String {
    val ansiEscapeRegex = "\u001B\\[[0-9;]*[mK]".toRegex()
    return text.replace(ansiEscapeRegex, "")
}

fun parseAnsiColors(
    text: String,
    segmentTransform: (AnnotatedString.Builder.(String) -> Unit)? = null,
): AnnotatedString {
    val regex = "\u001B\\[([0-9;]*)m".toRegex()
    var lastIndex = 0
    var currentColor = Color.Unspecified

    return buildAnnotatedString {
        regex.findAll(text).forEach { matchResult ->
            val index = matchResult.range.first
            // Append the text from the previous match to this match
            withStyle(SpanStyle(color = currentColor)) {
                val segment = text.substring(lastIndex, index)
                if (segmentTransform != null) segmentTransform(segment) else append(segment)
            }

            // Parse the ANSI color code and update the current color
            val ansiCode = matchResult.groups[1]?.value
            currentColor = ansiCode?.let { ansiColorToComposeColor(it) } ?: Color.Unspecified

            // Update the last index to the end position of the current match
            lastIndex = matchResult.range.last + 1
        }
        // Append all text after the last ANSI sequence
        withStyle(SpanStyle(color = currentColor)) {
            val segment = text.substring(lastIndex)
            if (segmentTransform != null) segmentTransform(segment) else append(segment)
        }
    }
}

fun parseAnsiColorsLinkified(raw: String): AnnotatedString =
    parseAnsiColors(raw) { appendLinkified(it) }


fun ansiColorToComposeColor(ansiCode: String): Color {
    return when (ansiCode) {
        "30" -> Color.Black
        "31" -> Color.Red.copy(red = 0.8f, green = 0f, blue = 0f)
        "32" -> Color.Green.copy(red = 0f, green = 0.8f, blue = 0f)
        "33" -> Color.Yellow.copy(red = 0.8f, green = 0.8f, blue = 0f)
        "34" -> Color.Blue.copy(red = 0f, green = 0f, blue = 0.8f)
        "35" -> Color.Magenta.copy(red = 0.8f, green = 0f, blue = 0.8f)
        "36" -> Color.Cyan.copy(red = 0f, green = 0.8f, blue = 0.8f)
        "37" -> Color.White.copy(red = 0.9f, green = 0.9f, blue = 0.9f)
        "90" -> Color.DarkGray.copy(red = 0.3f, green = 0.3f, blue = 0.3f)
        "97" -> Color.LightGray.copy(red = 0.7f, green = 0.7f, blue = 0.7f)
        else -> Color.Unspecified
    }
}

internal var browseOpener: (URI) -> Unit = { Desktop.getDesktop().browse(it) }

fun safeBrowse(url: String?): Boolean {
    if (url.isNullOrBlank()) return false
    try {
        val uri = URI.create(url)
        if (uri.scheme !in listOf("http", "https")) return false
        browseOpener(uri)
        return true
    } catch (e: IllegalArgumentException) {
        miscLogger.warn("Invalid URL: $url", e)
    } catch (e: HeadlessException) {
        miscLogger.warn("No desktop available for URL: $url", e)
    } catch (e: UnsupportedOperationException) {
        miscLogger.warn("Browsing is unsupported for URL: $url", e)
    } catch (e: IOException) {
        miscLogger.warn("Failed to open URL: $url", e)
    }
    return false
}