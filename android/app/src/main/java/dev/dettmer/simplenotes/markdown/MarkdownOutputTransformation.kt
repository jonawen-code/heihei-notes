// Version: V2.3.0-heynote
package dev.dettmer.simplenotes.markdown

import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ParagraphStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/** Länge der `***`/`___`-Marker — Bold (`**`) und Italic (`*`) kommen mit 1/2 aus. */
private const val BOLD_ITALIC_MARKER_LEN = 3

private val mdHeadingRegex = Regex("""^(#{1,3})\s+(.+)$""")
private val mdListRegex = Regex("""^(\s*)([-*+])\s+(.*)$""")
private val mdOrderedListRegex = Regex("""^(\s*)(\d+)\.\s+(.*)$""")
private val mdHorizontalRuleRegex = Regex("""^\s*([-*_])\s*(?:\1\s*){2,}$""")

/** Tabellenzeile im Roh-Editor: beginnt mit einer Pipe (führende Pipe ist im Editor Konvention). */
private val mdTableRowRegex = Regex("""^\s*\|.*$""")

/**
 * 所见即所得（WYSIWYG）富文本渲染转换器：
 * - 在编辑态隐藏 `**`、`*`、`~~`、`==`、`` ` ``、`# ` 等原始 Markdown 控制符；
 * - 将 `- [ ] ` / `- [x] ` 渲染为可点击切换的 `☐ ` / `☑ `，无序列表渲染为 `• `，分割线渲染为 `──────────`；
 * - 底层 `TextFieldState` 与磁盘/WebDAV 同步始终保持 100% 纯标准 Markdown 源码，零格式破坏。
 */
