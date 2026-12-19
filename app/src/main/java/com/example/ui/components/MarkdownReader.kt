package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.example.integrations.CrossAppSyncModule
import com.example.integrations.DetectedEntity
import com.example.integrations.EntityType
import com.example.ui.theme.EditorialMonoFont
import com.example.ui.theme.EditorialSerifFont

private sealed class MarkdownBlock {
    data class Heading(val level: Int, val text: String) : MarkdownBlock()
    data class Quote(val text: String) : MarkdownBlock()
    data class CodeBlock(val language: String, val code: String) : MarkdownBlock()
    data class Bullet(val text: String) : MarkdownBlock()
    data class Paragraph(val text: String) : MarkdownBlock()
    data class Table(val rows: List<List<String>>) : MarkdownBlock()
}

private fun parseMarkdownBlocks(raw: String): List<MarkdownBlock> {
    if (raw.isBlank()) return emptyList()
    val lines = raw.lines()
    val blocks = mutableListOf<MarkdownBlock>()
    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trim()
        when {
            trimmed.startsWith("```") -> {
                val lang = trimmed.removePrefix("```").trim()
                val codeLines = mutableListOf<String>()
                i++
                while (i < lines.size && !lines[i].trim().startsWith("```")) {
                    codeLines.add(lines[i])
                    i++
                }
                blocks.add(MarkdownBlock.CodeBlock(lang, codeLines.joinToString("\n")))
            }
            com.example.domain.EditingTools.isTableRow(line) && i + 1 < lines.size &&
                com.example.domain.EditingTools.isTableDivider(lines[i + 1]) -> {
                val rows = mutableListOf(com.example.domain.EditingTools.splitRow(line))
                i += 2
                while (i < lines.size && com.example.domain.EditingTools.isTableRow(lines[i])) {
                    rows.add(com.example.domain.EditingTools.splitRow(lines[i]))
                    i++
                }
                blocks.add(MarkdownBlock.Table(rows))
                continue
            }
            trimmed.startsWith("### ") -> blocks.add(MarkdownBlock.Heading(3, trimmed.removePrefix("### ").trim()))
            trimmed.startsWith("## ") -> blocks.add(MarkdownBlock.Heading(2, trimmed.removePrefix("## ").trim()))
            trimmed.startsWith("# ") -> blocks.add(MarkdownBlock.Heading(1, trimmed.removePrefix("# ").trim()))
            trimmed.startsWith("> ") -> blocks.add(MarkdownBlock.Quote(trimmed.removePrefix("> ").trim()))
            trimmed.startsWith("- ") || trimmed.startsWith("* ") -> blocks.add(MarkdownBlock.Bullet(trimmed.drop(2).trim()))
            trimmed.isNotEmpty() -> blocks.add(MarkdownBlock.Paragraph(line))
        }
        i++
    }
    return blocks
}

/** Opens the note a `[[link]]` points to; provided by [MarkdownEntityReader]. */
private val LocalNoteLinkHandler = staticCompositionLocalOf<((String) -> Unit)?> { null }

