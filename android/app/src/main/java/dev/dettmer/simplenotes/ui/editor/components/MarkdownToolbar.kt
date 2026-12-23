// Version: V2.6.5-heynote
package dev.dettmer.simplenotes.ui.editor.components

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.delete
import androidx.compose.foundation.text.input.insert
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.BorderColor
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.FormatBold
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.InsertLink
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.dettmer.simplenotes.R
import dev.dettmer.simplenotes.markdown.normalizeWebUrl
import dev.dettmer.simplenotes.ui.theme.Dimensions

private const val TOOLBAR_ICON_SIZE = 20
private const val FLOATING_ELEVATION = 6
private val LOOKS_LIKE_URL_REGEX = Regex("""^(?:https?://|www\.)\S+$""", RegexOption.IGNORE_CASE)

/**
 * V2.0-HeyNote: 精简 Office 风格格式工具栏。
 *
 * 提供 8 项高频排版按钮：H 标题、B 加粗、高亮、待办、项目符号、编号、链接、图片。
 */
@Composable
fun MarkdownToolbar(
    textFieldState: TextFieldState,
    modifier: Modifier = Modifier,
    onBeforeAction: () -> Unit = {},
    onImageClick: () -> Unit = {},
    isAttachingImage: Boolean = false,
    floating: Boolean = false // UI-Beta (E6): abgerundeter Balken mit Schatten statt Leiste
) {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val highlightTint = if (isDark) Color(0xFFFFD54F) else Color(0xFFD97706)
    val defaultTint = MaterialTheme.colorScheme.onSurface

    var showLinkDialog by remember { mutableStateOf(false) }
    var linkDialogDisplayText by remember { mutableStateOf("") }
    var linkDialogUrl by remember { mutableStateOf("") }
    var linkDialogSelection by remember { mutableStateOf(TextRange.Zero) }

    Surface(
        color = if (floating) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surface,
        shadowElevation = if (floating) FLOATING_ELEVATION.dp else 0.dp,
        shape = if (floating) RoundedCornerShape(20.dp) else RectangleShape,
        modifier = modifier
            .padding(vertical = Dimensions.SpacingSmall)
            .fillMaxWidth()
    ) {
        Row(
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = if (floating) Dimensions.SpacingSmall else 2.dp)
        ) {
            OfficeGlyphToolbarButton(
                glyph = "H",
                label = stringResource(R.string.md_toolbar_heading),
                tint = defaultTint,
                onClick = {
                    onBeforeAction()
                    insertHeading(textFieldState)
                }
            )
            OfficeIconToolbarButton(
                icon = Icons.Filled.FormatBold,
                label = stringResource(R.string.md_toolbar_bold),
                tint = defaultTint,
                onClick = {
                    onBeforeAction()
                    toggleMarker(textFieldState, "**")
                }
            )
            OfficeIconToolbarButton(
                icon = Icons.Filled.BorderColor,
                label = stringResource(R.string.md_toolbar_highlight),
                tint = highlightTint,
                onClick = {
                    onBeforeAction()
                    toggleMarker(textFieldState, "==")
                }
            )
            OfficeIconToolbarButton(
                icon = Icons.Filled.Checklist,
                label = stringResource(R.string.md_toolbar_checklist),
                tint = defaultTint,
                onClick = {
                    onBeforeAction()
                    insertChecklistItem(textFieldState)
                }
            )
            OfficeIconToolbarButton(
                icon = Icons.AutoMirrored.Filled.FormatListBulleted,
                label = stringResource(R.string.md_toolbar_list),
                tint = defaultTint,
                onClick = {
                    onBeforeAction()
                    insertListItem(textFieldState)
                }
            )
            OfficeIconToolbarButton(
                icon = Icons.Filled.FormatListNumbered,
                label = stringResource(R.string.md_toolbar_numbered_list),
                tint = defaultTint,
                onClick = {
                    onBeforeAction()
                    insertNumberedListItem(textFieldState)
                }
            )
            OfficeIconToolbarButton(
                icon = Icons.Filled.InsertLink,
                label = stringResource(R.string.md_toolbar_link),
                tint = defaultTint,
                onClick = {
                    val sel = textFieldState.selection
                    val fullText = textFieldState.text.toString()
                    val start = sel.min.coerceIn(0, fullText.length)
                    val end = sel.max.coerceIn(start, fullText.length)
                    val selectedText = fullText.substring(start, end).trim()
                    linkDialogSelection = TextRange(start, end)
                    if (selectedText.isNotEmpty() && LOOKS_LIKE_URL_REGEX.containsMatchIn(selectedText)) {
                        linkDialogDisplayText = ""
                        linkDialogUrl = selectedText
                    } else {
                        linkDialogDisplayText = selectedText
                        linkDialogUrl = ""
                    }
                    showLinkDialog = true
                }
            )
            ImageToolbarButton(
                isAttaching = isAttachingImage,
                tint = defaultTint
            ) {
                onBeforeAction()
                onImageClick()
            }
        }
    }

    if (showLinkDialog) {
        InsertLinkDialog(
            displayText = linkDialogDisplayText,
            url = linkDialogUrl,
            onDisplayTextChange = { linkDialogDisplayText = it },
            onUrlChange = { linkDialogUrl = it },
            onConfirm = {
                val normalizedUrl = normalizeWebUrl(linkDialogUrl)
                if (normalizedUrl.isNotEmpty()) {
                    onBeforeAction()
                    insertMarkdownLink(
                        state = textFieldState,
                        range = linkDialogSelection,
                        displayText = linkDialogDisplayText,
                        url = normalizedUrl
                    )
                }
                showLinkDialog = false
            },
            onDismiss = { showLinkDialog = false }
        )
    }
}

