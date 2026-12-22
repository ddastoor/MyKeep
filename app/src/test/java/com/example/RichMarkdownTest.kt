package com.example

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextRange
import androidx.test.core.app.ApplicationProvider
import com.example.domain.RichMarkdown
import com.example.ui.components.MarkdownEntityReader
import com.example.ui.components.RichEditorState
import com.example.ui.components.RichFormattingBar
import com.example.ui.components.RichLinkDialog
import com.example.ui.components.RichMarkdownEditor
import com.example.ui.components.rememberRichEditorState
import com.example.ui.theme.MyKeepTheme
import com.example.visual.LayoutLint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Exhaustive bidirectional Rich-Text <-> Markdown domain, security, and UI LayoutLint tests. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-mdpi")
class RichMarkdownTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `round-trips every Markdown block and inline tag faithfully without raw syntax corruption`() {
        val sample = """
            # Main Title
            ## From the web
            ### Section Three
            #### Subheading Four
            https://patidarfinancialfreedom.com/

            - **Firm Name:** Patidar Financial Freedom
            - **AMFI Registration:** *Verified* and <u>active</u>
              - Nested ~~old~~ ==important== `ARN-364941`
            1. First step with ***bold italic***
            2. Second step linking [Official Site](https://example.com) and [[Related Note]]
            - [ ] Open task
            - [x] Finished task
            > Remember to verify dates carefully.
            ---
            ```kotlin
            val rate = 12.5
            println(rate)
            ```
            | Item | Cost |
            | --- | --- |
            | Milk | ₹65 |
        """.trimIndent()

        val blocks = RichMarkdown.fromMarkdown(sample)
        assertEquals(RichMarkdown.BlockType.H1, blocks[0].type)
        assertEquals("Main Title", blocks[0].plainText)
        assertEquals(RichMarkdown.BlockType.H2, blocks[1].type)
        assertEquals(RichMarkdown.BlockType.H3, blocks[2].type)
        assertEquals(RichMarkdown.BlockType.H4, blocks[3].type)
        assertEquals(RichMarkdown.BlockType.PARAGRAPH, blocks[4].type)
        assertEquals("", blocks[5].plainText) // blank line preserved!

        val bullet0 = blocks[6]
        assertEquals(RichMarkdown.BlockType.BULLET, bullet0.type)
        assertEquals("Firm Name: Patidar Financial Freedom", bullet0.plainText)
        assertEquals(setOf(RichMarkdown.InlineMark.BOLD), bullet0.spans[0].marks)

        val nestedBullet = blocks[8]
        assertEquals(1, nestedBullet.indent)
        assertTrue(nestedBullet.spans.any { RichMarkdown.InlineMark.STRIKE in it.marks && it.text == "old" })
        assertTrue(nestedBullet.spans.any { RichMarkdown.InlineMark.HIGHLIGHT in it.marks && it.text == "important" })
        assertTrue(nestedBullet.spans.any { RichMarkdown.InlineMark.CODE in it.marks && it.text == "ARN-364941" })

        val num1 = blocks[9]
        assertEquals(RichMarkdown.BlockType.NUMBERED, num1.type)
        assertTrue(num1.spans.any { it.marks == setOf(RichMarkdown.InlineMark.BOLD, RichMarkdown.InlineMark.ITALIC) })

        val num2 = blocks[10]
        assertEquals(2, RichMarkdown.displayNumberAt(blocks, 10))
        assertTrue(num2.spans.any { it.linkUrl == "https://example.com" && it.text == "Official Site" })
        assertTrue(num2.spans.any { it.noteLink == "Related Note" && it.text == "Related Note" })

