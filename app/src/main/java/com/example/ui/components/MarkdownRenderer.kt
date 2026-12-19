package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ui.theme.AccentTeal
import com.example.ui.theme.CardWhite
import com.example.ui.theme.CreamBackground
import com.example.ui.theme.GunmetalBlack
import com.example.ui.theme.GunmetalElevated
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.MutedCaption
import com.example.ui.theme.OptimalGreen
import com.example.ui.theme.SandSurface
import com.example.ui.theme.SlateSecondary
import com.example.ui.theme.SpaceGroteskFontFamily
import kotlinx.coroutines.delay

// Precompiled regexes (zero regex compilation overhead during token streaming)
private val HEADING_REGEX = Regex("^\\s{0,3}(#{1,6})\\s+(.*?)\\s*#*$")
private val BULLET_REGEX = Regex("^(\\s*)[*\\-+•]\\s+(.+)$")
private val NUMBERED_REGEX = Regex("^(\\s*)(\\d+[.)])\\s+(.+)$")
private val DIVIDER_REGEX = Regex("^\\s*([-*_])\\s*(?:\\1\\s*){2,}$")
private val QUOTE_REGEX = Regex("^\\s*>\\s?(.*)$")
private val FENCE_OPEN_REGEX = Regex("^\\s*```\\s*([a-zA-Z0-9_+#.-]*).*$")
private val TABLE_SEP_REGEX = Regex("^\\s*\\|?\\s*:?-+:?\\s*(\\|\\s*:?-+:?\\s*)+\\|?\\s*$")

private val INLINE_TOKEN_REGEX = Regex(
    "`([^`]+)`" +                               // 1: inline code
        "|\\*\\*\\*(.+?)\\*\\*\\*" +            // 2: ***bold italic***
        "|___(.+?)___" +                        // 3: ___bold italic___
        "|\\*\\*(.+?)\\*\\*" +                  // 4: **bold**
        "|__(.+?)__" +                          // 5: __bold__
        "|~~(.+?)~~" +                          // 6: ~~strikethrough~~
        "|(?<![\\w*])\\*([^*\\n]+?)\\*(?![\\w*])" + // 7: *italic*
        "|(?<![\\w_])_([^_\\n]+?)_(?![\\w_])" +     // 8: _italic_
        "|\\[([^\\]]+)]\\(([^)]+)\\)",          // 9,10: [label](url)
)

sealed interface MarkdownBlock {
    data class Heading(val level: Int, val text: String) : MarkdownBlock
    data class Paragraph(val text: String) : MarkdownBlock
    data class BulletItem(val text: String, val indentLevel: Int = 0) : MarkdownBlock
    data class NumberedItem(val marker: String, val text: String, val indentLevel: Int = 0) : MarkdownBlock
    data class CodeBlock(val language: String, val code: String, val isClosed: Boolean = true) : MarkdownBlock
    data class BlockQuote(val text: String) : MarkdownBlock
    data class Table(val headers: List<String>, val rows: List<List<String>>) : MarkdownBlock
    data class Thinking(val content: String, val isClosed: Boolean) : MarkdownBlock
    data object Divider : MarkdownBlock
}

/**
 * High-performance pure-Kotlin Markdown block parser built for streaming LLM output.
 * Properly handles headings (`#`), bold/italic (`**`/`*`), inline code, fenced code blocks
 * (including unclosed fences during live streaming), lists, blockquotes, tables, dividers,
 * and `<think>...</think>` reasoning blocks.
 */
fun parseMarkdownBlocks(rawInput: String): List<MarkdownBlock> {
    if (rawInput.isBlank()) return emptyList()
    val normalized = rawInput.replace("\r\n", "\n")
    val blocks = mutableListOf<MarkdownBlock>()

    // 1. Extract <think>...</think> blocks first (also handles unclosed <think> while streaming)
    var cursor = 0
    while (cursor < normalized.length) {
        val thinkStart = normalized.indexOf("<think>", startIndex = cursor, ignoreCase = true)
        if (thinkStart == -1) {
            blocks += parseNonThinkBlocks(normalized.substring(cursor))
            break
        }
        if (thinkStart > cursor) {
            blocks += parseNonThinkBlocks(normalized.substring(cursor, thinkStart))
        }
        val contentStart = thinkStart + 7
        val thinkEnd = normalized.indexOf("</think>", startIndex = contentStart, ignoreCase = true)
        if (thinkEnd == -1) {
            val content = normalized.substring(contentStart).trim()
            if (content.isNotEmpty()) blocks += MarkdownBlock.Thinking(content, isClosed = false)
            break
        } else {
            val content = normalized.substring(contentStart, thinkEnd).trim()
            if (content.isNotEmpty()) blocks += MarkdownBlock.Thinking(content, isClosed = true)
            cursor = thinkEnd + 8
        }
    }
    return blocks
}

