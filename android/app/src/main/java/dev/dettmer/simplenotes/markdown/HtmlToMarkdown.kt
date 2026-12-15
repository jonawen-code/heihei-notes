// Version: V2.0-HeyNote
package dev.dettmer.simplenotes.markdown

/**
 * Converts an HTML clipboard fragment (`text/html`) to Markdown for routine formatting
 * (links, bold, italic, strikethrough, highlight, inline code, H1–H3 headings, ordered/
 * unordered/task lists, simple flat tables, horizontal rules, fenced code blocks), while
 * preserving complex tables (`colspan`/`rowspan`, nested tables, multi-block cells, etc.)
 * and rich HTML blocks (`<details>`, `<dl>`) as clean, sanitized HTML fragments for
 * faithful rendering in read/preview mode.
 *
 * Crash-safe: any failure (or an empty/unchanged result) returns [fallback].
 */
@Suppress("TooManyFunctions", "LargeClass")
object HtmlToMarkdown {
    /**
     * Sanity-Cap gegen absurde Clips. Gemessen wird gegen das style-gestrippte HTML
     * (siehe [stripStyleAttributes]).
     */
    const val MAX_HTML_LENGTH = 8_000_000

    private val STYLE_ATTR_REGEX = Regex("""\sstyle\s*=\s*("[^"]*"|'[^']*')""", RegexOption.IGNORE_CASE)

    /**
     * Strips inline `style="…"` attributes for cheap size measurement against [MAX_HTML_LENGTH].
     */
    fun stripStyleAttributes(html: String): String = STYLE_ATTR_REGEX.replace(html, "")

    private const val MAX_HEADING_LEVEL = 3
    private const val INLINE_NEST_PASSES = 6
    private const val LIST_NEST_PASSES = 6
    private const val MAX_SPAN_VALUE = 50
    private const val CODE_PLACEHOLDER_MARK = '\u0001'
    private const val HTML_PLACEHOLDER_MARK = '\u0002'

