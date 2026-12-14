// Version: V2.0-HeyNote
package dev.dettmer.simplenotes.ui.main.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Label
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.dettmer.simplenotes.R

private enum class BatchLabelAction { NONE, ADD, REMOVE }

/**
 * V2.0-HeyNote: 首页多选批量“贴标签”面板。
 * 支持为选中笔记批量追加新标签或移除已有标签，点击每个标签可在「不改动 → 追加(+) → 移除(-)」间切换，
 * 也支持直接在顶部输入框新建并勾选标签。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BatchLabelDialog(
    selectedNoteCount: Int,
    existingLabels: List<String>,
    selectedNotesCommonLabels: Set<String>,
    selectedNotesAnyLabels: Set<String>,
    onApply: (addLabels: Set<String>, removeLabels: Set<String>) -> Unit,
    onDismiss: () -> Unit
) {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    var inputText by remember { mutableStateOf("") }
    var customLabels by remember { mutableStateOf<List<String>>(emptyList()) }
    val actions = remember { mutableStateMapOf<String, BatchLabelAction>() }

    val allLabels = remember(existingLabels, customLabels) {
        (existingLabels + customLabels)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
            .sortedBy { it.lowercase() }
    }

    val addBg = if (isDark) Color(0xFFF1F5F9) else Color(0xFF141C24)
    val addFg = if (isDark) Color(0xFF0F172A) else Color.White
    val removeBg = if (isDark) Color(0xFF7F1D1D) else Color(0xFFB91C1C)
    val removeFg = Color.White
    val neutralBg = if (isDark) Color(0xFF1E293B) else Color(0xFFF8FAFC)
    val neutralFg = if (isDark) Color(0xFFE2E8F0) else Color(0xFF1E293B)
    val neutralBorder = if (isDark) Color(0xFF64748B) else Color(0xFF94A3B8)
    val chipStyle = MaterialTheme.typography.labelMedium.copy(
        fontWeight = FontWeight.SemiBold,
        platformStyle = PlatformTextStyle(includeFontPadding = false)
    )

    val submitNewLabel = {
        val cleaned = inputText.trim()
        if (cleaned.isNotEmpty()) {
            val canonical = allLabels.firstOrNull { it.equals(cleaned, ignoreCase = true) } ?: cleaned
            if (allLabels.none { it.equals(canonical, ignoreCase = true) }) {
                customLabels = customLabels + canonical
            }
            actions[canonical] = BatchLabelAction.ADD
            inputText = ""
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(text = stringResource(R.string.batch_label_dialog_title, selectedNoteCount))
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    placeholder = { Text(stringResource(R.string.editor_label_input_hint)) },
                    singleLine = true,
                    trailingIcon = {
                        if (inputText.isNotBlank()) {
                            IconButton(onClick = submitNewLabel) {
                                Icon(
                                    imageVector = Icons.Default.Add,
                                    contentDescription = stringResource(R.string.editor_label_add_action)
                                )
                            }
                        }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submitNewLabel() }),
                    modifier = Modifier.fillMaxWidth()
                )

                Text(
                    text = stringResource(R.string.batch_label_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (allLabels.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        allLabels.forEach { tag ->
                            val hasOnAny = selectedNotesAnyLabels.any { it.equals(tag, ignoreCase = true) }
                            val hasOnAll = selectedNotesCommonLabels.any { it.equals(tag, ignoreCase = true) }
                            val action = actions[tag] ?: BatchLabelAction.NONE
                            val bg = when (action) {
                                BatchLabelAction.ADD -> addBg
                                BatchLabelAction.REMOVE -> removeBg
                                BatchLabelAction.NONE -> neutralBg
                            }
                            val fg = when (action) {
                                BatchLabelAction.ADD -> addFg
                                BatchLabelAction.REMOVE -> removeFg
                                BatchLabelAction.NONE -> neutralFg
                            }
                            val borderColor = when (action) {
                                BatchLabelAction.ADD -> addBg
                                BatchLabelAction.REMOVE -> removeBg
                                BatchLabelAction.NONE -> if (hasOnAll) addBg else neutralBorder
                            }
                            Surface(
                                shape = CircleShape,
                                color = bg,
                                contentColor = fg,
                                border = BorderStroke(
                                    width = if (action != BatchLabelAction.NONE || hasOnAll) 1.5.dp else 1.dp,
                                    color = borderColor
                                ),
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable {
                                        actions[tag] = when (action) {
                                            BatchLabelAction.NONE -> if (hasOnAll) BatchLabelAction.REMOVE else BatchLabelAction.ADD
                                            BatchLabelAction.ADD -> if (hasOnAny) BatchLabelAction.REMOVE else BatchLabelAction.NONE
                                            BatchLabelAction.REMOVE -> BatchLabelAction.NONE
                                        }
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    val icon = when (action) {
                                        BatchLabelAction.ADD -> Icons.Outlined.Check
                                        BatchLabelAction.REMOVE -> Icons.Outlined.Close
                                        BatchLabelAction.NONE -> Icons.Outlined.Label
                                    }
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = null,
                                        tint = fg,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = when (action) {
                                            BatchLabelAction.ADD -> "+ $tag"
                                            BatchLabelAction.REMOVE -> "- $tag"
                                            BatchLabelAction.NONE -> if (hasOnAll) "$tag ✓" else tag
                                        },
                                        style = chipStyle,
                                        color = fg,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    submitNewLabel()
                    val toAdd = actions.filterValues { it == BatchLabelAction.ADD }.keys.toSet()
                    val toRemove = actions.filterValues { it == BatchLabelAction.REMOVE }.keys.toSet()
                    onApply(toAdd, toRemove)
                    onDismiss()
                }
            ) {
                Text(stringResource(R.string.ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}
// Version: V2.0-HeyNote