private fun parseNonThinkBlocks(text: String): List<MarkdownBlock> {
    if (text.isBlank()) return emptyList()
    val lines = text.split('\n')
    val blocks = mutableListOf<MarkdownBlock>()
    val paragraphBuffer = StringBuilder()

    fun flushParagraph() {
        if (paragraphBuffer.isNotEmpty()) {
            val p = paragraphBuffer.toString().trim()
            if (p.isNotEmpty()) blocks += MarkdownBlock.Paragraph(p)
            paragraphBuffer.setLength(0)
        }
    }

    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trim()

        // Blank line flushes paragraph
        if (trimmed.isEmpty()) {
            flushParagraph()
            i++
            continue
        }

        // Fenced code block (```lang ... ```) — supports unclosed fences during streaming
        val fenceMatch = FENCE_OPEN_REGEX.matchEntire(line)
        if (fenceMatch != null) {
            flushParagraph()
            val lang = fenceMatch.groupValues[1]
            val codeBuf = StringBuilder()
            var closed = false
            i++
            while (i < lines.size) {
                if (lines[i].trim().startsWith("```")) {
                    closed = true
                    i++
                    break
                }
                if (codeBuf.isNotEmpty()) codeBuf.append('\n')
                codeBuf.append(lines[i])
                i++
            }
            blocks += MarkdownBlock.CodeBlock(lang, codeBuf.toString().trimEnd('\n'), closed)
            continue
        }

        // Markdown table (header | header \n --- | --- \n row | row)
        if (trimmed.contains('|') && i + 1 < lines.size && TABLE_SEP_REGEX.matches(lines[i + 1])) {
            flushParagraph()
            val headers = splitTableRow(line)
            val rows = mutableListOf<List<String>>()
            i += 2
            while (i < lines.size && lines[i].trim().contains('|') && lines[i].isNotBlank()) {
                rows += splitTableRow(lines[i])
                i++
            }
            if (headers.isNotEmpty()) {
                blocks += MarkdownBlock.Table(headers, rows)
            }
            continue
        }

        // Horizontal divider (---, ***, ___)
        if (DIVIDER_REGEX.matches(line)) {
            flushParagraph()
            blocks += MarkdownBlock.Divider
            i++
            continue
        }

        // Heading (# through ######)
        val headingMatch = HEADING_REGEX.matchEntire(line)
        if (headingMatch != null) {
            flushParagraph()
            blocks += MarkdownBlock.Heading(
                level = headingMatch.groupValues[1].length,
                text = headingMatch.groupValues[2].trim(),
            )
            i++
            continue
        }

        // Blockquote (> ...)
        val quoteMatch = QUOTE_REGEX.matchEntire(line)
        if (quoteMatch != null) {
            flushParagraph()
            val quoteBuf = StringBuilder(quoteMatch.groupValues[1])
            i++
            while (i < lines.size) {
                val nextQ = QUOTE_REGEX.matchEntire(lines[i]) ?: break
                if (quoteBuf.isNotEmpty()) quoteBuf.append('\n')
                quoteBuf.append(nextQ.groupValues[1])
                i++
            }
            blocks += MarkdownBlock.BlockQuote(quoteBuf.toString().trim())
            continue
        }

        // Numbered list item
        val numMatch = NUMBERED_REGEX.matchEntire(line)
        if (numMatch != null) {
            flushParagraph()
            val indent = (numMatch.groupValues[1].length / 2).coerceIn(0, 3)
            blocks += MarkdownBlock.NumberedItem(numMatch.groupValues[2], numMatch.groupValues[3].trim(), indent)
            i++
            continue
        }

        // Bullet list item
        val bulletMatch = BULLET_REGEX.matchEntire(line)
        if (bulletMatch != null) {
            flushParagraph()
            val indent = (bulletMatch.groupValues[1].length / 2).coerceIn(0, 3)
            blocks += MarkdownBlock.BulletItem(bulletMatch.groupValues[2].trim(), indent)
            i++
            continue
        }

        // Regular paragraph line
        if (paragraphBuffer.isNotEmpty()) paragraphBuffer.append('\n')
        paragraphBuffer.append(line.trimEnd())
        i++
    }
    flushParagraph()
    return blocks
}