@Composable
private fun InsertLinkDialog(
    displayText: String,
    url: String,
    onDisplayTextChange: (String) -> Unit,
    onUrlChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.md_link_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = displayText,
                    onValueChange = onDisplayTextChange,
                    label = { Text(stringResource(R.string.md_link_display_text_label)) },
                    placeholder = { Text(stringResource(R.string.md_link_display_text_hint)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = onUrlChange,
                    label = { Text(stringResource(R.string.md_link_url_label)) },
                    placeholder = { Text(stringResource(R.string.md_link_url_hint)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = { if (url.isNotBlank()) onConfirm() }
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                enabled = url.isNotBlank()
            ) {
                Text(stringResource(R.string.md_link_insert_action))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}

/** 图片按钮；附件处理中在图标位显示进度环，避免布局跳动。 */
@Composable
private fun ImageToolbarButton(
    isAttaching: Boolean,
    tint: Color,
    onClick: () -> Unit
) {
    val label = stringResource(R.string.md_toolbar_image_short)
    val contentDesc = stringResource(R.string.md_toolbar_image)
    OfficeToolbarButtonContainer(
        label = label,
        contentDescription = contentDesc,
        tint = tint,
        enabled = !isAttaching,
        onClick = onClick
    ) {
        if (isAttaching) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp
            )
        } else {
            Icon(
                imageVector = Icons.Filled.AddPhotoAlternate,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(TOOLBAR_ICON_SIZE.dp)
            )
        }
    }
}

@Composable
private fun OfficeIconToolbarButton(
    icon: ImageVector,
    label: String,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit
) {
    OfficeToolbarButtonContainer(
        label = label,
        contentDescription = label,
        tint = tint,
        onClick = onClick
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(TOOLBAR_ICON_SIZE.dp)
        )
    }
}

@Composable
private fun OfficeGlyphToolbarButton(
    glyph: String,
    label: String,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit
) {
    OfficeToolbarButtonContainer(
        label = label,
        contentDescription = label,
        tint = tint,
        onClick = onClick
    ) {
        Text(
            text = glyph,
            color = tint,
            style = MaterialTheme.typography.titleMedium.copy(
                fontSize = 17.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.ExtraBold,
                platformStyle = PlatformTextStyle(includeFontPadding = false)
            ),
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun OfficeToolbarButtonContainer(
    label: String,
    contentDescription: String,
    tint: Color,
    enabled: Boolean = true,
    onClick: () -> Unit,
    iconContent: @Composable () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .semantics { this.contentDescription = contentDescription }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 6.dp)
    ) {
        Box(
            modifier = Modifier.size(TOOLBAR_ICON_SIZE.dp),
            contentAlignment = Alignment.Center
        ) {
            iconContent()
        }
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 10.sp,
                lineHeight = 12.sp,
                platformStyle = PlatformTextStyle(includeFontPadding = false)
            ),
            color = tint,
            maxLines = 1,
            softWrap = false
        )
    }
}