class MarkdownOutputTransformation(
    private val linkColor: Color,
    private val codeBackground: Color,
    private val codeColor: Color,
    private val markerColor: Color,
    private val fontSizeMultiplier: Float = 1.0f,
    private val highlightBackground: Color = HighlightBackgroundLight,
    private val highlightColor: Color = HighlightContentLight
) : OutputTransformation {
    private val headingSize1 = (24 * fontSizeMultiplier).sp
    private val headingSize2 = (20 * fontSizeMultiplier).sp
    private val headingSize3 = (18 * fontSizeMultiplier).sp

    override fun TextFieldBuffer.transformOutput() {
        val text = toString()
        val plan = computeWysiwygPlan(text)
        // 反向应用替换/隐藏编辑，确保前置源坐标不被破坏
        for (edit in plan.edits.asReversed()) {
            replace(edit.start, edit.end, edit.replacement)
        }
        val displayLen = length
        for (pSpan in plan.paragraphStyles) {
            val dStart = mapSourceToDisplay(pSpan.start, plan.edits).coerceIn(0, displayLen)
            val dEnd = mapSourceToDisplay(pSpan.end, plan.edits).coerceIn(dStart, displayLen)
            if (dEnd > dStart) {
                addStyle(pSpan.style, dStart, dEnd)
            }
        }
        for (span in plan.styles) {
            val dStart = mapSourceToDisplay(span.start, plan.edits).coerceIn(0, displayLen)
            val dEnd = mapSourceToDisplay(span.end, plan.edits).coerceIn(dStart, displayLen)
            if (dEnd > dStart) {
                addStyle(span.style, dStart, dEnd)
            }
        }
    }

    /** 将源码偏移量映射为 WYSIWYG 展示偏移量（供光标跟随与滚动锚点使用）。 */
    internal fun toDisplayOffset(source: CharSequence, sourceOffset: Int): Int {
        val text = source.toString()
        val plan = computeWysiwygPlan(text)
        return mapSourceToDisplay(sourceOffset.coerceIn(0, text.length), plan.edits)
    }

    /** 将 WYSIWYG 展示偏移量反向映射为源码偏移量（供点击复选框切换与预览跳转使用）。 */
    internal fun toSourceOffset(source: CharSequence, displayOffset: Int): Int {
        val text = source.toString()
        val plan = computeWysiwygPlan(text)
        return mapDisplayToSource(displayOffset.coerceAtLeast(0), plan.edits, text.length)
    }

    internal fun computeMarkdownSpans(text: String): List<StyleSpan> = computeWysiwygPlan(text).styles

    private fun computeWysiwygPlan(text: String): WysiwygPlan {
        val codeRanges = findCodeBlockRanges(text)
        val htmlRanges = findHtmlBlockRanges(text)
        val excludedRanges = codeRanges + htmlRanges
        val rawEdits = mutableListOf<TextEdit>()
        val styles = mutableListOf<StyleSpan>()
        val paragraphStyles = mutableListOf<ParagraphSpan>()
        collectLineStylesAndEdits(text, excludedRanges, rawEdits, styles, paragraphStyles)
        collectCodeBlockStyles(text, codeRanges, styles)
        collectHtmlBlockStyles(text, htmlRanges, styles)
        collectInlineStylesAndEdits(text, excludedRanges, rawEdits, styles)

        val nonOverlapping = deduplicateEdits(rawEdits)
        // 长无空格词（Base64 等）保护：仅在不与 Markdown 隐藏区间重叠处插入 LAYOUT_BREAK
        val cuts = layoutBreakPositions(text).filter { cut ->
            nonOverlapping.none { cut in it.start..it.end }
        }.map { cut -> TextEdit(cut, cut, LAYOUT_BREAK.toString()) }

        val mergedEdits = (nonOverlapping + cuts).sortedWith(compareBy<TextEdit> { it.start }.thenBy { it.end })
        return WysiwygPlan(edits = mergedEdits, styles = styles, paragraphStyles = paragraphStyles)
    }

    private fun deduplicateEdits(edits: List<TextEdit>): List<TextEdit> {
        if (edits.size <= 1) return edits
        val sorted = edits.sortedWith(compareBy<TextEdit> { it.start }.thenBy { it.end })
        val result = ArrayList<TextEdit>(sorted.size)
        var lastEnd = -1
        for (edit in sorted) {
            if (edit.start >= lastEnd) {
                result.add(edit)
                lastEnd = edit.end
            }
        }
        return result
    }

    private fun collectLineStylesAndEdits(
        text: String,
        codeRanges: List<IntRange>,
        edits: MutableList<TextEdit>,
        styles: MutableList<StyleSpan>,
        paragraphStyles: MutableList<ParagraphSpan>
    ) {
        var lineStart = 0
        for (line in text.split('\n')) {
            if (codeRanges.none { lineStart in it }) {
                lineStylesAndEdits(text, line, lineStart, edits, styles, paragraphStyles)
            }
            lineStart += line.length + 1
        }
    }

    private fun lineStylesAndEdits(
        fullText: String,
        line: String,
        lineStart: Int,
        edits: MutableList<TextEdit>,
        styles: MutableList<StyleSpan>,
        paragraphStyles: MutableList<ParagraphSpan>
    ) {
        // V2.3.0-heynote: ParagraphStyle 区间必须包含行尾 '\n'，否则 Compose MultiParagraph
        // 会将 '\n' 拆成独立空白段落，导致编辑态下列表/编号行距暴增 2~3 倍！
        val lineEnd = lineStart + line.length
        val paraEnd = if (lineEnd < fullText.length && fullText[lineEnd] == '\n') lineEnd + 1 else lineEnd
        val headingMatch = mdHeadingRegex.matchEntire(line)
        val taskMatch = MarkdownEngine.TASK_LIST_REGEX.matchEntire(line)
        val listMatch = mdListRegex.matchEntire(line)
        val orderedMatch = mdOrderedListRegex.matchEntire(line)
        val marker = SpanStyle(color = markerColor)
        when {
            mdHorizontalRuleRegex.matchEntire(line) != null -> {
                edits += TextEdit(lineStart, lineStart + line.length, "──────────")
                styles += StyleSpan(
                    lineStart,
                    lineStart + line.length,
                    SpanStyle(color = markerColor, letterSpacing = 0.05.em)
                )
            }
            headingMatch != null -> {
                val level = headingMatch.groupValues[1].length.coerceAtMost(3)
                val prefixLen = level + 1
                val fontSize = when (level) {
                    1 -> headingSize1
                    2 -> headingSize2
                    else -> headingSize3
                }
                // WYSIWYG：隐藏 `# ` / `## ` / `### ` 控制符，直接渲染标题层级样式
                edits += TextEdit(lineStart, lineStart + prefixLen, "")
                styles += StyleSpan(
                    lineStart + prefixLen,
                    lineStart + line.length,
                    SpanStyle(fontWeight = FontWeight.Bold, fontSize = fontSize)
                )
            }
            taskMatch != null -> {
                val isChecked = taskMatch.groupValues[1].lowercase() == "x"
                val taskText = taskMatch.groupValues[2]
                val leadingIndent = line.takeWhile { it == ' ' || it == '\t' }.length
                val closeBracketIdx = line.indexOf(']')
                val markerEnd = if (closeBracketIdx >= 0) {
                    val afterBracket = closeBracketIdx + 1
                    if (afterBracket < line.length && line[afterBracket] == ' ') afterBracket + 1 else afterBracket
                } else {
                    line.length - taskText.length
                }
                val glyph = if (isChecked) "☑ " else "☐ "
                edits += TextEdit(lineStart + leadingIndent, lineStart + markerEnd, glyph)
                val prefixLen = line.length - taskText.length
                if (isChecked && taskText.isNotEmpty()) {
                    styles += StyleSpan(
                        lineStart + prefixLen,
                        lineStart + line.length,
                        SpanStyle(textDecoration = TextDecoration.LineThrough, color = markerColor)
                    )
                }
                val hangSp = ((22 + leadingIndent * 6) * fontSizeMultiplier).sp
                paragraphStyles += ParagraphSpan(
                    lineStart,
                    paraEnd,
                    ParagraphStyle(textIndent = TextIndent(firstLine = 0.sp, restLine = hangSp))
                )
            }
            listMatch != null -> {
                val indentLen = listMatch.groupValues[1].length
                val bulletStart = lineStart + indentLen
                edits += TextEdit(bulletStart, bulletStart + 1, "•")
                val hangSp = ((16 + indentLen * 6) * fontSizeMultiplier).sp
                paragraphStyles += ParagraphSpan(
                    lineStart,
                    paraEnd,
                    ParagraphStyle(textIndent = TextIndent(firstLine = 0.sp, restLine = hangSp))
                )
            }
            orderedMatch != null -> {
                val indentLen = orderedMatch.groupValues[1].length
                val numDigits = orderedMatch.groupValues[2].length
                val baseHang = when {
                    numDigits >= 3 -> 34
                    numDigits == 2 -> 28
                    else -> 22
                }
                val hangSp = ((baseHang + indentLen * 6) * fontSizeMultiplier).sp
                paragraphStyles += ParagraphSpan(
                    lineStart,
                    paraEnd,
                    ParagraphStyle(textIndent = TextIndent(firstLine = 0.sp, restLine = hangSp))
                )
            }
            mdTableRowRegex.matchEntire(line) != null -> tableStyles(line, lineStart, marker, styles)
        }
    }

    private fun tableStyles(line: String, lineStart: Int, marker: SpanStyle, styles: MutableList<StyleSpan>) {
        if (MarkdownEngine.isTableDelimiterRow(line)) {
            styles += StyleSpan(lineStart, lineStart + line.length, marker)
            return
        }
        line.forEachIndexed { idx, c ->
            if (c == '|' && (idx == 0 || line[idx - 1] != '\\')) {
                styles += StyleSpan(lineStart + idx, lineStart + idx + 1, marker)
            }
        }
    }

    private fun collectCodeBlockStyles(
        text: String,
        codeRanges: List<IntRange>,
        styles: MutableList<StyleSpan>
    ) {
        val blockStyle = SpanStyle(fontFamily = FontFamily.Monospace, background = codeBackground, color = codeColor)
        val markerStyle = SpanStyle(color = markerColor)
        for (range in codeRanges) {
            styles += StyleSpan(range.first, range.last + 1, blockStyle)
            val firstNewline = text.indexOf('\n', range.first)
            val openFenceEnd = if (firstNewline < 0) range.last + 1 else firstNewline + 1
            styles += StyleSpan(range.first, openFenceEnd, markerStyle)
            val lastNewlineBeforeClose = text.lastIndexOf('\n', range.last - 1)
            val closeFenceStart = if (lastNewlineBeforeClose < 0) range.first else lastNewlineBeforeClose + 1
            if (closeFenceStart > openFenceEnd) {
                styles += StyleSpan(closeFenceStart, range.last + 1, markerStyle)
            }
        }
    }

    private fun collectHtmlBlockStyles(
        text: String,
        htmlRanges: List<IntRange>,
        styles: MutableList<StyleSpan>
    ) {
        if (htmlRanges.isEmpty()) return
        val tagStyle = SpanStyle(color = markerColor, fontFamily = FontFamily.Monospace)
        for (range in htmlRanges) {
            val slice = text.substring(range.first, (range.last + 1).coerceAtMost(text.length))
            for (tag in HTML_TAG_HIGHLIGHT_REGEX.findAll(slice)) {
                styles += StyleSpan(range.first + tag.range.first, range.first + tag.range.last + 1, tagStyle)
            }
        }
    }

    private fun collectInlineStylesAndEdits(
        text: String,
        codeRanges: List<IntRange>,
        edits: MutableList<TextEdit>,
        styles: MutableList<StyleSpan>
    ) {
        val masked = buildString(text.length) {
            text.forEachIndexed { i, c -> append(if (codeRanges.any { i in it }) ' ' else c) }
        }
        for (match in INLINE_COMBINED_REGEX.findAll(masked)) {
            inlineStylesAndEdits(match, edits, styles)
        }
    }

    @Suppress("CyclomaticComplexMethod")
    private fun inlineStylesAndEdits(
        match: MatchResult,
        edits: MutableList<TextEdit>,
        styles: MutableList<StyleSpan>
    ) {
        val start = match.range.first
        val end = match.range.last + 1
        when {
            match.groups[INLINE_GROUP_BOLD_ITALIC_ASTERISK] != null ||
                match.groups[INLINE_GROUP_BOLD_ITALIC_UNDERSCORE] != null -> {
                edits += TextEdit(start, start + BOLD_ITALIC_MARKER_LEN, "")
                edits += TextEdit(end - BOLD_ITALIC_MARKER_LEN, end, "")
                styles += StyleSpan(
                    start + BOLD_ITALIC_MARKER_LEN,
                    end - BOLD_ITALIC_MARKER_LEN,
                    SpanStyle(fontWeight = FontWeight.Bold, fontStyle = FontStyle.Italic)
                )
            }
            match.groups[INLINE_GROUP_BOLD_ASTERISK] != null ||
                match.groups[INLINE_GROUP_BOLD_UNDERSCORE] != null -> {
                edits += TextEdit(start, start + 2, "")
                edits += TextEdit(end - 2, end, "")
                styles += StyleSpan(start + 2, end - 2, SpanStyle(fontWeight = FontWeight.Bold))
            }
            match.groups[INLINE_GROUP_STRIKETHROUGH] != null -> {
                edits += TextEdit(start, start + 2, "")
                edits += TextEdit(end - 2, end, "")
                styles += StyleSpan(start + 2, end - 2, SpanStyle(textDecoration = TextDecoration.LineThrough))
            }
            match.groups[INLINE_GROUP_ITALIC_ASTERISK] != null ||
                match.groups[INLINE_GROUP_ITALIC_UNDERSCORE] != null -> {
                edits += TextEdit(start, start + 1, "")
                edits += TextEdit(end - 1, end, "")
                styles += StyleSpan(start + 1, end - 1, SpanStyle(fontStyle = FontStyle.Italic))
            }
            match.groups[INLINE_GROUP_INLINE_CODE] != null -> {
                edits += TextEdit(start, start + 1, "")
                edits += TextEdit(end - 1, end, "")
                styles += StyleSpan(
                    start + 1,
                    end - 1,
                    SpanStyle(fontFamily = FontFamily.Monospace, background = codeBackground, color = codeColor)
                )
            }
            match.groups[INLINE_GROUP_LINK_TEXT] != null -> {
                val textEnd = start + 1 + match.groupValues[INLINE_GROUP_LINK_TEXT].length
                edits += TextEdit(start, start + 1, "")
                edits += TextEdit(textEnd, end, "")
                styles += StyleSpan(
                    start + 1,
                    textEnd,
                    SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)
                )
            }
            match.groups[INLINE_GROUP_IMAGE_ASSET] != null -> {
                // 图片在编辑态通过 TextNoteContent 按正文原始位置分段原地渲染，此处不再替换为“🖼 图片”徽章
            }
            match.groups[INLINE_GROUP_HIGHLIGHT] != null -> {
                // WYSIWYG：隐藏原始 `==` 标记，直接渲染荧光笔高亮底色
                edits += TextEdit(start, start + 2, "")
                edits += TextEdit(end - 2, end, "")
                styles += StyleSpan(
                    start + 2,
                    end - 2,
                    SpanStyle(background = highlightBackground, color = highlightColor)
                )
            }
            else -> {
                val trimmed = match.value.trimEnd('!', '?', ',', '.', ';', ':')
                val urlEnd = start + trimmed.length
                if (urlEnd > start) {
                    styles += StyleSpan(start, urlEnd, SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
                }
            }
        }
    }
}