private fun splitTableRow(line: String): List<String> =
    line.trim()
        .removePrefix("|")
        .removeSuffix("|")
        .split('|')
        .map { it.trim() }

/**
 * Parses inline Markdown (`**bold**`, `*italic*`, `` `code` ``, `~~strike~~`, `[link](url)`)
 * into a crisp Compose [AnnotatedString] with zero stray symbols.
 */
fun formatInlineMarkdown(
    raw: String,
    inlineCodeBg: Color,
    inlineCodeFg: Color,
    linkColor: Color,
    isStreaming: Boolean = false,
): AnnotatedString {
    // While streaming, hide an unclosed trailing "**" or "*" or "`" so text never flashes ugly raw markers.
    val input = if (isStreaming) cleanTrailingUnclosedMarkers(raw) else raw
    return buildAnnotatedString {
        var lastIndex = 0
        for (match in INLINE_TOKEN_REGEX.findAll(input)) {
            if (match.range.first > lastIndex) {
                append(input.substring(lastIndex, match.range.first))
            }
            when {
                match.groups[1] != null -> {
                    val code = match.groupValues[1]
                    pushStyle(
                        SpanStyle(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 13.sp,
                            background = inlineCodeBg,
                            color = inlineCodeFg,
                        ),
                    )
                    append(" $code ")
                    pop()
                }
                match.groups[2] != null -> {
                    pushStyle(SpanStyle(fontWeight = FontWeight.Bold, fontStyle = FontStyle.Italic))
                    append(match.groupValues[2])
                    pop()
                }
                match.groups[3] != null -> {
                    pushStyle(SpanStyle(fontWeight = FontWeight.Bold, fontStyle = FontStyle.Italic))
                    append(match.groupValues[3])
                    pop()
                }
                match.groups[4] != null -> {
                    pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                    append(match.groupValues[4])
                    pop()
                }
                match.groups[5] != null -> {
                    pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                    append(match.groupValues[5])
                    pop()
                }
                match.groups[6] != null -> {
                    pushStyle(SpanStyle(textDecoration = TextDecoration.LineThrough))
                    append(match.groupValues[6])
                    pop()
                }
                match.groups[7] != null -> {
                    pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                    append(match.groupValues[7])
                    pop()
                }
                match.groups[8] != null -> {
                    pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                    append(match.groupValues[8])
                    pop()
                }
                match.groups[9] != null -> {
                    pushStyle(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline, fontWeight = FontWeight.Medium))
                    append(match.groupValues[9])
                    pop()
                }
            }
            lastIndex = match.range.last + 1
        }
        if (lastIndex < input.length) {
            append(input.substring(lastIndex))
        }
    }
}

private fun cleanTrailingUnclosedMarkers(text: String): String {
    var s = text
    // Strip dangling incomplete "**", "*", "__", "`" at the very end while tokens stream in
    if (s.endsWith("***") || s.endsWith("**") || s.endsWith("~~")) {
        s = s.dropLastWhile { it == '*' || it == '~' }
    } else if (s.endsWith("`") && s.count { it == '`' } % 2 == 1) {
        s = s.dropLast(1)
    } else if (s.endsWith("*") && s.count { it == '*' } % 2 == 1) {
        s = s.dropLast(1)
    }
    return s
}

/**
 * Strips Markdown symbols cleanly so Android Text-to-Speech reads answers naturally
 * without saying "asterisk", "hashtag", or "backtick".
 */
fun stripMarkdownToPlainText(input: String): String {
    return input
        .replace(Regex("(?s)<think>.*?</think>"), "")
        .replace(Regex("(?s)```[a-zA-Z0-9_+#.-]*\\n?(.*?)```"), " $1 ")
        .replace(Regex("(?m)^\\s{0,3}#{1,6}\\s+"), "")
        .replace(Regex("(?m)^\\s*[*\\-+•]\\s+"), "")
        .replace(Regex("(?m)^\\s*>\\s?"), "")
        .replace(Regex("(?m)^\\s*[-*_]{3,}\\s*$"), "")
        .replace(Regex("\\[([^\\]]+)]\\([^)]+\\)"), "$1")
        .replace(Regex("(\\*\\*\\*|\\*\\*|\\*|___|__|~~|`)"), "")
        .replace(Regex("\\s{2,}"), " ")
        .trim()
}