private val BLOCK_PREFIX_REGEX = Regex("""^\s*(?:#{1,3}\s+|[-*+]\s+\[[ xX]?\]\s*|[-*+]\s+|\d+\.\s+|>\s?)""")
private val HEADING_PREFIX_REGEX = Regex("""^(#{1,3})\s+""")
private val LEADING_INLINE_MARKERS = listOf("**", "==", "~~")

private data class LineMarkerParts(
    val prefix: String,
    val leadWs: String,
    val core: String,
    val trailWs: String
)

private fun splitLineForMarker(line: String): LineMarkerParts {
    val prefix = BLOCK_PREFIX_REGEX.find(line)?.value.orEmpty()
    val afterPrefix = line.substring(prefix.length)
    val leadWs = afterPrefix.takeWhile { it.isWhitespace() }
    val trimmedStart = afterPrefix.drop(leadWs.length)
    val trailWs = trimmedStart.takeLastWhile { it.isWhitespace() }
    val core = trimmedStart.dropLast(trailWs.length)
    return LineMarkerParts(prefix, leadWs, core, trailWs)
}

private fun isWrappedWith(text: String, marker: String): Boolean =
    text.length > marker.length * 2 && text.startsWith(marker) && text.endsWith(marker)

private data class InlineStyleState(
    val plainText: String,
    val hasBold: Boolean,
    val hasHighlight: Boolean,
    val hasStrike: Boolean
)

private fun parseInlineStyles(core: String): InlineStyleState {
    var text = core
    var hasBold = false
    var hasHighlight = false
    var hasStrike = false
    while (true) {
        when {
            isWrappedWith(text, "**") -> {
                hasBold = true
                text = text.removePrefix("**").removeSuffix("**")
            }
            isWrappedWith(text, "==") -> {
                hasHighlight = true
                text = text.removePrefix("==").removeSuffix("==")
            }
            isWrappedWith(text, "~~") -> {
                hasStrike = true
                text = text.removePrefix("~~").removeSuffix("~~")
            }
            else -> break
        }
    }
    return InlineStyleState(text, hasBold, hasHighlight, hasStrike)
}

private fun InlineStyleState.hasMarker(marker: String): Boolean = when (marker) {
    "**" -> hasBold
    "==" -> hasHighlight
    "~~" -> hasStrike
    else -> isWrappedWith(plainText, marker)
}

private fun InlineStyleState.withMarker(marker: String, enabled: Boolean): InlineStyleState = when (marker) {
    "**" -> copy(hasBold = enabled)
    "==" -> copy(hasHighlight = enabled)
    "~~" -> copy(hasStrike = enabled)
    else -> this
}

private fun InlineStyleState.rebuild(): String {
    var out = plainText
    // 固定唯一顺序：最终结果由外到内为 ** -> == -> ~~
    if (hasStrike) out = "~~$out~~"
    if (hasHighlight) out = "==$out=="
    if (hasBold) out = "**$out**"
    return out
}

/**
 * Wraps the current selection with [marker] (cursor between two markers if nothing is selected).
 * #179: already wrapped, a second tap removes the markers instead of stacking them.
 * V2.6.5-heynote:
 * - 无选区时检查光标是否处于成对 [marker] 内，是则成对删除，否则插入并置中光标。
 * - 有选区时先按成对已知标记向外扩张（单行），再按 `\n` 逐行剥离块级前缀；
 *   循环解析正文首尾所有成对 `**`/`==`/`~~` 得到样式集合，切换目标样式后按固定顺序
 *   `**` -> `==` -> `~~` 重建输出，彻底杜绝交叉点击套娃。
 */