@Composable
private fun renderInlineMarkdown(text: String): AnnotatedString {
    val primaryColor = MaterialTheme.colorScheme.primary
    val codeBg = MaterialTheme.colorScheme.surfaceVariant
    val linkHandler = LocalNoteLinkHandler.current
    val latestHandler by rememberUpdatedState(linkHandler)
    val linksEnabled = linkHandler != null
    return remember(text, primaryColor, codeBg, linksEnabled) {
        buildAnnotatedString {
            val tokenRegex = Regex("""(\[\[[^\[\]\n]+]]|\*\*[^*]+\*\*|\*[^*]+\*|`[^`]+`|\[[^\]]+\]\([^)]+\))""")
            var cursor = 0
            for (match in tokenRegex.findAll(text)) {
                if (match.range.first > cursor) {
                    append(text.substring(cursor, match.range.first))
                }
                val token = match.value
                when {
                    token.startsWith("[[") && token.endsWith("]]") -> {
                        val target = token.drop(2).dropLast(2).trim()
                        val linkStyle = SpanStyle(
                            color = primaryColor,
                            fontWeight = FontWeight.SemiBold,
                            background = primaryColor.copy(alpha = 0.08f),
                        )
                        if (linksEnabled) {
                            withLink(
                                LinkAnnotation.Clickable(
                                    tag = "note:$target",
                                    styles = TextLinkStyles(style = linkStyle),
                                    linkInteractionListener = { latestHandler?.invoke(target) },
                                )
                            ) { append(target) }
                        } else {
                            withStyle(linkStyle) { append(target) }
                        }
                    }
                    token.startsWith("**") && token.endsWith("**") -> {
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                            append(token.drop(2).dropLast(2))
                        }
                    }
                    token.startsWith("*") && token.endsWith("*") -> {
                        withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                            append(token.drop(1).dropLast(1))
                        }
                    }
                    token.startsWith("`") && token.endsWith("`") -> {
                        withStyle(
                            SpanStyle(
                                fontFamily = EditorialMonoFont,
                                background = codeBg,
                                color = primaryColor,
                            )
                        ) {
                            append(" ${token.drop(1).dropLast(1)} ")
                        }
                    }
                    token.startsWith("[") && token.contains("](") -> {
                        val label = token.substringAfter("[").substringBefore("](")
                        withStyle(
                            SpanStyle(
                                color = primaryColor,
                                textDecoration = TextDecoration.Underline,
                                fontWeight = FontWeight.Medium,
                            )
                        ) {
                            append(label)
                        }
                    }
                    else -> append(token)
                }
                cursor = match.range.last + 1
            }
            if (cursor < text.length) {
                append(text.substring(cursor))
            }
        }
    }
}

