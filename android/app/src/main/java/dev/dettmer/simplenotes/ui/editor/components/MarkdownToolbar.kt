// Version: V2.0-HeyNote
package dev.dettmer.simplenotes.ui.editor.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.delete
import androidx.compose.foundation.text.input.insert
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.BorderColor
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.DataObject
import androidx.compose.material.icons.filled.FormatBold
import androidx.compose.material.icons.filled.FormatItalic
import androidx.compose.material.icons.filled.FormatStrikethrough
import androidx.compose.material.icons.filled.HorizontalRule
import androidx.compose.material.icons.filled.InsertLink
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.Title
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import dev.dettmer.simplenotes.R
import dev.dettmer.simplenotes.markdown.MarkdownEngine
import dev.dettmer.simplenotes.ui.theme.Dimensions

private const val TOOLBAR_ICON_SIZE = 22
private const val LINK_URL_PLACEHOLDER = "url"
private const val FLOATING_ELEVATION = 6

/**
 * 🆕 v1.9.0 (F07): Markdown formatting toolbar for TEXT notes.
 *
 * Provides quick-insert buttons for common Markdown syntax:
 * Bold, Italic, Strikethrough, Heading, Code, Link, List, Horizontal Rule.
 *
 * Wraps selected text or inserts placeholder at cursor position.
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
    // Platzhalter landen im Notiztext, gehören also in die Sprache des Nutzers.
    val tableHeader = stringResource(R.string.md_table_header_placeholder)
    val tableCell = stringResource(R.string.md_table_cell_placeholder)
    Surface(
        color = if (floating) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surface,
        shadowElevation = if (floating) FLOATING_ELEVATION.dp else 0.dp,
        shape = if (floating) CircleShape else RectangleShape,
        modifier = modifier
            // #131: außen statt innen, die schwebende Leiste wird so flacher (56 statt 72 dp).
            .padding(vertical = Dimensions.SpacingSmall)
            .fillMaxWidth()
    ) {
        Row(
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = if (floating) Dimensions.SpacingMedium else 0.dp)
        ) {
            ToolbarButton(
                icon = Icons.Filled.FormatBold,
                contentDescription = stringResource(R.string.md_toolbar_bold),
                onClick = {
                    onBeforeAction()
                    toggleMarker(textFieldState, "**")
                }
            )
            ToolbarButton(
                icon = Icons.Filled.FormatItalic,
                contentDescription = stringResource(R.string.md_toolbar_italic),
                onClick = {
                    onBeforeAction()
                    toggleMarker(textFieldState, "*")
                }
            )
            val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
            ToolbarButton(
                icon = Icons.Filled.BorderColor,
                contentDescription = stringResource(R.string.md_toolbar_highlight),
                tint = if (isDark) Color(0xFFFFD54F) else Color(0xFFD97706),
                onClick = {
                    onBeforeAction()
                    toggleMarker(textFieldState, "==")
                }
            )
            ToolbarButton(
                icon = Icons.Filled.FormatStrikethrough,
                contentDescription = stringResource(R.string.md_toolbar_strikethrough),
                onClick = {
                    onBeforeAction()
                    toggleMarker(textFieldState, "~~")
                }
            )
            ToolbarButton(
                icon = Icons.Filled.Title,
                contentDescription = stringResource(R.string.md_toolbar_heading),
                onClick = {
                    onBeforeAction()
                    insertHeading(textFieldState)
                }
            )
            ToolbarButton(
                icon = Icons.Filled.Code,
                contentDescription = stringResource(R.string.md_toolbar_code),
                onClick = {
                    onBeforeAction()
                    toggleMarker(textFieldState, "`")
                }
            )
            ToolbarButton(
                icon = Icons.Filled.DataObject,
                contentDescription = stringResource(R.string.md_toolbar_code_block),
                onClick = {
                    onBeforeAction()
                    insertCodeBlock(textFieldState)
                }
            )
            ToolbarButton(
                icon = Icons.Filled.InsertLink,
                contentDescription = stringResource(R.string.md_toolbar_link),
                onClick = {
                    onBeforeAction()
                    insertLink(textFieldState)
                }
            )
            ImageToolbarButton(isAttachingImage) {
                onBeforeAction()
                onImageClick()
            }
            ToolbarButton(
                icon = Icons.AutoMirrored.Filled.FormatListBulleted,
                contentDescription = stringResource(R.string.md_toolbar_list),
                onClick = {
                    onBeforeAction()
                    insertListItem(textFieldState)
                }
            )
            ToolbarButton(
                icon = Icons.Filled.Checklist,
                contentDescription = stringResource(R.string.md_toolbar_checklist),
                onClick = {
                    onBeforeAction()
                    insertChecklistItem(textFieldState)
                }
            )
            ToolbarButton(
                icon = Icons.Filled.HorizontalRule,
                contentDescription = stringResource(R.string.md_toolbar_rule),
                onClick = {
                    onBeforeAction()
                    insertHorizontalRule(textFieldState)
                }
            )
            ToolbarButton(
                icon = Icons.Filled.TableChart,
                contentDescription = stringResource(R.string.md_toolbar_table),
                onClick = {
                    onBeforeAction()
                    insertTable(textFieldState, tableHeader, tableCell)
                }
            )
        }
    }
}

/** Bild-Button; während des Anhängens steht an seiner Stelle der Fortschrittsring. */
@Composable
private fun ImageToolbarButton(isAttaching: Boolean, onClick: () -> Unit) {
    if (isAttaching) {
        CircularProgressIndicator(
            modifier = Modifier.size(TOOLBAR_ICON_SIZE.dp),
            strokeWidth = 2.dp
        )
    } else {
        ToolbarButton(
            icon = Icons.Filled.AddPhotoAlternate,
            contentDescription = stringResource(R.string.md_toolbar_image),
            onClick = onClick
        )
    }
}

