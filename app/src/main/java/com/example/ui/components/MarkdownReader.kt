package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material3.AssistChip
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.example.domain.EditingTools
import com.example.domain.RichMarkdown
import com.example.integrations.CrossAppSyncModule
import com.example.integrations.DetectedEntity
import com.example.integrations.EntityType
import com.example.ui.theme.EditorialMonoFont
import com.example.ui.theme.EditorialSerifFont
import com.example.ui.theme.LocalIsDarkTheme
import com.example.ui.theme.LocalNoteTypography
import com.example.ui.theme.withNoteTypography
import kotlin.math.roundToInt

/** Opens the note a `[[link]]` points to; provided by [MarkdownEntityReader]. */
private val LocalNoteLinkHandler = staticCompositionLocalOf<((String) -> Unit)?> { null }
private val LocalUrlLinkHandler = staticCompositionLocalOf<((String) -> Unit)?> { null }

internal fun highlightBgColor(isDark: Boolean): Color =
    if (isDark) Color(0x55F2C94C) else Color(0x66FDE047)

/** Builds an [AnnotatedString] from structured [RichMarkdown.RichSpan]s (used by both reader and rich editor). */
internal fun buildRichAnnotatedString(
    spans: List<RichMarkdown.RichSpan>,
    primaryColor: Color,
    codeBg: Color,
    highlightBg: Color,
    onOpenNoteLink: ((String) -> Unit)? = null,
    onOpenUrl: ((String) -> Unit)? = null,
    forceStrike: Boolean = false,
    strongFontWeight: FontWeight = FontWeight.Bold,
): AnnotatedString = buildAnnotatedString {
    for (span in spans) {
        if (span.text.isEmpty()) continue
        if (span.noteLink != null) {
            val target = span.noteLink
            val linkStyle = SpanStyle(
                color = primaryColor,
                fontWeight = FontWeight.SemiBold,
                background = primaryColor.copy(alpha = 0.10f),
            )
            if (onOpenNoteLink != null) {
                withLink(
                    LinkAnnotation.Clickable(
                        tag = "note:$target",
                        styles = TextLinkStyles(style = linkStyle),
                        linkInteractionListener = { onOpenNoteLink(target) },
                    ),
                ) { append(span.text) }
            } else {
                withStyle(linkStyle) { append(span.text) }
            }
            continue
        }

        val marks = span.marks
        val decorations = buildList {
            if (RichMarkdown.InlineMark.UNDERLINE in marks || span.linkUrl != null) add(TextDecoration.Underline)
            if (RichMarkdown.InlineMark.STRIKE in marks || forceStrike) add(TextDecoration.LineThrough)
        }
        val textDeco = when {
            decorations.isEmpty() -> TextDecoration.None
            decorations.size == 1 -> decorations[0]
            else -> TextDecoration.combine(decorations)
        }
        val isCode = RichMarkdown.InlineMark.CODE in marks
        val isHighlight = RichMarkdown.InlineMark.HIGHLIGHT in marks
        val style = SpanStyle(
            fontWeight = when {
                RichMarkdown.InlineMark.BOLD in marks -> strongFontWeight
                span.linkUrl != null -> FontWeight.Medium
                else -> null
            },
            fontStyle = if (RichMarkdown.InlineMark.ITALIC in marks) FontStyle.Italic else null,
            textDecoration = textDeco,
            fontFamily = if (isCode) EditorialMonoFont else null,
            color = when {
                isCode || span.linkUrl != null -> primaryColor
                else -> Color.Unspecified
            },
            background = when {
                isCode -> codeBg
                isHighlight -> highlightBg
                else -> Color.Unspecified
            },
        )
        val url = span.linkUrl
        if (url != null && onOpenUrl != null) {
            withLink(
                LinkAnnotation.Clickable(
                    tag = "url:$url",
                    styles = TextLinkStyles(style = style),
                    linkInteractionListener = { onOpenUrl(url) },
                ),
            ) { append(span.text) }
        } else {
            withStyle(style) { append(span.text) }
        }
    }
}

@Composable
private fun renderInlineSpans(spans: List<RichMarkdown.RichSpan>, forceStrike: Boolean = false): AnnotatedString {
    val primaryColor = MaterialTheme.colorScheme.primary
    val codeBg = MaterialTheme.colorScheme.surfaceVariant
    val isDark = LocalIsDarkTheme.current
    val noteTypo = LocalNoteTypography.current
    val highlightBg = highlightBgColor(isDark)
    val noteLinkHandler = LocalNoteLinkHandler.current
    val urlLinkHandler = LocalUrlLinkHandler.current
    val latestNoteHandler by rememberUpdatedState(noteLinkHandler)
    val latestUrlHandler by rememberUpdatedState(urlLinkHandler)
    val noteLinksEnabled = noteLinkHandler != null
    val urlsEnabled = urlLinkHandler != null
    return remember(spans, primaryColor, codeBg, highlightBg, noteLinksEnabled, urlsEnabled, forceStrike, noteTypo.strongFontWeight) {
        buildRichAnnotatedString(
            spans = spans,
            primaryColor = primaryColor,
            codeBg = codeBg,
            highlightBg = highlightBg,
            onOpenNoteLink = if (noteLinksEnabled) ({ latestNoteHandler?.invoke(it) }) else null,
            onOpenUrl = if (urlsEnabled) ({ latestUrlHandler?.invoke(it) }) else null,
            forceStrike = forceStrike,
            strongFontWeight = noteTypo.strongFontWeight,
        )
    }
}