/**
 * Editorial Read-Only Markdown Viewer with 1-tap Copy Snippet blocks and
 * automatic Smart Entity action chips (Dial, SMS, Email, Open URL, Open Maps).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MarkdownEntityReader(
    bodyText: String,
    onCopySnippet: (String) -> Unit,
    onDialPhone: (String) -> Unit,
    onSmsPhone: (String) -> Unit,
    onSendEmail: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenCoordinates: (Double, Double) -> Unit,
    modifier: Modifier = Modifier,
    onOpenNoteLink: ((String) -> Unit)? = null,
) {
    CompositionLocalProvider(LocalNoteLinkHandler provides onOpenNoteLink) {
        MarkdownEntityReaderContent(
            bodyText = bodyText,
            onCopySnippet = onCopySnippet,
            onDialPhone = onDialPhone,
            onSmsPhone = onSmsPhone,
            onSendEmail = onSendEmail,
            onOpenUrl = onOpenUrl,
            onOpenCoordinates = onOpenCoordinates,
            modifier = modifier,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MarkdownEntityReaderContent(
    bodyText: String,
    onCopySnippet: (String) -> Unit,
    onDialPhone: (String) -> Unit,
    onSmsPhone: (String) -> Unit,
    onSendEmail: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenCoordinates: (Double, Double) -> Unit,
    modifier: Modifier = Modifier,
) {
    val blocks = remember(bodyText) { parseMarkdownBlocks(bodyText) }
    val entities = remember(bodyText) { CrossAppSyncModule.extractSmartEntities(bodyText) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("markdown_readonly_view"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (blocks.isEmpty()) {
            Text(
                text = "No text content yet. Switch to EDIT mode to start writing.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontStyle = FontStyle.Italic,
            )
        } else {
            blocks.forEachIndexed { idx, block ->
                when (block) {
                    is MarkdownBlock.Heading -> {
                        val style = when (block.level) {
                            1 -> MaterialTheme.typography.headlineSmall
                            2 -> MaterialTheme.typography.titleLarge
                            else -> MaterialTheme.typography.titleMedium
                        }
                        Text(
                            text = renderInlineMarkdown(block.text),
                            style = style.copy(fontFamily = EditorialSerifFont),
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(top = if (idx == 0) 0.dp else 6.dp),
                        )
                    }
                    is MarkdownBlock.Quote -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(IntrinsicSize.Min)
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                                .padding(end = 12.dp, top = 8.dp, bottom = 8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(4.dp)
                                    .fillMaxHeight()
                                    .background(MaterialTheme.colorScheme.primary)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = renderInlineMarkdown(block.text),
                                style = MaterialTheme.typography.bodyLarge.copy(fontStyle = FontStyle.Italic),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    is MarkdownBlock.CodeBlock -> {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                DisableSelection {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = block.language.ifBlank { "SNIPPET" }.uppercase(),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                        IconButton(
                                            onClick = { onCopySnippet(block.code) },
                                            modifier = Modifier.testTag("copy_snippet_$idx"),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.ContentCopy,
                                                contentDescription = "Copy snippet",
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = block.code,
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = EditorialMonoFont),
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                    is MarkdownBlock.Bullet -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(
                                text = "•",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(end = 10.dp),
                            )
                            Text(
                                text = renderInlineMarkdown(block.text),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                    is MarkdownBlock.Table -> MarkdownTable(block.rows)
                    is MarkdownBlock.Paragraph -> {
                        Text(
                            text = renderInlineMarkdown(block.text),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }

        // Quick-action chips are buttons, not note text: keep them out of text selection.
        DisableSelection {
            if (entities.isNotEmpty()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "QUICK ACTIONS DETECTED",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    entities.forEach { entity ->
                        EntityActionChips(
                            entity = entity,
                            onDialPhone = onDialPhone,
                            onSmsPhone = onSmsPhone,
                            onSendEmail = onSendEmail,
                            onOpenUrl = onOpenUrl,
                            onOpenCoordinates = onOpenCoordinates,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EntityActionChips(
    entity: DetectedEntity,
    onDialPhone: (String) -> Unit,
    onSmsPhone: (String) -> Unit,
    onSendEmail: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenCoordinates: (Double, Double) -> Unit,
) {
    when (entity.type) {
        EntityType.PHONE -> {
            AssistChip(
                onClick = { onDialPhone(entity.value) },
                label = { Text("Call ${entity.label}") },
                leadingIcon = { Icon(Icons.Default.Call, contentDescription = null, modifier = Modifier.size(16.dp)) },
                modifier = Modifier.testTag("entity_call_chip"),
            )
            AssistChip(
                onClick = { onSmsPhone(entity.value) },
                label = { Text("SMS") },
                leadingIcon = { Icon(Icons.Default.Sms, contentDescription = null, modifier = Modifier.size(16.dp)) },
                modifier = Modifier.testTag("entity_sms_chip"),
            )
        }
        EntityType.EMAIL -> {
            AssistChip(
                onClick = { onSendEmail(entity.value) },
                label = { Text(entity.label) },
                leadingIcon = { Icon(Icons.Default.Email, contentDescription = null, modifier = Modifier.size(16.dp)) },
                modifier = Modifier.testTag("entity_email_chip"),
            )
        }
        EntityType.URL -> {
            AssistChip(
                onClick = { onOpenUrl(entity.value) },
                label = { Text(entity.label) },
                leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp)) },
                modifier = Modifier.testTag("entity_url_chip"),
            )
        }
        EntityType.COORDINATES -> {
            val parts = entity.value.split(",")
            val lat = parts.getOrNull(0)?.toDoubleOrNull()
            val lng = parts.getOrNull(1)?.toDoubleOrNull()
            if (lat != null && lng != null) {
                AssistChip(
                    onClick = { onOpenCoordinates(lat, lng) },
                    label = { Text("Maps ${entity.label}") },
                    leadingIcon = { Icon(Icons.Default.Map, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    modifier = Modifier.testTag("entity_coords_chip"),
                )
            }
        }
    }
}

/** A Markdown table: header row in bold, scrolls sideways when wide. */
@Composable
private fun MarkdownTable(rows: List<List<String>>) {
    val cols = rows.maxOfOrNull { it.size } ?: 0
    androidx.compose.foundation.layout.Box(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(androidx.compose.foundation.rememberScrollState())
            .testTag("markdown_table"),
    ) {
        Column(
            Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, androidx.compose.foundation.shape.RoundedCornerShape(8.dp)),
        ) {
            rows.forEachIndexed { r, row ->
                Row(
                    Modifier.background(
                        if (r == 0) MaterialTheme.colorScheme.surfaceVariant else androidx.compose.ui.graphics.Color.Transparent,
                    ),
                ) {
                    (0 until cols).forEach { c ->
                        Text(
                            text = renderInlineMarkdown(row.getOrElse(c) { "" }),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (r == 0) androidx.compose.ui.text.font.FontWeight.SemiBold else null,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier
                                .widthIn(min = 72.dp, max = 220.dp)
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
                if (r < rows.lastIndex) androidx.compose.material3.HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}