@Composable
private fun ToolbarButton(
    icon: ImageVector,
    contentDescription: String,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit
) {
    IconButton(
        onClick = onClick,
        colors = IconButtonDefaults.iconButtonColors(
            contentColor = tint
        )
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            modifier = Modifier.size(TOOLBAR_ICON_SIZE.dp)
        )
    }
}

/**
 * Wraps the current selection with [marker] (cursor between two markers if nothing is selected).
 * #179: already wrapped, a second tap removes the markers instead of stacking them.
 * v1.1.0-heynote: 在 WYSIWYG 隐藏控制符模式下，同时识别“选中内容两端已包含控制符”的情形，实现一键添加/取消高亮或加粗。
 */
internal fun toggleMarker(state: TextFieldState, marker: String) {
    state.edit {
        val sel = selection
        val text = toString()
        val selectedText = if (!sel.collapsed) text.substring(sel.min, sel.max) else ""
        if (!sel.collapsed &&
            selectedText.length > marker.length * 2 &&
            selectedText.startsWith(marker) &&
            selectedText.endsWith(marker)
        ) {
            delete(sel.max - marker.length, sel.max)
            delete(sel.min, sel.min + marker.length)
            selection = TextRange(sel.min, sel.max - marker.length * 2)
            return@edit
        }
        // Läufe zählen statt vergleichen: in „**fett**“ ist das innere „*“ kein Kursiv. 3 = fett und kursiv.
        val before = text.take(sel.min).takeLastWhile { it == marker[0] }.length
        val after = text.drop(sel.max).takeWhile { it == marker[0] }.length
        val run = minOf(before, after)
        if (run == marker.length || (run == BOLD_ITALIC_RUN && marker[0] == '*')) {
            delete(sel.max, sel.max + marker.length)
            delete(sel.min - marker.length, sel.min)
            selection = TextRange(sel.min - marker.length, sel.max - marker.length)
        } else {
            insert(sel.max, marker)
            insert(sel.min, marker)
            selection = TextRange(sel.min + marker.length, sel.max + marker.length)
        }
    }
}