    private val IGNORE_DOTALL = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)

    private val SCRIPT_STYLE_REGEX =
        Regex("""<(script|style)\b[^>]*>.*?</\1>""", IGNORE_DOTALL)
    private val DANGEROUS_BLOCK_REGEX = Regex(
        """<(script|style|iframe|object|embed|form|svg|noscript|canvas|audio|video|template)\b[^>]*>.*?</\1>""",
        IGNORE_DOTALL
    )
    private val DANGEROUS_VOID_REGEX = Regex(
        """<(?:meta|link|base|input|button|script|iframe|object|embed)\b[^>]*/?>""",
        RegexOption.IGNORE_CASE
    )
    private val COMMENT_REGEX = Regex("""<!--.*?-->""", RegexOption.DOT_MATCHES_ALL)
    private val WHITESPACE_REGEX = Regex("""\s+""")

    private val PRE_REGEX = Regex("""<pre\b[^>]*>(.*?)</pre>""", IGNORE_DOTALL)
    private val PRE_BR_REGEX = Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE)

    private val ANCHOR_REGEX =
        Regex("""<a\b[^>]*\bhref\s*=\s*["']([^"']*)["'][^>]*>(.*?)</a>""", IGNORE_DOTALL)
    private val BOLD_REGEX = Regex("""<(?:b|strong)\b([^>]*)>(.*?)</(?:b|strong)>""", IGNORE_DOTALL)
    private val BOLD_NORMAL_WEIGHT_REGEX =
        Regex("""font-weight\s*:\s*(?:normal|[1-4]00)\b""", RegexOption.IGNORE_CASE)
    private val SPAN_BOLD_REGEX = Regex(
        """<span\b[^>]*style\s*=\s*["'][^"']*font-weight\s*:\s*(?:bold|[6-9]00)[^"']*["'][^>]*>(.*?)</span>""",
        IGNORE_DOTALL
    )
    private val ITALIC_REGEX = Regex("""<(?:i|em)\b[^>]*>(.*?)</(?:i|em)>""", IGNORE_DOTALL)
    private val SPAN_ITALIC_REGEX = Regex(
        """<span\b[^>]*style\s*=\s*["'][^"']*font-style\s*:\s*italic[^"']*["'][^>]*>(.*?)</span>""",
        IGNORE_DOTALL
    )
    private val STRIKE_REGEX =
        Regex("""<(?:s|strike|del)\b[^>]*>(.*?)</(?:s|strike|del)>""", IGNORE_DOTALL)
    private val SPAN_STRIKE_REGEX = Regex(
        """<span\b[^>]*style\s*=\s*["'][^"']*text-decoration\s*:\s*line-through[^"']*["'][^>]*>(.*?)</span>""",
        IGNORE_DOTALL
    )
    private val MARK_REGEX = Regex("""<mark\b[^>]*>(.*?)</mark>""", IGNORE_DOTALL)
    private val CODE_REGEX = Regex("""<code\b[^>]*>(.*?)</code>""", IGNORE_DOTALL)
    private val HEADING_REGEX = Regex("""<h([1-6])\b[^>]*>(.*?)</h[1-6]>""", IGNORE_DOTALL)
    private val BLOCKQUOTE_REGEX = Regex("""<blockquote\b[^>]*>(.*?)</blockquote>""", IGNORE_DOTALL)
    private val INNERMOST_OL_REGEX =
        Regex("""<ol\b[^>]*>((?:(?!<(?:ol|ul)\b).)*?)</ol>""", IGNORE_DOTALL)
    private val INNERMOST_LI_REGEX =
        Regex("""<li\b[^>]*>((?:(?!<li\b)(?!</li>).)*)</li>""", IGNORE_DOTALL)
    private val CHECKBOX_INPUT_REGEX =
        Regex("""^\s*<input\b[^>]*\btype\s*=\s*["']checkbox["'][^>]*>""", RegexOption.IGNORE_CASE)
    private val CHECKED_ATTR_REGEX = Regex("""\bchecked\b""", RegexOption.IGNORE_CASE)
    private val HR_REGEX = Regex("""<hr\b[^>]*/?>""", RegexOption.IGNORE_CASE)
    private val BLOCK_BREAK_REGEX =
        Regex("""<br\s*/?>|</p>|</div>|</tr>|</h[1-6]>""", RegexOption.IGNORE_CASE)

    // Table classification & conversion regexes
    private val COMPLEX_SPAN_REGEX =
        Regex("""\b(?:colspan|rowspan)\s*=\s*["']?\s*(?!1\b)\d+""", RegexOption.IGNORE_CASE)
    private val NESTED_TABLE_REGEX = Regex("""<table\b""", RegexOption.IGNORE_CASE)
    private val COMPLEX_TABLE_SECTION_REGEX =
        Regex("""<(?:caption|tfoot|colgroup)\b""", RegexOption.IGNORE_CASE)
    private val THEAD_REGEX = Regex("""<thead\b[^>]*>(.*?)</thead>""", IGNORE_DOTALL)
    private val TR_REGEX = Regex("""<tr\b[^>]*>(.*?)</tr>""", IGNORE_DOTALL)
    private val TR_OPEN_REGEX = Regex("""<tr\b""", RegexOption.IGNORE_CASE)
    private val CELL_REGEX = Regex("""<(t[hd])\b[^>]*>(.*?)</\1>""", IGNORE_DOTALL)
    private val CELL_COMPLEX_BLOCK_REGEX =
        Regex("""<(?:br|ul|ol|li|pre|blockquote|h[1-6]|table|hr)\b""", RegexOption.IGNORE_CASE)
    private val P_OPEN_REGEX = Regex("""<p\b""", RegexOption.IGNORE_CASE)
    private val DIV_OPEN_REGEX = Regex("""<div\b""", RegexOption.IGNORE_CASE)

    // HTML sanitizer regexes
    private val HTML_TAG_REGEX = Regex("""<(/?)([a-zA-Z][a-zA-Z0-9:-]*)([^>]*)>""")
    private val ATTR_COLSPAN_REGEX = Regex("""\bcolspan\s*=\s*["']?(\d+)["']?""", RegexOption.IGNORE_CASE)
    private val ATTR_ROWSPAN_REGEX = Regex("""\browspan\s*=\s*["']?(\d+)["']?""", RegexOption.IGNORE_CASE)
    private val ATTR_SPAN_REGEX = Regex("""\bspan\s*=\s*["']?(\d+)["']?""", RegexOption.IGNORE_CASE)
    private val ATTR_ALIGN_REGEX =
        Regex("""\balign\s*=\s*["']?(left|center|right)["']?""", RegexOption.IGNORE_CASE)
    private val STYLE_TEXT_ALIGN_REGEX =
        Regex("""text-align\s*:\s*(left|center|right)\b""", RegexOption.IGNORE_CASE)
    private val ATTR_HREF_REGEX = Regex("""\bhref\s*=\s*(?:"([^"]*)"|'([^']*)')""", RegexOption.IGNORE_CASE)
    private val ATTR_OPEN_REGEX = Regex("""\bopen\b""", RegexOption.IGNORE_CASE)
    private val SAFE_HREF_REGEX = Regex("""^(?:https?://|mailto:|tel:)""", RegexOption.IGNORE_CASE)
    private val INTER_TAG_SPACE_REGEX = Regex(""">\s+<""")
    private val ROW_BREAK_FORMAT_REGEX =
        Regex("""(?=<(?:thead|tbody|tfoot|tr|caption|colgroup|summary|dt|dd)\b|</(?:table|thead|tbody|tfoot|details|dl)>)""", RegexOption.IGNORE_CASE)

    private val ANY_TAG_REGEX = Regex("""<[^>]+>""")
    private val SUMMARY_CELL_SEP_REGEX = Regex("""</t[hd]>\s*<t[hd]\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val SUMMARY_LINE_BREAK_REGEX =
        Regex("""<br\s*/?>|</tr>|</p>|</div>|</li>|</summary>|</dt>|</dd>""", RegexOption.IGNORE_CASE)
    private val NUMERIC_ENTITY_REGEX = Regex("""&#(x?)([0-9a-fA-F]+);""")
    private val TRIM_AROUND_NEWLINE_REGEX = Regex("""[ \t]*\n[ \t]*""")
    private val MULTI_NEWLINE_REGEX = Regex("""\n{3,}""")

    private val ALLOWED_HTML_TAGS = setOf(
        "table", "caption", "colgroup", "col", "thead", "tbody", "tfoot", "tr", "th", "td",
        "p", "div", "span", "br", "hr", "strong", "b", "em", "i", "u", "s", "del", "mark",
        "code", "pre", "sub", "sup", "ul", "ol", "li", "a", "h1", "h2", "h3", "h4", "h5", "h6",
        "blockquote", "details", "summary", "dl", "dt", "dd"
    )

    private val RICH_TAG_REGEX = Regex(
        """<(a|b|strong|i|em|s|strike|del|mark|code|h[1-6]|li|ol|ul|br|p|hr|pre|blockquote|table|thead|tbody|tfoot|tr|td|th|details|summary|dl|dt|dd|sup|sub)\b""",
        RegexOption.IGNORE_CASE
    )
    private val RICH_STYLE_REGEX = Regex(
        """<span\b[^>]*style\s*=\s*["'][^"']*(?:font-weight\s*:\s*(?:bold|[6-9]00)""" +
            """|font-style\s*:\s*italic|text-decoration\s*:\s*line-through)""",
        RegexOption.IGNORE_CASE
    )
    private val CHECKBOX_TAG_REGEX =
        Regex("""<input\b[^>]*\btype\s*=\s*["']checkbox["']""", RegexOption.IGNORE_CASE)

    /** Cheap pre-check: does [html] contain any tag/style we convert or preserve? */
    fun hasRichContent(html: String): Boolean =
        RICH_TAG_REGEX.containsMatchIn(html) ||
            RICH_STYLE_REGEX.containsMatchIn(html) ||
            CHECKBOX_TAG_REGEX.containsMatchIn(html)

    /** Convert [html]; on failure or empty/unchanged output return [fallback]. */
    // Logger unavailable (pure JVM object; used in unit tests) — swallow is intentional by contract
    @Suppress("TooGenericExceptionCaught", "SwallowedException", "CyclomaticComplexMethod", "LongMethod")
    fun convert(html: String, fallback: String): String = try {
        var s = SCRIPT_STYLE_REGEX.replace(html, " ")
        s = COMMENT_REGEX.replace(s, " ")

        // 1. Extract complex HTML fragments (complex tables, <details>, <dl>) and convert
        //    simple flat tables to GFM Markdown tables before general passes run.
        val preservedBlocks = mutableListOf<String>()
        s = extractHtmlTables(s, preservedBlocks)
        s = extractBalancedHtmlTag(s, "details", preservedBlocks)
        s = extractBalancedHtmlTag(s, "dl", preservedBlocks)

        // 2. Pull remaining <pre>/<pre><code> blocks out before whitespace collapsing so
        //    internal line breaks and indentation survive.
        val codeBlocks = mutableListOf<String>()
        s = PRE_REGEX.replace(s) { m ->
            val withBreaks = PRE_BR_REGEX.replace(m.groupValues[1], "\n")
            codeBlocks.add(decodeEntities(stripTags(withBreaks)).trim('\n', ' '))
            "$CODE_PLACEHOLDER_MARK${codeBlocks.size - 1}$CODE_PLACEHOLDER_MARK"
        }

        s = WHITESPACE_REGEX.replace(s, " ") // normalize: only block tags create newlines
        s = convertInlineHtml(s)

        // 3. Block elements → Markdown newlines.
        s = HEADING_REGEX.replace(s) { m ->
            val level = m.groupValues[1].toInt().coerceAtMost(MAX_HEADING_LEVEL)
            "\n${"#".repeat(level)} ${stripTags(m.groupValues[2]).trim()}\n"
        }
        s = BLOCKQUOTE_REGEX.replace(s) { m ->
            val lines = BLOCK_BREAK_REGEX.replace(m.groupValues[1], "\n")
                .let { decodeEntities(stripTags(it)) }
                .split("\n")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            if (lines.isEmpty()) "" else "\n\n${lines.joinToString("\n") { "> $it" }}\n\n"
        }
        s = listItemsToMarkdown(s)
        s = HR_REGEX.replace(s, "\n\n---\n\n")
        s = BLOCK_BREAK_REGEX.replace(s, "\n")

        s = decodeEntities(stripTags(s))
        s = TRIM_AROUND_NEWLINE_REGEX.replace(s, "\n")
        s = MULTI_NEWLINE_REGEX.replace(s, "\n\n").trim()
        s = restoreCodeBlocks(s, codeBlocks)
        s = restorePreservedBlocks(s, preservedBlocks)
        if (codeBlocks.isNotEmpty() || preservedBlocks.isNotEmpty()) {
            s = MULTI_NEWLINE_REGEX.replace(s, "\n\n").trim()
        }

        if (s.isEmpty() || s == fallback) fallback else s
    } catch (e: Exception) {
        fallback
    }

    /**
     * Sanitizes an HTML fragment (such as a complex `<table>`, `<details>`, or `<dl>`) into a
     * clean, safe, minimal semantic HTML snippet: strips scripts/styles/event handlers/classes/
     * bloated inline styles, keeping only allowlisted tags and structural attributes.
     */
    @Suppress("CyclomaticComplexMethod")
    fun sanitizeHtmlFragment(rawHtml: String): String {
        var s = DANGEROUS_BLOCK_REGEX.replace(rawHtml, "")
        s = COMMENT_REGEX.replace(s, "")
        s = DANGEROUS_VOID_REGEX.replace(s, "")
        s = WHITESPACE_REGEX.replace(s, " ")

        s = HTML_TAG_REGEX.replace(s) { m ->
            val isClosing = m.groupValues[1] == "/"
            val tag = m.groupValues[2].lowercase()
            val rawAttrs = m.groupValues[3]
            if (tag !in ALLOWED_HTML_TAGS) return@replace ""
            if (isClosing) return@replace "</$tag>"
            if (tag == "br" || tag == "hr") return@replace "<$tag>"

            val attrs = buildString {
                when (tag) {
                    "td", "th" -> {
                        ATTR_COLSPAN_REGEX.find(rawAttrs)?.groupValues?.get(1)?.toIntOrNull()
                            ?.takeIf { it in 2..MAX_SPAN_VALUE }
                            ?.let { append(" colspan=\"$it\"") }
                        ATTR_ROWSPAN_REGEX.find(rawAttrs)?.groupValues?.get(1)?.toIntOrNull()
                            ?.takeIf { it in 2..MAX_SPAN_VALUE }
                            ?.let { append(" rowspan=\"$it\"") }
                        extractSafeAlign(rawAttrs)?.let { append(" align=\"$it\"") }
                    }
                    "col", "colgroup" -> {
                        ATTR_SPAN_REGEX.find(rawAttrs)?.groupValues?.get(1)?.toIntOrNull()
                            ?.takeIf { it in 2..MAX_SPAN_VALUE }
                            ?.let { append(" span=\"$it\"") }
                    }
                    "a" -> {
                        val hrefMatch = ATTR_HREF_REGEX.find(rawAttrs)
                        val href = hrefMatch?.let {
                            it.groupValues[1].ifEmpty { it.groupValues[2] }
                        }?.trim().orEmpty()
                        if (SAFE_HREF_REGEX.containsMatchIn(href)) {
                            val escaped = href.replace("\"", "&quot;")
                            append(" href=\"$escaped\"")
                        }
                    }
                    "details" -> {
                        if (ATTR_OPEN_REGEX.containsMatchIn(rawAttrs)) append(" open")
                    }
                    "p", "div", "h1", "h2", "h3", "h4", "h5", "h6" -> {
                        extractSafeAlign(rawAttrs)?.takeIf { it != "left" }
                            ?.let { append(" align=\"$it\"") }
                    }
                }
            }
            "<$tag$attrs>"
        }

        s = INTER_TAG_SPACE_REGEX.replace(s, "><")
        s = ROW_BREAK_FORMAT_REGEX.replace(s, "\n")
        return s.trim()
    }

    /** Extracts a readable plain-text summary from an HTML block (for cards, widgets, PDF/image export). */
    fun extractPlainSummary(html: String): String {
        var s = DANGEROUS_BLOCK_REGEX.replace(html, " ")
        s = COMMENT_REGEX.replace(s, " ")
        s = SUMMARY_CELL_SEP_REGEX.replace(s, " · ")
        s = SUMMARY_LINE_BREAK_REGEX.replace(s, "\n")
        s = decodeEntities(stripTags(s))
        s = TRIM_AROUND_NEWLINE_REGEX.replace(s, "\n")
        s = MULTI_NEWLINE_REGEX.replace(s, "\n").trim()
        return s
    }

    private fun extractSafeAlign(rawAttrs: String): String? {
        val attrAlign = ATTR_ALIGN_REGEX.find(rawAttrs)?.groupValues?.get(1)?.lowercase()
        if (attrAlign != null) return attrAlign
        return STYLE_TEXT_ALIGN_REGEX.find(rawAttrs)?.groupValues?.get(1)?.lowercase()
    }

    private fun extractHtmlTables(html: String, preservedBlocks: MutableList<String>): String {
        val ranges = findBalancedTagRanges(html, "table")
        if (ranges.isEmpty()) return html
        return buildString(html.length) {
            var cursor = 0
            for (range in ranges) {
                if (range.first > cursor) append(html.substring(cursor, range.first))
                val tableHtml = html.substring(range.first, range.last + 1)
                val replacement = if (!isComplexHtmlTable(tableHtml)) {
                    tryConvertSimpleTableToMarkdown(tableHtml) ?: sanitizeHtmlFragment(tableHtml)
                } else {
                    sanitizeHtmlFragment(tableHtml)
                }
                if (replacement.isNotBlank()) {
                    val idx = preservedBlocks.size
                    preservedBlocks.add(replacement)
                    append("\n$HTML_PLACEHOLDER_MARK$idx$HTML_PLACEHOLDER_MARK\n")
                }
                cursor = range.last + 1
            }
            if (cursor < html.length) append(html.substring(cursor))
        }
    }

    private fun extractBalancedHtmlTag(
        html: String,
        tagName: String,
        preservedBlocks: MutableList<String>
    ): String {
        val ranges = findBalancedTagRanges(html, tagName)
        if (ranges.isEmpty()) return html
        return buildString(html.length) {
            var cursor = 0
            for (range in ranges) {
                if (range.first > cursor) append(html.substring(cursor, range.first))
                val raw = html.substring(range.first, range.last + 1)
                val clean = sanitizeHtmlFragment(raw)
                if (clean.isNotBlank()) {
                    val idx = preservedBlocks.size
                    preservedBlocks.add(clean)
                    append("\n$HTML_PLACEHOLDER_MARK$idx$HTML_PLACEHOLDER_MARK\n")
                }
                cursor = range.last + 1
            }
            if (cursor < html.length) append(html.substring(cursor))
        }
    }

    /**
     * Balanced scanner for outermost `<tagName ...>...</tagName>` ranges, safe for nested tables.
     */
    private fun findBalancedTagRanges(html: String, tagName: String): List<IntRange> {
        val tokenRegex = Regex("""<(/?)$tagName\b[^>]*>""", RegexOption.IGNORE_CASE)
        val ranges = mutableListOf<IntRange>()
        var depth = 0
        var outerStart = -1
        for (match in tokenRegex.findAll(html)) {
            val isClose = match.groupValues[1] == "/"
            if (!isClose) {
                if (depth == 0) outerStart = match.range.first
                depth++
            } else if (depth > 0) {
                depth--
                if (depth == 0 && outerStart >= 0) {
                    ranges.add(outerStart..match.range.last)
                    outerStart = -1
                }
            }
        }
        return ranges
    }

    private fun isComplexHtmlTable(tableHtml: String): Boolean {
        if (COMPLEX_SPAN_REGEX.containsMatchIn(tableHtml)) return true
        if (tableHtml.length > 6 && NESTED_TABLE_REGEX.containsMatchIn(tableHtml.substring(6))) return true
        if (COMPLEX_TABLE_SECTION_REGEX.containsMatchIn(tableHtml)) return true
        THEAD_REGEX.find(tableHtml)?.let { thead ->
            if (TR_OPEN_REGEX.findAll(thead.groupValues[1]).count() > 1) return true
        }
        val rows = TR_REGEX.findAll(tableHtml).toList()
        if (rows.size < 2) return true
        var expectedCols = -1
        for (row in rows) {
            val cells = CELL_REGEX.findAll(row.groupValues[1]).toList()
            if (cells.isEmpty()) return true
            if (expectedCols < 0) {
                expectedCols = cells.size
            } else if (cells.size != expectedCols) {
                return true
            }
            for (cell in cells) {
                val cellHtml = cell.groupValues[2]
                if (CELL_COMPLEX_BLOCK_REGEX.containsMatchIn(cellHtml)) return true
                if (P_OPEN_REGEX.findAll(cellHtml).count() > 1) return true
                if (DIV_OPEN_REGEX.findAll(cellHtml).count() > 1) return true
            }
        }
        return expectedCols <= 0
    }

    private fun tryConvertSimpleTableToMarkdown(tableHtml: String): String? {
        val rowMatches = TR_REGEX.findAll(tableHtml).toList()
        if (rowMatches.size < 2) return null
        val rows = rowMatches.map { rowMatch ->
            CELL_REGEX.findAll(rowMatch.groupValues[1]).map { cellMatch ->
                val normalized = WHITESPACE_REGEX.replace(cellMatch.groupValues[2], " ")
                val inline = convertInlineHtml(normalized)
                decodeEntities(stripTags(inline))
                    .replace("\n", " ")
                    .replace("|", "\\|")
                    .trim()
            }.toList()
        }
        val colCount = rows.firstOrNull()?.size ?: 0
        if (colCount <= 0 || rows.any { it.size != colCount }) return null

        val header = rows.first().joinToString(separator = " | ", prefix = "| ", postfix = " |")
        val delimiter = (1..colCount).joinToString(separator = " | ", prefix = "| ", postfix = " |") { "---" }
        val body = rows.drop(1).joinToString("\n") { row ->
            row.joinToString(separator = " | ", prefix = "| ", postfix = " |")
        }
        return "$header\n$delimiter\n$body"
    }

    private fun convertInlineHtml(input: String): String {
        var s = input
        var pass = 0
        while (pass < INLINE_NEST_PASSES) {
            val before = s
            s = ANCHOR_REGEX.replace(s) { m ->
                val url = decodeEntities(m.groupValues[1]).trim()
                val text = decodeEntities(stripTags(m.groupValues[2])).trim()
                when {
                    url.isEmpty() -> text
                    text.isEmpty() -> url
                    else -> "[$text]($url)"
                }
            }
            s = BOLD_REGEX.replace(s) { m ->
                // Google Docs wraps whole pastes in <b style="font-weight:normal"
                // id="docs-internal-guid-…"> as an internal marker, not real bold.
                if (BOLD_NORMAL_WEIGHT_REGEX.containsMatchIn(m.groupValues[1])) {
                    m.groupValues[2]
                } else {
                    wrap(m.groupValues[2], "**")
                }
            }
            s = SPAN_BOLD_REGEX.replace(s) { wrap(it.groupValues[1], "**") }
            s = ITALIC_REGEX.replace(s) { wrap(it.groupValues[1], "*") }
            s = SPAN_ITALIC_REGEX.replace(s) { wrap(it.groupValues[1], "*") }
            s = STRIKE_REGEX.replace(s) { wrap(it.groupValues[1], "~~") }
            s = SPAN_STRIKE_REGEX.replace(s) { wrap(it.groupValues[1], "~~") }
            s = MARK_REGEX.replace(s) { wrap(it.groupValues[1], "==") }
            s = CODE_REGEX.replace(s) { wrap(it.groupValues[1], "`") }
            if (s == before) break
            pass++
        }
        return s
    }

    /**
     * Converts `<ol><li>` to `1. text` / `2. text` and `<ul><li>` to `- text` / `- [ ] text` /
     * `- [x] text`, innermost nesting first.
     */
    private fun listItemsToMarkdown(html: String): String {
        var s = html
        var pass = 0
        while (pass < LIST_NEST_PASSES) {
            val before = s
            s = INNERMOST_OL_REGEX.replace(s) { olMatch ->
                var index = 1
                val converted = INNERMOST_LI_REGEX.replace(olMatch.groupValues[1]) { liMatch ->
                    val content = liMatch.groupValues[1]
                    val checkbox = CHECKBOX_INPUT_REGEX.find(content)
                    if (checkbox != null) {
                        val checked = CHECKED_ATTR_REGEX.containsMatchIn(checkbox.value)
                        val text = stripTags(content.substring(checkbox.range.last + 1)).trim()
                        "\n- [${if (checked) "x" else " "}] $text"
                    } else {
                        "\n${index++}. ${stripTags(content).trim()}"
                    }
                }
                "\n$converted\n"
            }
            s = INNERMOST_LI_REGEX.replace(s) { m -> "\n" + liToMarkdown(m.groupValues[1]) }
            if (s == before) break
            pass++
        }
        return s
    }

    private fun liToMarkdown(content: String): String {
        val checkbox = CHECKBOX_INPUT_REGEX.find(content)
        return if (checkbox != null) {
            val checked = CHECKED_ATTR_REGEX.containsMatchIn(checkbox.value)
            val text = stripTags(content.substring(checkbox.range.last + 1)).trim()
            "- [${if (checked) "x" else " "}] $text"
        } else {
            "- ${stripTags(content).trim()}"
        }
    }

    private fun restoreCodeBlocks(s: String, codeBlocks: List<String>): String {
        if (codeBlocks.isEmpty()) return s
        var result = s
        codeBlocks.forEachIndexed { i, code ->
            result = result.replace(
                "$CODE_PLACEHOLDER_MARK$i$CODE_PLACEHOLDER_MARK",
                "\n\n```\n$code\n```\n\n"
            )
        }
        return result
    }

    private fun restorePreservedBlocks(s: String, preservedBlocks: List<String>): String {
        if (preservedBlocks.isEmpty()) return s
        var result = s
        preservedBlocks.forEachIndexed { i, block ->
            result = result.replace(
                "$HTML_PLACEHOLDER_MARK$i$HTML_PLACEHOLDER_MARK",
                "\n\n$block\n\n"
            )
        }
        return result
    }

    private fun wrap(inner: String, marker: String): String {
        val content = inner.trim()
        return if (content.isEmpty()) "" else "$marker$content$marker"
    }

    private fun stripTags(s: String): String = ANY_TAG_REGEX.replace(s, "")

    private fun decodeEntities(s: String): String {
        if ('&' !in s) return s
        val named = s
            .replace("&nbsp;", " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
        val numeric = NUMERIC_ENTITY_REGEX.replace(named) { m ->
            val value = m.groupValues[2]
            val code = if (m.groupValues[1].isNotEmpty()) value.toInt(16) else value.toInt()
            runCatching { String(Character.toChars(code)) }.getOrDefault(m.value)
        }
        // &amp; last so "&amp;lt;" decodes to literal "&lt;", not "<".
        return numeric.replace("&amp;", "&")
    }
}
// Version: V2.0-HeyNote
