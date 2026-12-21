// Version: v2.6.0
package dev.dettmer.simplenotes.ui.main.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Notes
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Label
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.ShortText
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.dettmer.simplenotes.R
import dev.dettmer.simplenotes.models.NoteFilter
import dev.dettmer.simplenotes.models.NoteFilterCriteria
import dev.dettmer.simplenotes.ui.main.MainViewModel
import dev.dettmer.simplenotes.ui.theme.Dimensions
import dev.dettmer.simplenotes.ui.theme.NoteColorPalette
import dev.dettmer.simplenotes.ui.theme.NoteColorSlot
import dev.dettmer.simplenotes.ui.theme.NotePreviewLength

/**
 * V2.0-HeyNote: 顶部工具栏 `🏷️ 标签` 下拉单选按钮（释放首屏空间，取代原多行平铺标签流）。
 * - 未选中时紧凑显示标签图标；选中特定标签或“无标签笔记”时高对比度高亮展示当前标签名。
 * - 下拉列表包含：全部笔记（含总数）、无标签笔记（含数量）、所有已有标签（附带各标签笔记数量）。
 */
@Composable
fun TopBarLabelDropdownButton(
    summary: MainViewModel.LabelFilterSummary,
    selectedLabel: String?,
    onSelectLabel: (String?) -> Unit,
    iconTint: Color = LocalContentColor.current,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val hasActiveFilter = !selectedLabel.isNullOrBlank()
    val activeText = when (selectedLabel) {
        null -> stringResource(R.string.label_filter_short)
        NoteFilterCriteria.UNLABELED_SENTINEL -> stringResource(R.string.label_filter_unlabeled_short)
        else -> selectedLabel
    }
    val selectedBg = if (isDark) Color(0xFFF1F5F9) else Color(0xFF141C24)
    val selectedFg = if (isDark) Color(0xFF0F172A) else Color.White
    val pillStyle = MaterialTheme.typography.labelMedium.copy(
        fontWeight = FontWeight.SemiBold,
        platformStyle = PlatformTextStyle(includeFontPadding = false)
    )

    Box(modifier = modifier) {
        Surface(
            shape = CircleShape,
            color = if (hasActiveFilter) selectedBg else Color.Transparent,
            contentColor = if (hasActiveFilter) selectedFg else iconTint,
            border = if (hasActiveFilter) BorderStroke(1.dp, selectedBg) else null,
            modifier = Modifier
                .clip(CircleShape)
                .clickable { expanded = true }
        ) {
            Row(
                modifier = Modifier.padding(
                    horizontal = if (hasActiveFilter) 10.dp else 8.dp,
                    vertical = 6.dp
                ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Label,
                    contentDescription = stringResource(R.string.label_filter_menu_cd),
                    tint = if (hasActiveFilter) selectedFg else iconTint,
                    modifier = Modifier.size(20.dp)
                )
                if (hasActiveFilter) {
                    Text(
                        text = activeText,
                        style = pillStyle,
                        color = selectedFg,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 84.dp)
                    )
                    Icon(
                        imageVector = Icons.Default.ArrowDropDown,
                        contentDescription = null,
                        tint = selectedFg,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            shape = MaterialTheme.shapes.large,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            shadowElevation = 6.dp,
            tonalElevation = 2.dp,
            modifier = Modifier.heightIn(max = 420.dp)
        ) {
            LabelDropdownItem(
                title = stringResource(R.string.label_filter_all_notes),
                count = summary.totalCount,
                selected = selectedLabel == null,
                onClick = {
                    expanded = false
                    onSelectLabel(null)
                }
            )
            LabelDropdownItem(
                title = stringResource(R.string.label_filter_unlabeled_notes),
                count = summary.unlabeledCount,
                selected = selectedLabel == NoteFilterCriteria.UNLABELED_SENTINEL,
                onClick = {
                    expanded = false
                    onSelectLabel(NoteFilterCriteria.UNLABELED_SENTINEL)
                }
            )
            if (summary.labelCounts.isNotEmpty()) {
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 4.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                )
                summary.labelCounts.forEach { (tag, count) ->
                    LabelDropdownItem(
                        title = tag,
                        count = count,
                        selected = selectedLabel.equals(tag, ignoreCase = true),
                        onClick = {
                            expanded = false
                            onSelectLabel(tag)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun LabelDropdownItem(
    title: String,
    count: Int,
    selected: Boolean,
    onClick: () -> Unit
) {
    DropdownMenuItem(
        text = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        platformStyle = PlatformTextStyle(includeFontPadding = false)
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = count.toString(),
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFeatureSettings = "tnum",
                        platformStyle = PlatformTextStyle(includeFontPadding = false)
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        leadingIcon = {
            Icon(
                imageVector = if (selected) Icons.Outlined.Check else Icons.Outlined.Label,
                contentDescription = null,
                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        },
        onClick = onClick
    )
}

/**
 * V2.0-HeyNote: 首页列表快捷工具栏（需求 6 全面重构）：
 * - 保留外层胶囊圆角边框；
 * - 内部采用横向可滚动自适应胶囊（horizontalScroll），彻底消除挤压成 `...` 的截断问题；
 * - 图标放大至 20dp，并附带清晰中文标签：排序 / 双列单列 / 摘要行数 / 待办 / 收藏 / 颜色 / 更多；
 * - 所有选中态均采用高对比度深炭/亮白配色，严禁默认淡紫色。
 */
@Suppress("LongParameterList", "LongMethod")
@Composable
fun FilterChipRow(
    currentFilter: NoteFilter,
    onFilterSelected: (NoteFilter) -> Unit,
    displayMode: String,
    onToggleDisplayMode: () -> Unit,
    notePreviewLength: NotePreviewLength,
    onCyclePreviewLength: () -> Unit,
    currentColorFilter: String?,
    onColorFilterSelected: (String?) -> Unit,
    availableColors: Map<String?, Int>,
    archiveActive: Boolean,
    onArchiveToggle: () -> Unit,
    searchQuery: String,
    onSearchQueryChanged: (String) -> Unit,
    onSortClick: () -> Unit,
    modifier: Modifier = Modifier,
    showSearchField: Boolean = true,
    showLayoutActions: Boolean = true // v2.6.0: 双行顶部栏模式下隐藏已上移的 排序/单双列/视图
) {
    val focusManager = LocalFocusManager.current
    var showColorDropdown by remember { mutableStateOf(false) }
    var showMoreMenu by remember { mutableStateOf(false) }
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f

    val outerBg = if (isDark) Color(0xFF14181F) else Color(0xFFF8FAFC)
    val outerBorder = if (isDark) Color(0xFF334155) else Color(0xFFCBD5E1)
    val selectedBg = if (isDark) Color(0xFFF1F5F9) else Color(0xFF141C24)
    val selectedFg = if (isDark) Color(0xFF0F172A) else Color.White
    val unselectedFg = if (isDark) Color(0xFFE2E8F0) else Color(0xFF1E293B)
    val favoriteStarColor = if (isDark) Color(0xFFF59E0B) else Color(0xFFD97706)

    val isGrid = displayMode == "grid"
    val previewLabel = when (notePreviewLength) {
        NotePreviewLength.TITLE_ONLY -> stringResource(R.string.quickbar_preview_title_only)
        NotePreviewLength.COMPACT -> stringResource(R.string.quickbar_preview_compact)
        else -> stringResource(R.string.quickbar_preview_multiline)
    }

    Column(modifier = modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
        // 外层胶囊圆角边框 + 内部横向自适应滚动
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = outerBg,
            border = BorderStroke(1.dp, outerBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 6.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // v2.6.0: 双行顶部栏模式下，排序/单双列/视图已上移至顶部第二行，此处仅在旧版/私密模式下保留
                if (showLayoutActions) {
                    // 1. ⇅ 排序
                    QuickToolbarCapsule(
                        icon = Icons.Default.SwapVert,
                        label = stringResource(R.string.quickbar_sort),
                        selected = false,
                        selectedBg = selectedBg,
                        selectedFg = selectedFg,
                        unselectedFg = unselectedFg,
                        onClick = {
                            focusManager.clearFocus()
                            onSortClick()
                        }
                    )

                    // 2. ⊞ 双列/单列
                    QuickToolbarCapsule(
                        icon = if (isGrid) Icons.Outlined.GridView else Icons.AutoMirrored.Outlined.ViewList,
                        label = stringResource(
                            if (isGrid) R.string.quickbar_layout_grid else R.string.quickbar_layout_list
                        ),
                        selected = false,
                        selectedBg = selectedBg,
                        selectedFg = selectedFg,
                        unselectedFg = unselectedFg,
                        onClick = {
                            focusManager.clearFocus()
                            onToggleDisplayMode()
                        }
                    )

                    // 3. ≡ 摘要行数
                    QuickToolbarCapsule(
                        icon = Icons.Outlined.ShortText,
                        label = previewLabel,
                        selected = notePreviewLength != NotePreviewLength.STANDARD,
                        selectedBg = selectedBg,
                        selectedFg = selectedFg,
                        unselectedFg = unselectedFg,
                        onClick = {
                            focusManager.clearFocus()
                            onCyclePreviewLength()
                        }
                    )
                }

                // 4. ☑ 待办
                val todoSelected = currentFilter == NoteFilter.CHECKLIST_ONLY
                QuickToolbarCapsule(
                    icon = Icons.Outlined.Checklist,
                    label = stringResource(R.string.quickbar_todo),
                    selected = todoSelected,
                    selectedBg = selectedBg,
                    selectedFg = selectedFg,
                    unselectedFg = unselectedFg,
                    onClick = {
                        focusManager.clearFocus()
                        onFilterSelected(if (todoSelected) NoteFilter.ALL else NoteFilter.CHECKLIST_ONLY)
                    }
                )

                // 5. ☆ 收藏
                val favSelected = currentFilter == NoteFilter.FAVORITES_ONLY
                QuickToolbarCapsule(
                    icon = if (favSelected) Icons.Filled.Star else Icons.Outlined.StarBorder,
                    label = stringResource(R.string.quickbar_favorites),
                    selected = favSelected,
                    selectedBg = selectedBg,
                    selectedFg = selectedFg,
                    unselectedFg = unselectedFg,
                    iconTintOverride = if (favSelected) favoriteStarColor else null,
                    onClick = {
                        focusManager.clearFocus()
                        onFilterSelected(if (favSelected) NoteFilter.ALL else NoteFilter.FAVORITES_ONLY)
                    }
                )

                // 5.5 🖼️ 含图片（V2.4.0-heynote）
                val imagesSelected = currentFilter == NoteFilter.WITH_IMAGES
                QuickToolbarCapsule(
                    icon = Icons.Outlined.Image,
                    label = stringResource(R.string.quickbar_images),
                    selected = imagesSelected,
                    selectedBg = selectedBg,
                    selectedFg = selectedFg,
                    unselectedFg = unselectedFg,
                    onClick = {
                        focusManager.clearFocus()
                        onFilterSelected(if (imagesSelected) NoteFilter.ALL else NoteFilter.WITH_IMAGES)
                    }
                )

                // 6. 🎨 颜色
                Box {
                    val colorSelected = currentColorFilter != null
                    QuickToolbarCapsule(
                        icon = Icons.Outlined.Palette,
                        label = stringResource(R.string.quickbar_color),
                        selected = colorSelected,
                        selectedBg = selectedBg,
                        selectedFg = selectedFg,
                        unselectedFg = unselectedFg,
                        onClick = {
                            focusManager.clearFocus()
                            showColorDropdown = true
                        }
                    )
                    ColorFilterDropdown(
                        expanded = showColorDropdown,
                        onDismiss = { showColorDropdown = false },
                        currentColorFilter = currentColorFilter,
                        onColorSelected = { hex ->
                            onColorFilterSelected(hex)
                            showColorDropdown = false
                        },
                        availableColors = availableColors,
                        isDark = isDark
                    )
                }

                // 7. ⋮ 更多
                Box {
                    val moreHighlighted = archiveActive || currentFilter == NoteFilter.TEXT_ONLY
                    QuickToolbarCapsule(
                        icon = Icons.Default.MoreVert,
                        label = stringResource(R.string.quickbar_more),
                        selected = moreHighlighted,
                        selectedBg = selectedBg,
                        selectedFg = selectedFg,
                        unselectedFg = unselectedFg,
                        onClick = {
                            focusManager.clearFocus()
                            showMoreMenu = true
                        }
                    )
                    MoreOptionsDropdown(
                        expanded = showMoreMenu,
                        onDismiss = { showMoreMenu = false },
                        archiveActive = archiveActive,
                        currentFilter = currentFilter,
                        onFilterSelected = { filter ->
                            showMoreMenu = false
                            onFilterSelected(filter)
                        },
                        onArchiveToggle = {
                            showMoreMenu = false
                            onArchiveToggle()
                        }
                    )
                }
            }
        }

        if (showSearchField) {
            Spacer(modifier = Modifier.height(6.dp))

            val interactionSource = remember { MutableInteractionSource() }
            val isFocused = interactionSource.collectIsFocusedAsState().value
            val chipShape = MaterialTheme.shapes.small
            val borderColor =
                if (isFocused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline

            BasicTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChanged,
                singleLine = true,
                textStyle = MaterialTheme.typography.labelLarge.copy(
                    color = MaterialTheme.colorScheme.onSurface
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions.Default.copy(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                interactionSource = interactionSource,
                decorationBox = { innerTextField ->
                    Surface(
                        shape = chipShape,
                        border = BorderStroke(width = 1.dp, color = borderColor),
                        color = Color.Transparent
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Search,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                            Box(modifier = Modifier.weight(1f)) {
                                if (searchQuery.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.search_notes_placeholder),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                innerTextField()
                            }
                            if (searchQuery.isNotEmpty()) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = stringResource(R.string.search_clear),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier
                                        .size(18.dp)
                                        .clickable { onSearchQueryChanged("") }
                                )
                            }
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(36.dp)
            )
        }
    }
}

@Composable
private fun QuickToolbarCapsule(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    selectedBg: Color,
    selectedFg: Color,
    unselectedFg: Color,
    iconTintOverride: Color? = null,
    onClick: () -> Unit
) {
    val fg = if (selected) selectedFg else unselectedFg
    val textStyle = MaterialTheme.typography.labelMedium.copy(
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        platformStyle = PlatformTextStyle(includeFontPadding = false)
    )
    Surface(
        shape = CircleShape,
        color = if (selected) selectedBg else Color.Transparent,
        contentColor = fg,
        modifier = Modifier
            .clip(CircleShape)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = iconTintOverride ?: fg,
                modifier = Modifier.size(21.dp)
            )
            Text(
                text = label,
                style = textStyle,
                color = fg,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun MoreOptionsDropdown(
    expanded: Boolean,
    onDismiss: () -> Unit,
    archiveActive: Boolean,
    currentFilter: NoteFilter,
    onFilterSelected: (NoteFilter) -> Unit,
    onArchiveToggle: () -> Unit
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        shape = MaterialTheme.shapes.large,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 6.dp,
        tonalElevation = 2.dp
    ) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.filter_all)) },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Outlined.Check,
                    contentDescription = null,
                    tint = if (currentFilter == NoteFilter.ALL && !archiveActive) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        Color.Transparent
                    }
                )
            },
            onClick = { onFilterSelected(NoteFilter.ALL) }
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.filter_text_only)) },
            leadingIcon = {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.Notes,
                    contentDescription = null
                )
            },
            trailingIcon = if (currentFilter == NoteFilter.TEXT_ONLY) {
                {
                    Icon(
                        imageVector = Icons.Outlined.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            } else {
                null
            },
            onClick = {
                onFilterSelected(
                    if (currentFilter == NoteFilter.TEXT_ONLY) NoteFilter.ALL else NoteFilter.TEXT_ONLY
                )
            }
        )
        HorizontalDivider(
            modifier = Modifier.padding(vertical = 4.dp),
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.filter_archive)) },
            leadingIcon = {
                Icon(
                    imageVector = if (archiveActive) Icons.Outlined.Unarchive else Icons.Outlined.Archive,
                    contentDescription = null
                )
            },
            trailingIcon = if (archiveActive) {
                {
                    Icon(
                        imageVector = Icons.Outlined.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                null
            },
            onClick = onArchiveToggle
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColorFilterDropdown(
    expanded: Boolean,
    onDismiss: () -> Unit,
    currentColorFilter: String?,
    onColorSelected: (String?) -> Unit,
    availableColors: Map<String?, Int>,
    isDark: Boolean
) {
    val slotsWithNotes = NoteColorPalette.slots.filter { slot ->
        (availableColors[slot.hex] ?: 0) > 0
    }

    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        shape = MaterialTheme.shapes.large,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 6.dp,
        tonalElevation = 2.dp
    ) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.filter_color_all)) },
            onClick = { onColorSelected(null) },
            leadingIcon = if (currentColorFilter == null) {
                {
                    Icon(
                        imageVector = Icons.Outlined.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            } else {
                null
            }
        )

        if (slotsWithNotes.isNotEmpty()) {
            HorizontalDivider(
                modifier = Modifier.padding(vertical = Dimensions.SpacingSmall),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            )
            Box(
                modifier = Modifier.padding(
                    horizontal = Dimensions.SpacingMediumLarge,
                    vertical = Dimensions.SpacingSmall
                )
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(Dimensions.SpacingMedium),
                    verticalArrangement = Arrangement.spacedBy(Dimensions.SpacingMedium)
                ) {
                    slotsWithNotes.forEach { slot ->
                        ColorFilterSwatch(
                            slot = slot,
                            count = availableColors[slot.hex] ?: 0,
                            isSelected = currentColorFilter == slot.hex,
                            isDark = isDark,
                            onClick = { onColorSelected(slot.hex) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ColorFilterSwatch(
    slot: NoteColorSlot,
    count: Int,
    isSelected: Boolean,
    isDark: Boolean,
    onClick: () -> Unit
) {
    val swatchColor = if (isDark) slot.containerColorDark else slot.containerColor
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clickable(onClick = onClick)
            .padding(Dimensions.SpacingSmall)
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(swatchColor)
                .border(
                    width = if (isSelected) 2.dp else 1.dp,
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.outlineVariant
                    },
                    shape = CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            if (isSelected) {
                Icon(
                    imageVector = Icons.Outlined.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
        Spacer(modifier = Modifier.height(Dimensions.SpacingXSmall))
        Text(
            text = "$count",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
// Version: v2.6.0