internal fun toggleMarker(state: TextFieldState, marker: String) {
    state.edit {
        val sel = selection
        val text = toString()

        if (sel.collapsed) {
            val before = text.take(sel.min).takeLastWhile { it == marker[0] }.length
            val after = text.drop(sel.max).takeWhile { it == marker[0] }.length
            val run = minOf(before, after)
            if (run == marker.length || (run == BOLD_ITALIC_RUN && marker[0] == '*')) {
                delete(sel.max, sel.max + marker.length)
                delete(sel.min - marker.length, sel.min)
                selection = TextRange(sel.min - marker.length)
            } else {
                insert(sel.min, marker + marker)
                selection = TextRange(sel.min + marker.length)
            }
            return@edit
        }

        var rangeStart = sel.min
        var rangeEnd = sel.max
        val rawSelected = text.substring(rangeStart, rangeEnd)
        // 单行且选区不含块级前缀时，将紧贴选区外侧的成对已知标记一并纳入，防止 `**==**foo**==**` 嵌套
        if ('\n' !in rawSelected && !BLOCK_PREFIX_REGEX.containsMatchIn(rawSelected)) {
            while (true) {
                val outer = LEADING_INLINE_MARKERS.firstOrNull { m ->
                    rangeStart >= m.length &&
                        rangeEnd + m.length <= text.length &&
                        text.startsWith(m, rangeStart - m.length) &&
                        text.startsWith(m, rangeEnd)
                } ?: break
                rangeStart -= outer.length
                rangeEnd += outer.length
            }
        }

        val selectedText = text.substring(rangeStart, rangeEnd)
        val lines = selectedText.split('\n')
        val parsed = lines.map { line ->
            val parts = splitLineForMarker(line)
            parts to parseInlineStyles(parts.core)
        }
        val nonEmpty = parsed.filter { (_, styles) -> styles.plainText.isNotEmpty() }
        if (nonEmpty.isEmpty()) return@edit

        val allHaveTarget = nonEmpty.all { (_, styles) -> styles.hasMarker(marker) }
        val turnOn = !allHaveTarget
        val transformed = parsed.joinToString("\n") { (part, styles) ->
            if (styles.plainText.isEmpty()) {
                "${part.prefix}${part.leadWs}${part.trailWs}"
            } else {
                val rebuilt = if (marker in LEADING_INLINE_MARKERS) {
                    styles.withMarker(marker, turnOn).rebuild()
                } else {
                    if (isWrappedWith(part.core, marker)) {
                        part.core.removePrefix(marker).removeSuffix(marker)
                    } else {
                        "$marker${part.core}$marker"
                    }
                }
                "${part.prefix}${part.leadWs}$rebuilt${part.trailWs}"
            }
        }

        replace(rangeStart, rangeEnd, transformed)
        selection = TextRange(rangeStart, rangeStart + transformed.length)
    }
}

private const val BOLD_ITALIC_RUN = 3

/**
 * Inserts `# ` at start of current line, cycling H1→H2→H3→remove.
 * V2.6.4-heynote: 先跳过行首外层包裹的 `**`/`==`/`~~`，确保 `# `/`## `/`### ` 始终维护在行首、行内标记之外。
 */
private fun insertHeading(state: TextFieldState) {
    state.edit {
        val text = toString()
        val cursorPos = selection.min
        val lineStart = text.lastIndexOf('\n', cursorPos - 1) + 1
        val lineEnd = text.indexOf('\n', cursorPos).let { if (it == -1) text.length else it }
        val line = text.substring(lineStart, lineEnd)

        // 检查行首外层是否被误包了 `**`/`==`/`~~`（如 `==## 标题==`）
        var scanPos = 0
        while (true) {
            val matched = LEADING_INLINE_MARKERS.firstOrNull { line.startsWith(it, scanPos) } ?: break
            scanPos += matched.length
        }

        val headingAfterMarkers = if (scanPos > 0) HEADING_PREFIX_REGEX.find(line, scanPos) else null
        if (headingAfterMarkers != null && headingAfterMarkers.range.first == scanPos) {
            val curLevel = headingAfterMarkers.groupValues[1].length
            val nextPrefix = when (curLevel) {
                1 -> "## "
                2 -> "### "
                else -> ""
            }
            val cleanedLine = line.removeRange(headingAfterMarkers.range)
            val newLine = nextPrefix + cleanedLine
            replace(lineStart, lineEnd, newLine)
            val delta = newLine.length - line.length
            selection = TextRange((cursorPos + delta).coerceIn(lineStart, lineStart + newLine.length))
            return@edit
        }

        when {
            text.startsWith("### ", lineStart) -> {
                // H3 → remove heading
                delete(lineStart, lineStart + "### ".length)
            }
            text.startsWith("## ", lineStart) -> {
                // H2 → H3
                insert(lineStart + "## ".length - 1, "#")
            }
            text.startsWith("# ", lineStart) -> {
                // H1 → H2
                insert(lineStart + "# ".length - 1, "#")
            }
            else -> {
                // No heading → H1（始终插在行首、行内标记之外）
                insert(lineStart, "# ")
            }
        }
    }
}

/**
 * Inserts a Markdown link `[displayText](url)` replacing [range] and places cursor after the link.
 */