private data class TextEdit(val start: Int, val end: Int, val replacement: String)

private data class ParagraphSpan(val start: Int, val end: Int, val style: ParagraphStyle)

private data class WysiwygPlan(
    val edits: List<TextEdit>,
    val styles: List<StyleSpan>,
    val paragraphStyles: List<ParagraphSpan>
)

private fun mapSourceToDisplay(sourceOffset: Int, edits: List<TextEdit>): Int {
    var delta = 0
    for (edit in edits) {
        when {
            edit.end <= sourceOffset -> delta += edit.replacement.length - (edit.end - edit.start)
            edit.start < sourceOffset -> return edit.start + delta + edit.replacement.length
            else -> break
        }
    }
    return sourceOffset + delta
}

private fun mapDisplayToSource(displayOffset: Int, edits: List<TextEdit>, sourceLength: Int): Int {
    var delta = 0
    for (edit in edits) {
        val dStart = edit.start + delta
        val dEnd = dStart + edit.replacement.length
        when {
            displayOffset <= dStart -> return (displayOffset - delta).coerceIn(0, sourceLength)
            displayOffset < dEnd -> return edit.start.coerceIn(0, sourceLength)
            else -> delta += edit.replacement.length - (edit.end - edit.start)
        }
    }
    return (displayOffset - delta).coerceIn(0, sourceLength)
}

