package scooper.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.MaterialTheme.colors
import androidx.compose.material.MaterialTheme.typography

import scooper.ui.icons.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import scooper.service.GitHubRelease
import scooper.ui.theme.*
import scooper.util.tr
import scooper.util.cursorHand
import scooper.util.formatDate
import scooper.util.safeBrowse
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

@Composable
fun DetailMetadataRow(label: String, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            label,
            modifier = Modifier.width(80.dp),
            style = typography.body2.copy(
                fontWeight = FontWeight.Medium,
                color = colors.textMuted,
            ),
        )
        Box(modifier = Modifier.weight(1f)) {
            content()
        }
    }
}

@Composable
fun ReleaseNoteCard(release: GitHubRelease) {
    val colors = MaterialTheme.colors
    val tag = release.tag_name.ifBlank { release.name ?: tr("Unknown") }
    val date = release.published_at?.let { parseIsoDate(it) }?.let { formatDate(it) }

    Column(
        modifier = Modifier.fillMaxWidth()
            .border(1.dp, colors.borderDefault, RoundedCornerShape(8.dp))
            .background(colors.backgroundHover.copy(alpha = 0.3f), RoundedCornerShape(8.dp))
            .padding(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .border(
                        BorderStroke(1.dp, colors.primary.copy(alpha = 0.3f)),
                        RoundedCornerShape(4.dp),
                    )
                    .background(colors.primarySubtle, RoundedCornerShape(4.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Text(
                    tag,
                    style = typography.overline.copy(
                        fontWeight = FontWeight.Bold,
                        color = colors.primary,
                    ),
                )
            }
            Spacer(Modifier.width(8.dp))
            if (date != null) {
                Text(
                    date,
                    style = typography.caption.copy(color = colors.textMuted),
                )
            }
            Spacer(Modifier.weight(1f))
            if (release.prerelease) {
                Text(
                    tr("pre-release"),
                    style = typography.overline.copy(color = colors.warningDefault),
                )
            }
            if (release.html_url.isNotBlank()) {
                Spacer(Modifier.width(4.dp))
                Tooltip(release.html_url, position = TooltipPosition.Top) {
                    Icon(
                        Lucide.ExternalLink,
                        tr("View on GitHub"),
                        modifier = Modifier.size(12.dp).cursorHand().clickable { safeBrowse(release.html_url) },
                        tint = colors.textMuted,
                    )
                }
            }
        }

        if (!release.body.isNullOrBlank()) {
            Spacer(Modifier.height(8.dp))
            val fullBody = release.body!!
            val collapsedLineCount = 5
            var expanded by remember { mutableStateOf(false) }
            var needsToggle by remember { mutableStateOf(false) }

            val annotatedBody = remember(fullBody) {
                parseMarkdown(fullBody, MarkdownStyle(
                    bodyColor = colors.textBody,
                    mutedColor = colors.textMuted,
                    linkColor = colors.primary,
                    codeBackgroundColor = colors.backgroundHover,
                ))
            }

            LinkContextArea {
                SelectableContainer {
                    LinkAwareText(
                        annotated = annotatedBody,
                        style = typography.body2,
                        maxLines = if (expanded) Int.MAX_VALUE else collapsedLineCount,
                        overflow = TextOverflow.Ellipsis,
                        onTextLayout = { result ->
                            if (!expanded) needsToggle = result.didOverflowHeight
                        },
                    )
                }
            }
            if (needsToggle || expanded) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val clipboardManager = LocalClipboardManager.current
                    Link(
                        text = if (expanded) tr("Show less") else tr("Show more"),
                        painter = null,
                        onClicked = { expanded = !expanded },
                    )
                    Text(
                        tr("Copy"),
                        style = typography.caption.copy(color = colors.primary),
                        modifier = Modifier.cursorHand().clickable {
                            clipboardManager.setText(AnnotatedString(fullBody))
                        },
                    )
                }
            }
        }
    }
}

private fun parseIsoDate(isoDate: String): LocalDateTime? {
    return try {
        LocalDateTime.ofInstant(Instant.parse(isoDate), ZoneId.systemDefault())
    } catch (_: Exception) {
        null
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
fun SelectableContainer(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier.pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.type == PointerEventType.Release && event.button == PointerButton.Secondary) {
                        event.changes.forEach { it.consume() }
                    }
                }
            }
        }
    ) {
        androidx.compose.foundation.text.selection.SelectionContainer {
            content()
        }
    }
}