/**
 * ChatGPT/Gemini-style rich Markdown renderer for LocalVault chat bubbles.
 * Eliminates raw `#`, `*`, `**`, backticks, and renders polished headings, bold/italic,
 * inline code pills, bullet/numbered lists, blockquotes, tables, collapsible thinking blocks,
 * and Gunmetal syntax code blocks with one-tap Copy feedback.
 */
@Composable
fun RichMarkdownMessage(
    text: String,
    textColor: Color,
    isUserBubble: Boolean = false,
    isStreaming: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val blocks = remember(text) { parseMarkdownBlocks(text) }
    val inlineCodeBg = if (isUserBubble) Color.White.copy(alpha = 0.16f) else SandSurface
    val inlineCodeFg = if (isUserBubble) CreamBackground else GunmetalBlack
    val linkColor = if (isUserBubble) CreamBackground else AccentTeal
    val secondaryColor = if (isUserBubble) CreamBackground.copy(alpha = 0.85f) else SlateSecondary

    val content: @Composable () -> Unit = {
        Column(
            modifier = modifier,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            blocks.forEach { block ->
                when (block) {
                    is MarkdownBlock.Heading -> {
                        val size = when (block.level) {
                            1 -> 19.sp
                            2 -> 17.sp
                            3 -> 16.sp
                            else -> 15.sp
                        }
                        val topPad = if (block.level <= 2) 4.dp else 2.dp
                        val formatted = remember(block.text, isUserBubble, isStreaming) {
                            formatInlineMarkdown(block.text, inlineCodeBg, inlineCodeFg, linkColor, isStreaming)
                        }
                        Text(
                            text = formatted,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontFamily = SpaceGroteskFontFamily,
                                fontSize = size,
                                fontWeight = FontWeight.Bold,
                                lineHeight = size * 1.32f,
                                letterSpacing = (-0.2).sp,
                            ),
                            color = textColor,
                            modifier = Modifier.padding(top = topPad),
                        )
                    }

                    is MarkdownBlock.Paragraph -> {
                        val formatted = remember(block.text, isUserBubble, isStreaming) {
                            formatInlineMarkdown(block.text, inlineCodeBg, inlineCodeFg, linkColor, isStreaming)
                        }
                        Text(
                            text = formatted,
                            style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 23.sp),
                            color = textColor,
                        )
                    }

                    is MarkdownBlock.BulletItem -> {
                        val formatted = remember(block.text, isUserBubble, isStreaming) {
                            formatInlineMarkdown(block.text, inlineCodeBg, inlineCodeFg, linkColor, isStreaming)
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = (block.indentLevel * 14).dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(
                                text = "•",
                                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
                                color = if (isUserBubble) CreamBackground else GunmetalBlack,
                                modifier = Modifier.padding(end = 8.dp),
                            )
                            Text(
                                text = formatted,
                                style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 22.sp),
                                color = textColor,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    is MarkdownBlock.NumberedItem -> {
                        val formatted = remember(block.text, isUserBubble, isStreaming) {
                            formatInlineMarkdown(block.text, inlineCodeBg, inlineCodeFg, linkColor, isStreaming)
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = (block.indentLevel * 14).dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(
                                text = block.marker,
                                style = MaterialTheme.typography.bodyLarge.copy(
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.sp,
                                ),
                                color = secondaryColor,
                                modifier = Modifier.padding(end = 8.dp, top = 1.dp),
                            )
                            Text(
                                text = formatted,
                                style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 22.sp),
                                color = textColor,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    is MarkdownBlock.CodeBlock -> {
                        MarkdownCodeBlockCard(
                            language = block.language,
                            code = block.code,
                            isClosed = block.isClosed,
                        )
                    }

                    is MarkdownBlock.BlockQuote -> {
                        val formatted = remember(block.text, isUserBubble, isStreaming) {
                            formatInlineMarkdown(block.text, inlineCodeBg, inlineCodeFg, linkColor, isStreaming)
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (isUserBubble) Color.White.copy(alpha = 0.1f) else SandSurface)
                                .padding(end = 10.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .height(22.dp)
                                    .background(if (isUserBubble) CreamBackground else GunmetalBlack, RoundedCornerShape(2.dp)),
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = formatted,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontStyle = FontStyle.Italic,
                                    lineHeight = 20.sp,
                                ),
                                color = secondaryColor,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    is MarkdownBlock.Table -> {
                        MarkdownTableCard(headers = block.headers, rows = block.rows)
                    }

                    is MarkdownBlock.Thinking -> {
                        ThinkingDisclosureCard(content = block.content, isClosed = block.isClosed)
                    }

                    MarkdownBlock.Divider -> {
                        HorizontalDivider(
                            thickness = 1.dp,
                            color = if (isUserBubble) Color.White.copy(alpha = 0.22f) else HairlineBorder,
                            modifier = Modifier.padding(vertical = 4.dp),
                        )
                    }
                }
            }
        }
    }

    // Only wrap finished messages in SelectionContainer to avoid selection churn during rapid streaming.
    if (isStreaming) {
        content()
    } else {
        SelectionContainer { content() }
    }
}

@Composable
private fun MarkdownCodeBlockCard(
    language: String,
    code: String,
    isClosed: Boolean,
) {
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1600L)
            copied = false
        }
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = GunmetalBlack,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("markdown_code_block"),
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(GunmetalElevated)
                    .padding(start = 12.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = buildString {
                        append(language.ifBlank { "code" }.lowercase())
                        if (!isClosed) append(" · writing…")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = CreamBackground.copy(alpha = 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                IconButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(code))
                        copied = true
                    },
                    modifier = Modifier.testTag("copy_code_btn"),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                            contentDescription = stringResource(id = if (copied) R.string.cd_copied else R.string.cd_copy_code),
                            tint = if (copied) Color(0xFF4ADE80) else CreamBackground,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
            Text(
                text = code,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontFamily = JetBrainsMonoFontFamily,
                    lineHeight = 19.sp,
                ),
                color = CreamBackground,
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(12.dp),
            )
        }
    }
}