internal fun findCodeBlockRanges(text: String): List<IntRange> {
    val ranges = mutableListOf<IntRange>()
    var charOffset = 0
    var inBlock = false
    var blockStart = 0
    for (line in text.split('\n')) {
        if (line.trimStart().startsWith("```")) {
            if (!inBlock) {
                blockStart = charOffset
                inBlock = true
            } else {
                ranges.add(blockStart..charOffset + line.length)
                inBlock = false
            }
        }
        charOffset += line.length + 1
    }
    return ranges
}

private val HTML_TAG_HIGHLIGHT_REGEX = Regex("""<[^>]+>""")

internal fun findHtmlBlockRanges(text: String): List<IntRange> {
    val ranges = mutableListOf<IntRange>()
    val lines = text.split('\n')
    var i = 0
    var charOffset = 0
    while (i < lines.size) {
        val line = lines[i]
        val openMatch = MarkdownEngine.HTML_BLOCK_OPEN_REGEX.find(line)
        if (openMatch != null) {
            val tagName = openMatch.groupValues[1].lowercase()
            val tokenRegex = Regex("""<(/?)$tagName\b[^>]*>""", RegexOption.IGNORE_CASE)
            val blockStart = charOffset
            var depth = 0
            var blockEnd = charOffset + line.length
            while (i < lines.size) {
                val cur = lines[i]
                for (m in tokenRegex.findAll(cur)) {
                    if (m.groupValues[1] == "/") depth-- else depth++
                }
                blockEnd = charOffset + cur.length
                charOffset += cur.length + 1
                i++
                if (depth <= 0) break
            }
            ranges.add(blockStart..blockEnd)
        } else {
            charOffset += line.length + 1
            i++
        }
    }
    return ranges
}

internal data class StyleSpan(val start: Int, val end: Int, val style: SpanStyle)
// Version: V2.0-HeyNote
