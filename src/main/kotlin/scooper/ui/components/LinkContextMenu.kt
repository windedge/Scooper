package scooper.ui.components

import androidx.compose.foundation.ContextMenuDataProvider
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.text.LocalTextContextMenu
import androidx.compose.foundation.text.TextContextMenu
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import scooper.util.tr

internal class LinkHit {
    var url: String? = null
}

internal val LocalLinkHit = compositionLocalOf<LinkHit?> { null }

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LinkContextArea(content: @Composable () -> Unit) {
    val hit = remember { LinkHit() }
    val clipboard = LocalClipboardManager.current
    CompositionLocalProvider(
        LocalTextContextMenu provides TextContextMenu.HideDisabledMenuItems,
        LocalLinkHit provides hit,
    ) {
        ContextMenuDataProvider(
            items = {
                listOfNotNull(
                    hit.url?.let { u ->
                        ContextMenuItem(tr("Copy link")) {
                            clipboard.setText(AnnotatedString(u))
                        }
                    },
                )
            },
        ) { content() }
    }
}

internal fun linkAt(
    annotations: List<AnnotatedString.Range<LinkAnnotation>>,
    offset: Int,
): LinkAnnotation.Url? {
    for (range in annotations) {
        val item = range.item
        if (item is LinkAnnotation.Url && offset >= range.start && offset < range.end) {
            return item
        }
    }
    return null
}

internal fun linkAtPosition(
    textLayoutResult: TextLayoutResult,
    annotated: AnnotatedString,
    position: Offset,
): String? {
    val offset = textLayoutResult.getOffsetForPosition(position)
    if (offset < 0 || offset >= annotated.length) return null
    return linkAt(annotated.getLinkAnnotations(offset, offset + 1), offset)?.url
}

@Composable
fun LinkAwareText(
    annotated: AnnotatedString,
    modifier: Modifier = Modifier,
    style: TextStyle = androidx.compose.material.LocalTextStyle.current,
    fontFamily: FontFamily? = null,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
) {
    val hit = LocalLinkHit.current
    val layoutRef = remember { object { var value: TextLayoutResult? = null } }
    val pressRef = remember { object { var value: Offset? = null } }

    Text(
        text = annotated,
        modifier = modifier.then(
            Modifier.pointerInput(annotated) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.type == PointerEventType.Press &&
                            event.buttons.isSecondaryPressed
                        ) {
                            pressRef.value = event.changes.first().position
                            hit?.url = layoutRef.value?.let { linkAtPosition(it, annotated, pressRef.value!!) }
                        }
                    }
                }
            }
        ),
        fontFamily = fontFamily,
        softWrap = softWrap,
        maxLines = maxLines,
        overflow = overflow,
        onTextLayout = {
            layoutRef.value = it
            onTextLayout?.invoke(it)
        },
        style = style,
    )
}