private const val BOLD_ITALIC_RUN = 3

/**
 * Inserts `# ` at start of current line, cycling H1→H2→H3→remove.
 */
private fun insertHeading(state: TextFieldState) {
    state.edit {
        val text = toString()
        val cursorPos = selection.min
        val lineStart = text.lastIndexOf('\n', cursorPos - 1) + 1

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
                // No heading → H1
                insert(lineStart, "# ")
            }
        }
    }
}

/**
 * Inserts a Markdown link `[text](url)` using selected text as link text,
 * or a placeholder if nothing is selected.
 *
 * Cursor lands AFTER the link: leaving it inside the brackets/parens means the next
 * toolbar button tears the link syntax apart.
 */
private fun insertLink(state: TextFieldState) {
    state.edit {
        val sel = selection
        if (sel.collapsed) {
            val link = "[](${LINK_URL_PLACEHOLDER})"
            insert(sel.start, link)
            selection = TextRange(sel.start + link.length)
        } else {
            val start = sel.min
            val end = sel.max
            val selectedText = toString().substring(start, end)
            delete(start, end)
            val link = "[$selectedText](${LINK_URL_PLACEHOLDER})"
            insert(start, link)
            selection = TextRange(start + link.length)
        }
    }
}

/**
 * Inserts `- ` at the start of the current line for an unordered list item.
 */
private fun insertListItem(state: TextFieldState) {
    state.edit {
        val text = toString()
        val cursorPos = selection.min
        val lineStart = text.lastIndexOf('\n', cursorPos - 1) + 1

        if (text.startsWith("- ", lineStart)) {
            // Already a list item — remove the prefix
            delete(lineStart, lineStart + "- ".length)
        } else {
            insert(lineStart, "- ")
        }
    }
}

/**
 * Inserts a horizontal rule `---` on a new line.
 */
private fun insertHorizontalRule(state: TextFieldState) {
    state.edit {
        val text = toString()
        val cursorPos = selection.min
        val prefix = if (cursorPos > 0 && text[cursorPos - 1] != '\n') "\n" else ""
        val rule = "$prefix---\n"
        insert(cursorPos, rule)
        selection = TextRange(cursorPos + rule.length)
    }
}

/**
 * Tabellen-Button: steht der Cursor schon in einer Tabelle, wird an diese eine Zeile angehängt,
 * sonst ein neues Gerüst eingefügt. Zweimal drücken = Tabelle plus zweite Zeile — das ist der
 * Weg, eine Tabelle zu erweitern, ohne die Pipe-Syntax zu kennen.
 */
private fun insertTable(state: TextFieldState, headerPlaceholder: String, cellPlaceholder: String) {
    state.edit {
        val cursorPos = selection.min
        val lineIndex = toString().take(cursorPos).count { it == '\n' }
        val table = MarkdownEngine.tableAt(toString(), lineIndex)
        if (table != null) appendTableRow(table, cellPlaceholder) else insertTableSkeleton(cursorPos, headerPlaceholder, cellPlaceholder)
    }
}

/**
 * Hängt eine Zeile mit [MarkdownEngine.TableSpan.columns] Platzhalterzellen ans **Ende** der
 * Tabelle. Bewusst ans Ende und nicht hinter die Cursorzeile: zwischen Kopf- und Trennzeile
 * eingefügt wäre die Tabelle kaputt, und ans Ende ist die Stelle, die man beim „erweitern" meint.
 */