@Composable
private fun renderInlineSpansHighlighted(
    spans: List<RichMarkdown.RichSpan>,
    find: NoteFindState,
    startGlobalIndex: Int,
    forceStrike: Boolean = false,
): AnnotatedString {
    val base = renderInlineSpans(spans, forceStrike)
    val isDark = LocalIsDarkTheme.current
    return remember(base, find, startGlobalIndex, isDark) {
        applyFindHighlights(base, find, startGlobalIndex, isDark).first
    }
}

@Composable
private fun renderInlineMarkdown(
    text: String,
    find: NoteFindState = NoteFindState(),
    startGlobalIndex: Int = 0,
): AnnotatedString {
    val spans = remember(text) { RichMarkdown.parseInlineSpans(text) }
    return renderInlineSpansHighlighted(spans, find, startGlobalIndex)
}

/**
 * Editorial Read-Only Markdown Viewer supporting headings (H1–H6), bold, italic, underline,
 * strikethrough, highlight, inline code, links, [[note links]], bullets, numbered lists,
 * checkboxes, blockquotes, fenced code snippets, tables, horizontal dividers, and Smart Entities.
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
    findStartIndex: Int = 0,
    onActiveFindY: ((Int) -> Unit)? = null,
) {
    CompositionLocalProvider(
        LocalNoteLinkHandler provides onOpenNoteLink,
        LocalUrlLinkHandler provides onOpenUrl,
    ) {
        MarkdownEntityReaderContent(
            bodyText = bodyText,
            onCopySnippet = onCopySnippet,
            onDialPhone = onDialPhone,
            onSmsPhone = onSmsPhone,
            onSendEmail = onSendEmail,
            onOpenUrl = onOpenUrl,
            onOpenCoordinates = onOpenCoordinates,
            findStartIndex = findStartIndex,
            onActiveFindY = onActiveFindY,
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
    findStartIndex: Int,
    onActiveFindY: ((Int) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val noteTypo = LocalNoteTypography.current
    val find = LocalNoteFind.current
    val isDark = LocalIsDarkTheme.current
    val blocks = remember(bodyText) {
        if (bodyText.isBlank()) emptyList()
        else RichMarkdown.fromMarkdown(bodyText).filterNot {
            it.type == RichMarkdown.BlockType.PARAGRAPH && it.plainText.isBlank()
        }
    }
    val blockFindStarts = remember(blocks, find.query, find.options, findStartIndex) {
        var cursor = findStartIndex
        blocks.map { block ->
            val start = cursor
            if (find.active) {
                cursor += when (block.type) {
                    RichMarkdown.BlockType.DIVIDER -> 0
                    RichMarkdown.BlockType.TABLE -> block.rows.sumOf { row ->
                        row.sumOf { cell ->
                            EditingTools.findMatches(
                                RichMarkdown.parseInlineSpans(cell).joinToString("") { it.text },
                                find.query,
                                find.options,
                            ).size
                        }
                    }
                    else -> EditingTools.findMatches(block.plainText, find.query, find.options).size
                }
            }
            start to cursor
        }
    }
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
                style = MaterialTheme.typography.bodyMedium.withNoteTypography(noteTypo),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontStyle = FontStyle.Italic,
            )
        } else {
            blocks.forEachIndexed { idx, block ->
                val (blockStartIdx, blockEndIdx) = blockFindStarts.getOrElse(idx) { findStartIndex to findStartIndex }
                val hasActiveMatch = find.active && find.activeIndex in blockStartIdx until blockEndIdx
                val trackActiveMod = if (hasActiveMatch && onActiveFindY != null) {
                    Modifier.onGloballyPositioned { coords -> onActiveFindY(coords.positionInParent().y.roundToInt()) }
                } else {
                    Modifier
                }
                when (block.type) {
                    RichMarkdown.BlockType.H1,
                    RichMarkdown.BlockType.H2,
                    RichMarkdown.BlockType.H3,
                    RichMarkdown.BlockType.H4,
                    RichMarkdown.BlockType.H5,
                    RichMarkdown.BlockType.H6 -> {
                        val style = when (block.type.headingLevel) {
                            1 -> MaterialTheme.typography.headlineSmall
                            2 -> MaterialTheme.typography.titleLarge
                            3 -> MaterialTheme.typography.titleMedium
                            else -> MaterialTheme.typography.titleSmall
                        }
                        Text(
                            text = renderInlineSpansHighlighted(block.spans, find, blockStartIdx),
                            style = style.copy(fontFamily = EditorialSerifFont, fontWeight = FontWeight.SemiBold).withNoteTypography(noteTypo),
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = trackActiveMod.padding(top = if (idx == 0) 0.dp else 6.dp),
                        )
                    }
                    RichMarkdown.BlockType.QUOTE -> {
                        Row(
                            modifier = trackActiveMod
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
                                    .background(MaterialTheme.colorScheme.primary),
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = renderInlineSpansHighlighted(block.spans, find, blockStartIdx),
                                style = MaterialTheme.typography.bodyLarge.copy(fontStyle = FontStyle.Italic).withNoteTypography(noteTypo),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    RichMarkdown.BlockType.CODE -> {
                        val codeText = block.plainText
                        val codeAnnotated = remember(codeText, find, blockStartIdx, isDark) {
                            applyFindHighlights(AnnotatedString(codeText), find, blockStartIdx, isDark).first
                        }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = trackActiveMod.fillMaxWidth(),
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
                                            onClick = { onCopySnippet(codeText) },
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
                                    text = codeAnnotated,
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = EditorialMonoFont).withNoteTypography(noteTypo),
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                    RichMarkdown.BlockType.BULLET -> {
                        Row(
                            modifier = trackActiveMod
                                .fillMaxWidth()
                                .padding(start = (block.indent * 18).dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(
                                text = "•",
                                style = MaterialTheme.typography.bodyLarge.withNoteTypography(noteTypo),
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(end = 10.dp),
                            )
                            Text(
                                text = renderInlineSpansHighlighted(block.spans, find, blockStartIdx),
                                style = MaterialTheme.typography.bodyLarge.withNoteTypography(noteTypo),
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                    RichMarkdown.BlockType.NUMBERED -> {
                        val num = RichMarkdown.displayNumberAt(blocks, idx)
                        Row(
                            modifier = trackActiveMod
                                .fillMaxWidth()
                                .padding(start = (block.indent * 18).dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(
                                text = "$num.",
                                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium).withNoteTypography(noteTypo),
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(end = 8.dp),
                            )
                            Text(
                                text = renderInlineSpansHighlighted(block.spans, find, blockStartIdx),
                                style = MaterialTheme.typography.bodyLarge.withNoteTypography(noteTypo),
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                    RichMarkdown.BlockType.TASK_OPEN,
                    RichMarkdown.BlockType.TASK_DONE -> {
                        val done = block.type == RichMarkdown.BlockType.TASK_DONE
                        Row(
                            modifier = trackActiveMod
                                .fillMaxWidth()
                                .padding(start = (block.indent * 18).dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = if (done) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                                contentDescription = if (done) "Completed task" else "Open task",
                                modifier = Modifier.size(18.dp),
                                tint = if (done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = renderInlineSpansHighlighted(block.spans, find, blockStartIdx, forceStrike = done),
                                style = MaterialTheme.typography.bodyLarge.withNoteTypography(noteTypo),
                                color = if (done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                    RichMarkdown.BlockType.DIVIDER -> {
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant,
                            modifier = Modifier.padding(vertical = 4.dp),
                        )
                    }
                    RichMarkdown.BlockType.TABLE -> Box(modifier = trackActiveMod) {
                        MarkdownTable(rows = block.rows, find = find, findStartIndex = blockStartIdx)
                    }
                    RichMarkdown.BlockType.PARAGRAPH -> {
                        Text(
                            text = renderInlineSpansHighlighted(block.spans, find, blockStartIdx),
                            style = MaterialTheme.typography.bodyLarge.withNoteTypography(noteTypo),
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = trackActiveMod,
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
internal fun MarkdownTable(
    rows: List<List<String>>,
    find: NoteFindState = NoteFindState(),
    findStartIndex: Int = 0,
) {
    val noteTypo = LocalNoteTypography.current
    val cols = rows.maxOfOrNull { it.size } ?: 0
    val cellStarts = remember(rows, cols, find.query, find.options, findStartIndex) {
        var cursor = findStartIndex
        rows.map { row ->
            (0 until cols).map { c ->
                val s = cursor
                if (find.active) {
                    val plain = RichMarkdown.parseInlineSpans(row.getOrElse(c) { "" }).joinToString("") { it.text }
                    cursor += EditingTools.findMatches(plain, find.query, find.options).size
                }
                s
            }
        }
    }
    Box(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .testTag("markdown_table"),
    ) {
        Column(
            Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp)),
        ) {
            rows.forEachIndexed { r, row ->
                Row(
                    Modifier.background(
                        if (r == 0) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent,
                    ),
                ) {
                    (0 until cols).forEach { c ->
                        val cellStart = cellStarts.getOrNull(r)?.getOrNull(c) ?: findStartIndex
                        Text(
                            text = renderInlineMarkdown(row.getOrElse(c) { "" }, find, cellStart),
                            style = MaterialTheme.typography.bodyMedium.withNoteTypography(noteTypo),
                            fontWeight = if (r == 0) noteTypo.strongFontWeight else null,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier
                                .widthIn(min = 72.dp, max = 220.dp)
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
                if (r < rows.lastIndex) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}