private fun insertMarkdownLink(
    state: TextFieldState,
    range: TextRange,
    displayText: String,
    url: String
) {
    val label = displayText.trim().ifEmpty { url }
    val link = "[$label]($url)"
    state.edit {
        val safeStart = range.min.coerceIn(0, length)
        val safeEnd = range.max.coerceIn(safeStart, length)
        replace(safeStart, safeEnd, link)
        selection = TextRange(safeStart + link.length)
    }
}

private val CHECKBOX_LINE_PREFIX_REGEX = Regex("""^(\s*)[-*+]\s+\[[ xX]?\]\s?""")
private val BULLET_LINE_PREFIX_REGEX = Regex("""^(\s*)[-*+]\s+""")
private val NUMBERED_LINE_PREFIX_REGEX = Regex("""^(\s*)(\d+)\.\s+""")

/**
 * 项目符号切换：对当前行或选中多行切换 `- `（WYSIWYG 下渲染为 `• `），支持与待办/编号互转。
 */
private fun insertListItem(state: TextFieldState) {
    state.edit {
        val text = toString()
        val wasCollapsed = selection.collapsed
        val selStart = selection.min.coerceIn(0, text.length)
        val selEnd = selection.max.coerceIn(selStart, text.length)

        val blockStart = text.lastIndexOf('\n', (selStart - 1).coerceAtLeast(0))
            .let { if (it < 0 || selStart == 0) 0 else it + 1 }
        val effectiveEndProbe = if (selEnd > selStart && selEnd > 0 && text[selEnd - 1] == '\n') {
            selEnd - 1
        } else {
            selEnd
        }
        val blockEnd = text.indexOf('\n', effectiveEndProbe).let { if (it < 0) text.length else it }

        val blockText = text.substring(blockStart, blockEnd)
        val lines = blockText.split('\n')
        val candidateLines = lines.filter { it.isNotBlank() }.ifEmpty { lines }
        val allAlreadyBullet = candidateLines.all {
            BULLET_LINE_PREFIX_REGEX.containsMatchIn(it) && !CHECKBOX_LINE_PREFIX_REGEX.containsMatchIn(it)
        }

        val transformed = lines.joinToString("\n") { line ->
            when {
                allAlreadyBullet -> BULLET_LINE_PREFIX_REGEX.replaceFirst(line, "$1")
                lines.size > 1 && line.isBlank() -> line
                CHECKBOX_LINE_PREFIX_REGEX.containsMatchIn(line) ->
                    CHECKBOX_LINE_PREFIX_REGEX.replaceFirst(line, "$1- ")
                NUMBERED_LINE_PREFIX_REGEX.containsMatchIn(line) ->
                    NUMBERED_LINE_PREFIX_REGEX.replaceFirst(line, "$1- ")
                BULLET_LINE_PREFIX_REGEX.containsMatchIn(line) -> line
                else -> {
                    val indent = line.takeWhile { it == ' ' || it == '\t' }
                    "$indent- ${line.drop(indent.length)}"
                }
            }
        }

        replace(blockStart, blockEnd, transformed)
        val newEnd = blockStart + transformed.length
        selection = if (wasCollapsed) TextRange(newEnd) else TextRange(blockStart, newEnd)
    }
}

/**
 * 编号列表切换：对当前行或选中多行切换 `1. ` / `2. ` 递增编号，若上一行已是同缩进编号则自动接续编号。
 */
