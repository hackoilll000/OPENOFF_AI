package com.example

import androidx.compose.ui.graphics.Color
import com.example.ui.components.DEVELOPER_INFO_MARKDOWN
import com.example.ui.components.MarkdownBlock
import com.example.ui.components.formatInlineMarkdown
import com.example.ui.components.isDeveloperInfoCommand
import com.example.ui.components.parseMarkdownBlocks
import com.example.ui.components.stripMarkdownToPlainText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownRendererTest {

    @Test
    fun parsesHeadingsListsQuotesTablesAndDividers() {
        val sample = """
            # Main Title
            ## Subtitle
            Here is a paragraph.
            - First bullet
            * Second bullet
            1. Step one
            > Important quote
            ---
            | Name | Value |
            | --- | --- |
            | Speed | 12 tok/s |
        """.trimIndent()

        val blocks = parseMarkdownBlocks(sample)
        assertTrue(blocks.any { it == MarkdownBlock.Heading(1, "Main Title") })
        assertTrue(blocks.any { it == MarkdownBlock.Heading(2, "Subtitle") })
        assertTrue(blocks.any { it == MarkdownBlock.Paragraph("Here is a paragraph.") })
        assertTrue(blocks.any { it == MarkdownBlock.BulletItem("First bullet", 0) })
        assertTrue(blocks.any { it == MarkdownBlock.BulletItem("Second bullet", 0) })
        assertTrue(blocks.any { it == MarkdownBlock.NumberedItem("1.", "Step one", 0) })
        assertTrue(blocks.any { it == MarkdownBlock.BlockQuote("Important quote") })
        assertTrue(blocks.any { it == MarkdownBlock.Divider })
        val table = blocks.filterIsInstance<MarkdownBlock.Table>().single()
        assertEquals(listOf("Name", "Value"), table.headers)
        assertEquals(listOf(listOf("Speed", "12 tok/s")), table.rows)
    }

    @Test
    fun parsesUnclosedStreamingCodeFenceAndThinkingBlock() {
        val streaming = "<think>Planning answer</think>\n```kotlin\nval x = 42"
        val blocks = parseMarkdownBlocks(streaming)
        assertEquals(2, blocks.size)
        assertEquals(MarkdownBlock.Thinking("Planning answer", isClosed = true), blocks[0])
        val code = blocks[1] as MarkdownBlock.CodeBlock
        assertEquals("kotlin", code.language)
        assertEquals("val x = 42", code.code)
        assertFalse(code.isClosed)
    }

    @Test
    fun formatsInlineMarkdownWithoutStraySymbols() {
        val formatted = formatInlineMarkdown(
            raw = "Hello **bold** and *italic* with `code`, ~~old~~, and [Docs](https://example.com)",
            inlineCodeBg = Color.LightGray,
            inlineCodeFg = Color.Black,
            linkColor = Color.Blue,
            isStreaming = false,
        )
        assertFalse(formatted.text.contains("**"))
        assertFalse(formatted.text.contains("`"))
        assertFalse(formatted.text.contains("~~"))
        assertFalse(formatted.text.contains("https://"))
        assertTrue(formatted.text.contains("bold"))
        assertTrue(formatted.text.contains("italic"))
        assertTrue(formatted.text.contains("code"))
        assertTrue(formatted.text.contains("Docs"))
    }

    @Test
    fun hidesTrailingUnclosedMarkersWhileStreaming() {
        val formatted = formatInlineMarkdown(
            raw = "Working on **important",
            inlineCodeBg = Color.LightGray,
            inlineCodeFg = Color.Black,
            linkColor = Color.Blue,
            isStreaming = true,
        )
        assertEquals("Working on **important", formatted.text)

        val trailing = formatInlineMarkdown(
            raw = "Next point **",
            inlineCodeBg = Color.LightGray,
            inlineCodeFg = Color.Black,
            linkColor = Color.Blue,
            isStreaming = true,
        )
        assertEquals("Next point ", trailing.text)
    }

    @Test
    fun stripsMarkdownForNaturalTts() {
        val plain = stripMarkdownToPlainText("# Hello\n- **World** with `code` and [link](https://x.com)\n<think>secret</think>")
        assertFalse(plain.contains("#"))
        assertFalse(plain.contains("*"))
        assertFalse(plain.contains("`"))
        assertFalse(plain.contains("secret"))
        assertTrue(plain.contains("Hello"))
        assertTrue(plain.contains("World"))
        assertTrue(plain.contains("link"))
    }

    @Test
    fun developerCommandMatchesAndCreditsAyushMondal() {
        assertTrue(isDeveloperInfoCommand("/about"))
        assertTrue(isDeveloperInfoCommand("  /Developer  "))
        assertTrue(isDeveloperInfoCommand("Who made this app?"))
        assertTrue(isDeveloperInfoCommand("Who built LocalVault"))
        assertFalse(isDeveloperInfoCommand("Explain quantum computing"))
        assertTrue(DEVELOPER_INFO_MARKDOWN.contains("Ayush Mondal"))
        assertTrue(DEVELOPER_INFO_MARKDOWN.contains("14"))
        assertTrue(DEVELOPER_INFO_MARKDOWN.contains("TRB Fire Ops"))
        assertTrue(DEVELOPER_INFO_MARKDOWN.contains("December 19, 2026"))
    }
}