@Composable
private fun MarkdownTableCard(
    headers: List<String>,
    rows: List<List<String>>,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = CardWhite,
        border = BorderStroke(1.dp, HairlineBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.horizontalScroll(rememberScrollState())) {
            Row(
                modifier = Modifier
                    .background(SandSurface)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                headers.forEach { h ->
                    Text(
                        text = h.replace(Regex("[*_`]"), ""),
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp,
                        ),
                        color = InkPrimary,
                        modifier = Modifier.width(110.dp),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            rows.forEachIndexed { idx, row ->
                if (idx > 0) HorizontalDivider(thickness = 1.dp, color = HairlineBorder)
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    headers.indices.forEach { col ->
                        val cell = row.getOrNull(col).orEmpty().replace(Regex("[*_`]"), "")
                        Text(
                            text = cell,
                            style = MaterialTheme.typography.bodyMedium,
                            color = SlateSecondary,
                            modifier = Modifier.width(110.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ThinkingDisclosureCard(
    content: String,
    isClosed: Boolean,
) {
    var expanded by remember { mutableStateOf(!isClosed) }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = SandSurface,
        border = BorderStroke(1.dp, HairlineBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AutoAwesome,
                        contentDescription = null,
                        tint = MutedCaption,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = if (isClosed) "Thought process" else "Thinking…",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = SlateSecondary,
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = SlateSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
            AnimatedVisibility(visible = expanded) {
                Text(
                    text = content,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontStyle = FontStyle.Italic,
                        lineHeight = 19.sp,
                    ),
                    color = MutedCaption,
                    modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                )
            }
        }
    }
}

/**
 * Checks if a user prompt is a local app-credit / developer command so it responds instantly
 * (even offline without a loaded model) crediting Ayush Mondal (age 14).
 */
fun isDeveloperInfoCommand(prompt: String): Boolean {
    val norm = prompt.trim().lowercase()
    if (norm in setOf("/about", "/developer", "/dev", "/creator", "/credits", "/author")) return true
    val patterns = listOf(
        "who made this app",
        "who built this app",
        "who created this app",
        "who developed this app",
        "who is the developer",
        "who is your developer",
        "who is your creator",
        "who made localvault",
        "who built localvault",
        "about developer",
        "developer name",
    )
    return patterns.any { it in norm }
}

const val DEVELOPER_INFO_MARKDOWN = """### About LocalVault

This app was built by **Ayush Mondal**, a **14-year-old** independent developer and YouTuber.

- **Developer:** Ayush Mondal
- **Age:** 14 years old
- **YouTube Channel:** **TRB FireOps**
- **Photo Clicked & App Built:** December 19, 2026
- **Mission:** Run open-source GGUF AI models **100% offline** on Android with complete privacy, zero cloud tracking, and smooth mobile performance.

> Tip: You can check this credit anytime by typing `/about` or `/developer` in Chat, or in the **Monitor** tab."""