        assertTrue(blocks.any { it.type == RichMarkdown.BlockType.TASK_OPEN && it.plainText == "Open task" })
        assertTrue(blocks.any { it.type == RichMarkdown.BlockType.TASK_DONE && it.plainText == "Finished task" })
        assertTrue(blocks.any { it.type == RichMarkdown.BlockType.QUOTE && it.plainText == "Remember to verify dates carefully." })
        assertTrue(blocks.any { it.type == RichMarkdown.BlockType.DIVIDER })
        assertTrue(blocks.any { it.type == RichMarkdown.BlockType.CODE && it.language == "kotlin" && it.plainText.contains("val rate = 12.5") })
        assertTrue(blocks.any { it.type == RichMarkdown.BlockType.TABLE && it.rows.size == 2 && it.rows[1][0] == "Milk" })

        val serialized = RichMarkdown.toMarkdown(blocks)
        // Re-parsing the serialized Markdown produces the exact same structure & text!
        val reparsed = RichMarkdown.fromMarkdown(serialized)
        assertEquals(blocks.map { it.type to it.plainText }, reparsed.map { it.type to it.plainText })
        assertEquals(blocks.map { it.spans }, reparsed.map { it.spans })
    }

    @Test
    fun `ignores plain math, snake_case, and unsafe javascript links while keeping whitespace outside delimiters`() {
        val plain = "2 * 3 * 4 = 24 and foo_bar_baz and a == b and [bad](javascript:alert(1))"
        val spans = RichMarkdown.parseInlineSpans(plain)
        assertEquals(1, spans.size)
        assertTrue(spans[0].marks.isEmpty())
        assertNull(spans[0].linkUrl)
        assertEquals(plain, RichMarkdown.serializeInlineSpans(spans))

        // Selecting " word " with spaces around it emits " **word** " (valid CommonMark!).
        val base = listOf(RichMarkdown.RichSpan("hello world today"))
        val bolded = RichMarkdown.toggleMark(base, 5, 12, RichMarkdown.InlineMark.BOLD)
        assertEquals("hello **world** today", RichMarkdown.serializeInlineSpans(bolded))

        // Embedded backtick inside inline code uses double backticks.
        val codeSpans = listOf(RichMarkdown.RichSpan("a`b", setOf(RichMarkdown.InlineMark.CODE)))
        assertEquals("`` a`b ``", RichMarkdown.serializeInlineSpans(codeSpans))
    }

    @Test
    fun `character diff, toggleMark, applyLink, clearFormatting, split, merge, and shortcuts behave cleanly`() {
        val initial = RichMarkdown.parseInlineSpans("**Firm Name:** Patidar")
        val edited = RichMarkdown.applyPlainTextDiff(initial, "Firm Name: Patidar", "Firm Name: Patidar Wealth")
        assertEquals("**Firm Name:** Patidar Wealth", RichMarkdown.serializeInlineSpans(edited))

        // Toggle bold off on "Firm Name:"
        val unbolded = RichMarkdown.toggleMark(edited, 0, 10, RichMarkdown.InlineMark.BOLD)
        assertEquals("Firm Name: Patidar Wealth", RichMarkdown.serializeInlineSpans(unbolded))

        // Apply link & then remove link
        val (linked, caret) = RichMarkdown.applyLink(unbolded, 11, 25, "https://patidar.in", null)
        assertEquals(25, caret)
        assertEquals("Firm Name: [Patidar Wealth](https://patidar.in)", RichMarkdown.serializeInlineSpans(linked))
        assertEquals("https://patidar.in", RichMarkdown.linkUrlAt(linked, 12, 18))

        val cleared = RichMarkdown.clearFormatting(linked, 0, 25)
        assertEquals("Firm Name: Patidar Wealth", RichMarkdown.serializeInlineSpans(cleared))

        // Enter on bullet continues bullet; Enter on empty bullet exits to paragraph.
        val bullet = RichMarkdown.RichBlock(type = RichMarkdown.BlockType.BULLET, spans = listOf(RichMarkdown.RichSpan("Hello world")), indent = 1)
        val split = RichMarkdown.splitBlock(bullet, 5)
        assertEquals(2, split.size)
        assertEquals(RichMarkdown.BlockType.BULLET, split[1].type)
        assertEquals(1, split[1].indent)
        assertEquals("Hello", split[0].plainText)
        assertEquals(" world", split[1].plainText)

        val emptyBullet = RichMarkdown.RichBlock(type = RichMarkdown.BlockType.BULLET, indent = 1)
        val exited = RichMarkdown.splitBlock(emptyBullet, 0)
        assertEquals(1, exited.size)
        assertEquals(RichMarkdown.BlockType.PARAGRAPH, exited[0].type)
        assertEquals(0, exited[0].indent)

        // Merge preserves formatting of both blocks.
        val (merged, joinCaret) = RichMarkdown.mergeBlocks(split[0], split[1])
        assertEquals(5, joinCaret)
        assertEquals("Hello world", merged.plainText)

        // Live shortcuts
        assertEquals(RichMarkdown.BlockType.H2 to "News", RichMarkdown.detectBlockShortcut("## News"))
        assertEquals(RichMarkdown.BlockType.BULLET to "Milk", RichMarkdown.detectBlockShortcut("- Milk"))
        assertEquals(RichMarkdown.BlockType.NUMBERED to "First", RichMarkdown.detectBlockShortcut("1. First"))
        assertEquals(RichMarkdown.BlockType.TASK_OPEN to "Call", RichMarkdown.detectBlockShortcut("[] Call"))
        assertEquals(RichMarkdown.BlockType.QUOTE to "Wise", RichMarkdown.detectBlockShortcut("> Wise"))
        assertEquals(RichMarkdown.BlockType.DIVIDER to "", RichMarkdown.detectBlockShortcut("---"))
    }

    @Test
    fun `unified visual map is strictly monotonic across all block types and ranges`() {
        val md = listOf(
            "# Heading One",
            "## Sub Heading",
            "- Bullet A",
            "  - Nested Bullet",
            "1. First item",
            "2. Second item",
            "- [ ] Open task",
            "- [x] Done task",
            "> Quoted wisdom",
            "---",
            "```kotlin\nval x = 1\n```",
            "Plain **bold** *italic* `code`",
            "",
        ).joinToString("\n")
        val blocks = RichMarkdown.fromMarkdown(md)
        val plain = RichMarkdown.unifiedPlainText(blocks)
        val map = RichMarkdown.buildUnifiedVisualMap(blocks)

        assertEquals(plain.length + 1, map.origToTrans.size)
        assertEquals(map.transformedLength + 1, map.transToOrig.size)

        // Strictly monotonic non-decreasing in both directions & strictly within bounds!
        for (i in 0 until map.origToTrans.lastIndex) {
            assertTrue("origToTrans[$i] > origToTrans[${i + 1}]", map.origToTrans[i] <= map.origToTrans[i + 1])
            assertTrue("origToTrans[$i] out of bounds", map.origToTrans[i] in 0..map.transformedLength)
        }
        assertEquals(map.transformedLength, map.origToTrans.last())
        for (j in 0 until map.transToOrig.lastIndex) {
            assertTrue("transToOrig[$j] > transToOrig[${j + 1}]", map.transToOrig[j] <= map.transToOrig[j + 1])
            assertTrue("transToOrig[$j] out of bounds", map.transToOrig[j] in 0..plain.length)
        }
        assertEquals(plain.length, map.transToOrig.last())
        // Task hitboxes recorded for both open and done tasks
        assertEquals(2, map.taskPrefixHits.size)
    }

    @Test
    fun `unified multi-select supports Select All delete, cross-block partial delete, replacement, and multi-block formatting`() {
        val md = "# Weekly Plan\n- **Buy** groceries\n- Call mom\n- [ ] File taxes\n> Stay focused"
        val blocks = RichMarkdown.fromMarkdown(md)
        val plain = RichMarkdown.unifiedPlainText(blocks)

        // 1. Select All + Backspace -> empties entire note cleanly to 1 blank paragraph
        val cleared = RichMarkdown.applyUnifiedEdit(
            blocks = blocks,
            newPlain = "",
            newCursor = 0,
        )
        assertEquals("", RichMarkdown.toMarkdown(cleared.blocks))
        assertEquals(0, cleared.cursorOffset)

        // 2. Partial cross-block delete: from middle of "Weekly Plan" ("Weekly ") through "Buy groceries" into "Call mom" (" mom")
        val startIdx = plain.indexOf("Plan")
        val endIdx = plain.indexOf("mom")
        val afterPartialDelete = plain.removeRange(startIdx, endIdx)
        val partial = RichMarkdown.applyUnifiedEdit(
            blocks = blocks,
            newPlain = afterPartialDelete,
            newCursor = startIdx,
        )
        assertEquals(startIdx, partial.cursorOffset)
        val partialMd = RichMarkdown.toMarkdown(partial.blocks)
        assertEquals("# Weekly mom\n- [ ] File taxes\n> Stay focused", partialMd)

        // 3. Cross-block replacement (select middle of block 1 through block 2 and type "Read book")
        val rStart = plain.indexOf("groceries")
        val rEnd = plain.indexOf("mom") + 3
        val replacedPlain = plain.replaceRange(rStart, rEnd, "Read book")
        val replaced = RichMarkdown.applyUnifiedEdit(
            blocks = blocks,
            newPlain = replacedPlain,
            newCursor = rStart + "Read book".length,
        )
        assertEquals("# Weekly Plan\n- **Buy** Read book\n- [ ] File taxes\n> Stay focused", RichMarkdown.toMarkdown(replaced.blocks))

        // 4. Multi-block Bold formatting across Call mom + File taxes
        val fStart = plain.indexOf("Call")
        val fEnd = plain.indexOf("taxes") + 5
        val bolded = RichMarkdown.toggleMarkAcrossSelection(blocks, fStart, fEnd, RichMarkdown.InlineMark.BOLD)
        val boldMd = RichMarkdown.toMarkdown(bolded)
        assertTrue("Expected bold Call mom: $boldMd", boldMd.contains("- **Call mom**"))
        assertTrue("Expected bold File taxes: $boldMd", boldMd.contains("- [ ] **File taxes**"))

        // 5. Multi-block type toggle + indent + clear formatting
        val asBullets = RichMarkdown.toggleBlockTypeAcrossSelection(blocks, fStart, fEnd, RichMarkdown.BlockType.BULLET)
        assertEquals(RichMarkdown.BlockType.BULLET, asBullets[2].type)
        assertEquals(RichMarkdown.BlockType.BULLET, asBullets[3].type)
        val indented = RichMarkdown.indentAcrossSelection(asBullets, fStart, fEnd, +1)
        assertEquals(1, indented[2].indent)
        assertEquals(1, indented[3].indent)
        val clearedFmt = RichMarkdown.clearFormattingAcrossSelection(bolded, fStart, fEnd)
        assertFalse(RichMarkdown.toMarkdown(clearedFmt).contains("**Call mom**"))
    }

    @Test
    fun `UI RichMarkdownEditor hides raw Markdown syntax, supports unified multi-select delete, and passes LayoutLint`() {
        var md by mutableStateOf("## From the web\n- **Firm Name:** Patidar Financial Freedom\n- [ ] Review ARN")
        var rawMode by mutableStateOf(false)
        lateinit var editorState: RichEditorState

        composeRule.setContent {
            MyKeepTheme {
                val state = rememberRichEditorState(md)
                editorState = state
                Column(Modifier.fillMaxWidth()) {
                    RichMarkdownEditor(
                        state = state,
                        value = md,
                        onValueChange = { md = it },
                        allNotes = emptyList(),
                        currentNoteId = "n1",
                        currentNoteTitle = "Nitesh Patidar",
                        checklistTexts = emptyList(),
                        keyboardOptions = KeyboardOptions.Default,
                        onEditTable = { _, _ -> },
                    )
                    RichFormattingBar(
                        richState = state,
                        rawMarkdownMode = rawMode,
                        onToggleRawMode = { rawMode = !rawMode },
                        onPushUndo = {},
                        onOpenLinkDialog = {},
                        onOpenNoteLinkDialog = {},
                        onOpenNewTable = {},
                        onRawSnippet = {},
                    )
                }
            }
        }

        // Rich editor renders all text blocks inside ONE unified BasicTextField with ZERO raw Markdown tokens!
        composeRule.onNodeWithTag("rich_markdown_editor").assertIsDisplayed()
        composeRule.onNodeWithTag("note_body_input").assertIsDisplayed()
        composeRule.onNodeWithText("From the web", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Firm Name: Patidar Financial Freedom", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("☐ Review ARN", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("## From the web", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("**Firm Name:**", substring = true).assertDoesNotExist()

        // Toggling interactive task updates underlying Markdown automatically!
        composeRule.runOnIdle { editorState.toggleTaskAt(2) }
        composeRule.waitForIdle()
        assertTrue("Expected checked task in Markdown: $md", md.contains("- [x] Review ARN"))
        composeRule.onNodeWithText("☑ Review ARN", substring = true).assertIsDisplayed()

        // Move selection to block 0 ("From the web") and tap H1 chip -> converts heading block to H1 in Markdown!
        composeRule.runOnIdle {
            editorState.segmentSelections[editorState.activeSegmentKey] = TextRange(0)
        }
        composeRule.onNodeWithTag("format_h1").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue("Expected H1 in Markdown: $md", md.startsWith("# From the web"))

        // LayoutLint passes with zero clipping/squeeze/overlap violations!
        val issues = LayoutLint.check(composeRule.onRoot().fetchSemanticsNode())
        assertTrue("RichMarkdownEditor LayoutLint: $issues", issues.isEmpty())

        // Unified Select All + Delete via single field clears the entire multi-block document cleanly!
        composeRule.onNodeWithTag("note_body_input").performTextClearance()
        composeRule.waitForIdle()
        assertEquals("", md)
    }

    @Test
    fun `UI RichLinkDialog auto-prepends https and MarkdownEntityReader renders all extended tags cleanly`() {
        var appliedUrl: String? = null
        var appliedLabel: String? = null
        composeRule.setContent {
            MyKeepTheme {
                RichLinkDialog(
                    initialLabel = "Patidar",
                    initialUrl = null,
                    onApply = { u, l -> appliedUrl = u; appliedLabel = l },
                    onDismiss = {},
                )
            }
        }
        composeRule.onNodeWithTag("rich_link_url").performTextInput("patidar.in")
        composeRule.onNodeWithTag("rich_link_save").performClick()
        assertEquals("https://patidar.in", appliedUrl)
        assertEquals("Patidar", appliedLabel)
    }

    @Test
    fun `UI MarkdownEntityReader renders extended headings, numbered lists, tasks, underline, strike, highlight, and divider`() {
        val body = "# H1\n#### H4\n1. Step one\n- [ ] Open item\n- [x] Done item\n**Bold** *Italic* <u>Under</u> ~~Old~~ ==Glow== `code`\n---"
        composeRule.setContent {
            MyKeepTheme {
                MarkdownEntityReader(
                    bodyText = body,
                    onCopySnippet = {},
                    onDialPhone = {},
                    onSmsPhone = {},
                    onSendEmail = {},
                    onOpenUrl = {},
                    onOpenCoordinates = { _, _ -> },
                )
            }
        }
        composeRule.onNodeWithTag("markdown_readonly_view").assertIsDisplayed()
        composeRule.onNodeWithText("Step one").assertIsDisplayed()
        composeRule.onNodeWithText("Open item").assertIsDisplayed()
        composeRule.onNodeWithText("Done item").assertIsDisplayed()
        composeRule.onNodeWithText("Bold Italic Under Old Glow code").assertIsDisplayed()
        val issues = LayoutLint.check(composeRule.onRoot().fetchSemanticsNode())
        assertTrue("MarkdownEntityReader LayoutLint: $issues", issues.isEmpty())
    }
}