private fun insertNumberedListItem(state: TextFieldState) {
    state.edit {
        val text = toString()
        val wasCollapsed = selection.collapsed
        val selStart = selection.min.coerceIn(0, text.length)
        val selEnd = selection.max.coerceIn(selStart, text.length)

        val blockStart = text.lastIndexOf('\n', (selStart - 1).coerceAtLeast(0))
            .let { if (it < 0 || selStart == 0) 0 else it + 1 }
        val effectiveEndProbe = if (selEnd > selStart && selEnd > 0 && text[selEnd - 1] == '\n') {
            selEnd - 1
        } else {
            selEnd
        }
        val blockEnd = text.indexOf('\n', effectiveEndProbe).let { if (it < 0) text.length else it }

        val blockText = text.substring(blockStart, blockEnd)
        val lines = blockText.split('\n')
        val candidateLines = lines.filter { it.isNotBlank() }.ifEmpty { lines }
        val allAlreadyNumbered = candidateLines.all { NUMBERED_LINE_PREFIX_REGEX.containsMatchIn(it) }

        var nextNumber = if (!allAlreadyNumbered && blockStart > 0) {
            val prevLineEnd = blockStart - 1
            val prevLineStart = text.lastIndexOf('\n', (prevLineEnd - 1).coerceAtLeast(0))
                .let { if (it < 0 || prevLineEnd == 0) 0 else it + 1 }
            val prevLine = text.substring(prevLineStart, prevLineEnd)
            val prevMatch = NUMBERED_LINE_PREFIX_REGEX.find(prevLine)
            val firstIndent = lines.firstOrNull().orEmpty().takeWhile { it == ' ' || it == '\t' }
            if (prevMatch != null && prevMatch.groupValues[1] == firstIndent) {
                (prevMatch.groupValues[2].toIntOrNull() ?: 0) + 1
            } else {
                1
            }
        } else {
            1
        }

        val transformed = lines.joinToString("\n") { line ->
            when {
                allAlreadyNumbered -> NUMBERED_LINE_PREFIX_REGEX.replaceFirst(line, "$1")
                lines.size > 1 && line.isBlank() -> line
                else -> {
                    val n = nextNumber++
                    val stripped = when {
                        CHECKBOX_LINE_PREFIX_REGEX.containsMatchIn(line) ->
                            CHECKBOX_LINE_PREFIX_REGEX.replaceFirst(line, "$1")
                        BULLET_LINE_PREFIX_REGEX.containsMatchIn(line) ->
                            BULLET_LINE_PREFIX_REGEX.replaceFirst(line, "$1")
                        NUMBERED_LINE_PREFIX_REGEX.containsMatchIn(line) ->
                            NUMBERED_LINE_PREFIX_REGEX.replaceFirst(line, "$1")
                        else -> line
                    }
                    val indent = stripped.takeWhile { it == ' ' || it == '\t' }
                    "$indent$n. ${stripped.drop(indent.length)}"
                }
            }
        }

        replace(blockStart, blockEnd, transformed)
        val newEnd = blockStart + transformed.length
        selection = if (wasCollapsed) TextRange(newEnd) else TextRange(blockStart, newEnd)
    }
}

/**
 * V2.0-HeyNote: 局部待办切换——仅对当前光标行或选中范围内的所有行切换 `- [ ] ` 前缀，
 * 支持图文与局部待办混排；若目标行均已是待办项则取消待办前缀恢复为普通行。
 */
private fun insertChecklistItem(state: TextFieldState) {
    state.edit {
        val text = toString()
        val wasCollapsed = selection.collapsed
        val selStart = selection.min.coerceIn(0, text.length)
        val selEnd = selection.max.coerceIn(selStart, text.length)

        val blockStart = text.lastIndexOf('\n', (selStart - 1).coerceAtLeast(0))
            .let { if (it < 0 || selStart == 0) 0 else it + 1 }
        val effectiveEndProbe = if (selEnd > selStart && selEnd > 0 && text[selEnd - 1] == '\n') {
            selEnd - 1
        } else {
            selEnd
        }
        val blockEnd = text.indexOf('\n', effectiveEndProbe).let { if (it < 0) text.length else it }

        val blockText = text.substring(blockStart, blockEnd)
        val lines = blockText.split('\n')
        val candidateLines = lines.filter { it.isNotBlank() }.ifEmpty { lines }
        val allAlreadyTodo = candidateLines.all { CHECKBOX_LINE_PREFIX_REGEX.containsMatchIn(it) }

        val transformed = lines.joinToString("\n") { line ->
            when {
                allAlreadyTodo -> CHECKBOX_LINE_PREFIX_REGEX.replaceFirst(line, "$1")
                lines.size > 1 && line.isBlank() -> line
                CHECKBOX_LINE_PREFIX_REGEX.containsMatchIn(line) -> line
                BULLET_LINE_PREFIX_REGEX.containsMatchIn(line) ->
                    BULLET_LINE_PREFIX_REGEX.replaceFirst(line, "$1- [ ] ")
                NUMBERED_LINE_PREFIX_REGEX.containsMatchIn(line) ->
                    NUMBERED_LINE_PREFIX_REGEX.replaceFirst(line, "$1- [ ] ")
                else -> {
                    val indent = line.takeWhile { it == ' ' || it == '\t' }
                    "$indent- [ ] ${line.drop(indent.length)}"
                }
            }
        }

        replace(blockStart, blockEnd, transformed)
        val newEnd = blockStart + transformed.length
        selection = if (wasCollapsed) TextRange(newEnd) else TextRange(blockStart, newEnd)
    }
}
// Version: V2.6.5-heynote