private fun TextFieldBuffer.appendTableRow(table: MarkdownEngine.TableSpan, cellPlaceholder: String) {
    val lines = toString().lines()
    // +1 pro Zeile für das \n, minus das eine hinter der letzten Tabellenzeile.
    val endOfTable = lines.take(table.lastLine + 1).sumOf { it.length + 1 } - 1
    val row = (1..table.columns).joinToString(separator = " | ", prefix = "| ", postfix = " |") { cellPlaceholder }
    insert(endOfTable, "\n$row")
    val firstCell = endOfTable + "\n| ".length
    selection = TextRange(firstCell, firstCell + cellPlaceholder.length)
}

/**
 * Fügt ein GFM-Tabellengerüst nach einer Leerzeile ein. Der erste Platzhalter im Kopf ist
 * markiert, damit Tippen ihn direkt ersetzt.
 *
 * Die Body-Zeile bekommt sichtbare Platzhalter statt leerer Zellen: sonst sieht man nicht, wohin
 * der Inhalt gehört, und tippt in die Trennzeile (die trägt keinen Inhalt, s.
 * [MarkdownEngine.isTableDelimiterRow]).
 *
 * Die Leerzeile davor ist Pflicht, nicht Kosmetik: steht direkt darüber schon eine Tabelle,
 * schluckt die sonst Kopf- und Trennzeile als weitere Body-Zeilen (GFM-Regel).
 */
private fun TextFieldBuffer.insertTableSkeleton(cursorPos: Int, headerPlaceholder: String, cellPlaceholder: String) {
    val before = toString().take(cursorPos)
    val prefix = when {
        before.isEmpty() || before.endsWith("\n\n") -> ""
        before.endsWith("\n") -> "\n"
        else -> "\n\n"
    }
    val skeleton = "| $headerPlaceholder | $headerPlaceholder |\n" +
        "| --- | --- |\n" +
        "| $cellPlaceholder | $cellPlaceholder |\n"
    insert(cursorPos, prefix + skeleton)
    val placeholderStart = cursorPos + prefix.length + "| ".length
    selection = TextRange(placeholderStart, placeholderStart + headerPlaceholder.length)
}

/**
 * Inserts a fenced code block. With a selection, wraps it as ```` ```\n<selection>\n``` ````.
 * Without one, inserts a skeleton fence with the cursor on the empty middle line.
 */
private fun insertCodeBlock(state: TextFieldState) {
    state.edit {
        val sel = selection
        if (sel.collapsed) {
            val text = toString()
            val cursorPos = sel.start
            val prefix = if (cursorPos > 0 && text[cursorPos - 1] != '\n') "\n" else ""
            val block = "$prefix```\n\n```\n"
            insert(cursorPos, block)
            selection = TextRange(cursorPos + prefix.length + "```\n".length)
        } else {
            val start = sel.min
            val end = sel.max
            val selectedText = toString().substring(start, end)
            delete(start, end)
            val wrapped = "```\n$selectedText\n```"
            insert(start, wrapped)
            selection = TextRange(start + wrapped.length)
        }
    }
}

/**
 * V2.0-HeyNote: 局部待办切换——仅对当前光标行或选中范围内的所有行切换 `- [ ] ` 前缀，
 * 支持图文与局部待办混排；若目标行均已是待办项则取消待办前缀恢复为普通行。
 */
private val CHECKBOX_LINE_PREFIX_REGEX = Regex("""^(\s*)[-*+]\s+\[[ xX]\]\s?""")
private val BULLET_LINE_PREFIX_REGEX = Regex("""^(\s*)[-*+]\s+""")

private fun insertChecklistItem(state: TextFieldState) {
    state.edit {
        val text = toString()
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
                else -> {
                    val indent = line.takeWhile { it == ' ' || it == '\t' }
                    "$indent- [ ] ${line.drop(indent.length)}"
                }
            }
        }

        replace(blockStart, blockEnd, transformed)
        val newEnd = blockStart + transformed.length
        selection = if (selection.collapsed) TextRange(newEnd) else TextRange(blockStart, newEnd)
    }
}
// Version: V2.0-HeyNote
