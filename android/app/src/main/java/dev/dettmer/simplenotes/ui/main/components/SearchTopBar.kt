// Version: v2.6.1
package dev.dettmer.simplenotes.ui.main.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Label
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.ShortText
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.SyncLock
import androidx.compose.material.icons.outlined.SyncProblem
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import dev.dettmer.simplenotes.R
import dev.dettmer.simplenotes.models.NoteFilterCriteria
import dev.dettmer.simplenotes.models.NoteType
import dev.dettmer.simplenotes.sync.SyncStatusSummary
import dev.dettmer.simplenotes.ui.main.MainViewModel
import dev.dettmer.simplenotes.ui.theme.Dimensions
import dev.dettmer.simplenotes.ui.theme.NotePreviewLength

/**
 * v2.6.0: 手机端双行高对比度工业蓝顶部栏
 * - 第一行：「黑笔记」Logo + 标题、圆角搜索栏（筛选图标置于右侧内部）、工业蓝（#0062A1）「AI 问笔记」胶囊按钮
 * - 第二行（7 个图标 + 中文文字，均匀排布）：新建、排序、单双列、视图、标签、同步、设置
 */
private val IndustrialBlue = Color(0xFF0062A1)

@Composable
fun SearchTopBar(
    placeholder: String,
    searchQuery: String,
    onSearchQueryChanged: (String) -> Unit,
    showFilterRow: Boolean,
    onFilterToggle: () -> Unit,
    onBack: (() -> Unit)?,
    showCreateFolder: Boolean = false,
    onCreateNote: (NoteType) -> Unit = {},
    onCreateFolder: () -> Unit = {},
    labelFilterSummary: MainViewModel.LabelFilterSummary = MainViewModel.LabelFilterSummary(),
    selectedLabelFilter: String? = null,
    onSelectLabelFilter: (String?) -> Unit = {},
    onPrivateSpaceClick: () -> Unit,
    onAiAskClick: () -> Unit = {}, // v2.6.0: AI 问笔记入口
    onSortClick: () -> Unit = {},
    displayMode: String = "grid",
    onToggleDisplayMode: () -> Unit = {},
    notePreviewLength: NotePreviewLength = NotePreviewLength.STANDARD,
    onCyclePreviewLength: () -> Unit = {},
    isSyncing: Boolean = false,
    syncEnabled: Boolean = false,
    onSyncClick: () -> Unit = {},
    onSettingsClick: () -> Unit,
    onSearchingChange: (Boolean) -> Unit,
    syncAction: @Composable () -> Unit = {}
) {
    var focused by remember { mutableStateOf(false) }
    val imeInsets = WindowInsets.ime
    val density = LocalDensity.current
    val imeVisible by remember { derivedStateOf { imeInsets.getBottom(density) > 0 } }
    val searching = focused && imeVisible
    DisposableEffect(searching) {
        onSearchingChange(searching)
        onDispose { if (searching) onSearchingChange(false) }
    }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
        ) {
            // v2.6.1: 第一行仅保留「黑笔记」标题文字，移除左侧 Logo，腾出空间给搜索栏
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AnimatedVisibility(visible = !searching) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = if (onBack != null) {
                            Modifier.clickable { onBack() }
                        } else {
                            Modifier
                        }
                    ) {
                        if (onBack != null) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.back),
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                        }
                        Text(
                            text = if (onBack != null) placeholder else "黑笔记",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.Bold,
                                platformStyle = PlatformTextStyle(includeFontPadding = false)
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                SearchField(
                    placeholder = "搜索笔记…",
                    searchQuery = searchQuery,
                    onSearchQueryChanged = onSearchQueryChanged,
                    showFilterRow = showFilterRow,
                    onFilterToggle = onFilterToggle,
                    onBack = onBack,
                    searching = searching,
                    onFocusChange = { focused = it },
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp)
                )

                AnimatedVisibility(visible = !searching) {
                    TopBarAiAskButton(onClick = onAiAskClick)
                }
            }

            // 第二行：7 个图标 + 中文文字，均匀排布（新建、排序、单双列、视图、标签、同步、设置）
            if (!searching) {
                val focusManager = LocalFocusManager.current
                val isGrid = displayMode == "grid"
                var showCreateMenu by remember { mutableStateOf(false) }
                var showLabelMenu by remember { mutableStateOf(false) }
                val hasActiveLabel = !selectedLabelFilter.isNullOrBlank()
                val isCustomPreview = notePreviewLength != NotePreviewLength.STANDARD

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // 1. 新建
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        TopBarToolItem(
                            icon = Icons.Default.Add,
                            label = "新建",
                            selected = false,
                            onClick = { showCreateMenu = true },
                            modifier = Modifier.fillMaxWidth()
                        )
                        DropdownMenu(
                            expanded = showCreateMenu,
                            onDismissRequest = { showCreateMenu = false },
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                        ) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.fab_text_note)) },
                                leadingIcon = { Icon(Icons.Outlined.Description, contentDescription = null) },
                                onClick = {
                                    showCreateMenu = false
                                    onCreateNote(NoteType.TEXT)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.fab_checklist)) },
                                leadingIcon = { Icon(Icons.AutoMirrored.Outlined.List, contentDescription = null) },
                                onClick = {
                                    showCreateMenu = false
                                    onCreateNote(NoteType.CHECKLIST)
                                }
                            )
                            if (showCreateFolder) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.fab_create_folder)) },
                                    leadingIcon = { Icon(Icons.Outlined.CreateNewFolder, contentDescription = null) },
                                    onClick = {
                                        showCreateMenu = false
                                        onCreateFolder()
                                    }
                                )
                            }
                        }
                    }

                    // 2. 排序
                    TopBarToolItem(
                        icon = Icons.Default.SwapVert,
                        label = "排序",
                        selected = false,
                        onClick = {
                            focusManager.clearFocus()
                            onSortClick()
                        },
                        modifier = Modifier.weight(1f)
                    )

                    // 3. 单双列
                    TopBarToolItem(
                        icon = if (isGrid) Icons.Outlined.GridView else Icons.AutoMirrored.Outlined.ViewList,
                        label = "单双列",
                        selected = false,
                        onClick = {
                            focusManager.clearFocus()
                            onToggleDisplayMode()
                        },
                        modifier = Modifier.weight(1f)
                    )

                    // 4. 视图（原「摘要」）
                    TopBarToolItem(
                        icon = Icons.Outlined.ShortText,
                        label = "视图",
                        selected = isCustomPreview,
                        onClick = {
                            focusManager.clearFocus()
                            onCyclePreviewLength()
                        },
                        modifier = Modifier.weight(1f)
                    )

                    // 5. 标签
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        TopBarToolItem(
                            icon = Icons.Outlined.Label,
                            label = "标签",
                            selected = hasActiveLabel,
                            onClick = {
                                focusManager.clearFocus()
                                showLabelMenu = true
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                        DropdownMenu(
                            expanded = showLabelMenu,
                            onDismissRequest = { showLabelMenu = false },
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.heightIn(max = 420.dp)
                        ) {
                            SimpleLabelMenuItem(
                                title = stringResource(R.string.label_filter_all_notes),
                                count = labelFilterSummary.totalCount,
                                selected = selectedLabelFilter == null,
                                onClick = {
                                    showLabelMenu = false
                                    onSelectLabelFilter(null)
                                }
                            )
                            SimpleLabelMenuItem(
                                title = stringResource(R.string.label_filter_unlabeled_notes),
                                count = labelFilterSummary.unlabeledCount,
                                selected = selectedLabelFilter == NoteFilterCriteria.UNLABELED_SENTINEL,
                                onClick = {
                                    showLabelMenu = false
                                    onSelectLabelFilter(NoteFilterCriteria.UNLABELED_SENTINEL)
                                }
                            )
                            if (labelFilterSummary.labelCounts.isNotEmpty()) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(vertical = 4.dp),
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                                )
                                labelFilterSummary.labelCounts.forEach { (tag, count) ->
                                    SimpleLabelMenuItem(
                                        title = tag,
                                        count = count,
                                        selected = selectedLabelFilter.equals(tag, ignoreCase = true),
                                        onClick = {
                                            showLabelMenu = false
                                            onSelectLabelFilter(tag)
                                        }
                                    )
                                }
                            }
                        }
                    }

                    // 6. 同步
                    val syncAngle by rememberInfiniteTransition(label = "topBarSyncSpin").animateFloat(
                        initialValue = 0f,
                        targetValue = 360f,
                        animationSpec = infiniteRepeatable(tween(SYNC_ARROWS_TURN_MS, easing = LinearEasing)),
                        label = "topBarSyncAngle"
                    )
                    TopBarToolItem(
                        icon = Icons.Outlined.Sync,
                        label = if (isSyncing) "同步中" else "同步",
                        selected = isSyncing,
                        enabled = syncEnabled || isSyncing,
                        iconModifier = if (isSyncing) Modifier.rotate(syncAngle) else Modifier,
                        onClick = {
                            focusManager.clearFocus()
                            onSyncClick()
                        },
                        modifier = Modifier.weight(1f)
                    )

                    // 7. 设置
                    TopBarToolItem(
                        icon = Icons.Outlined.Settings,
                        label = "设置",
                        selected = false,
                        onClick = {
                            focusManager.clearFocus()
                            onSettingsClick()
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        }
    }
}

@Composable
private fun TopBarToolItem(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    enabled: Boolean = true,
    iconModifier: Modifier = Modifier,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val contentColor = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
        selected -> IndustrialBlue
        else -> MaterialTheme.colorScheme.onSurface
    }
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = contentColor,
            modifier = iconModifier.size(20.dp)
        )
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = contentColor,
            maxLines = 1,
            softWrap = false,
            style = MaterialTheme.typography.labelSmall.copy(
                platformStyle = PlatformTextStyle(includeFontPadding = false)
            )
        )
    }
}

@Composable
private fun SimpleLabelMenuItem(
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
                    color = if (selected) IndustrialBlue else MaterialTheme.colorScheme.onSurface,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = count.toString(),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (selected) IndustrialBlue else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        leadingIcon = {
            Icon(
                imageVector = if (selected) Icons.Outlined.Check else Icons.Outlined.Label,
                contentDescription = null,
                tint = if (selected) IndustrialBlue else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        },
        onClick = onClick
    )
}

/** Das runde Suchfeld selbst: Lupe bzw. Zurück-Pfeil, Eingabe, Löschen-Kreuz und Filter-Knopf. */
@Composable
private fun SearchField(
    placeholder: String,
    searchQuery: String,
    onSearchQueryChanged: (String) -> Unit,
    showFilterRow: Boolean,
    onFilterToggle: () -> Unit,
    onBack: (() -> Unit)?,
    searching: Boolean,
    onFocusChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val focusManager = LocalFocusManager.current
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Suchen zuerst: im Ordner beendet der Pfeil erst die Suche, erst danach führt er aus dem Ordner.
            when {
                searching -> IconButton(onClick = { focusManager.clearFocus() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                }
                onBack != null -> IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                }
                else -> Icon(
                    imageVector = Icons.Outlined.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = Dimensions.SpacingLarge, end = Dimensions.SpacingMediumLarge)
                )
            }
            BasicTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChanged,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions.Default.copy(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                modifier = Modifier
                    .weight(1f)
                    .onFocusChanged { onFocusChange(it.isFocused) },
                decorationBox = { inner ->
                    Box {
                        if (searchQuery.isEmpty()) {
                            Text(
                                text = placeholder,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        inner()
                    }
                }
            )
            if (searchQuery.isNotEmpty()) {
                IconButton(onClick = { onSearchQueryChanged("") }) {
                    Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.search_clear))
                }
            }
            IconButton(onClick = onFilterToggle) {
                Icon(
                    imageVector = Icons.Outlined.Tune,
                    contentDescription = stringResource(R.string.toggle_filter_row),
                    tint = if (showFilterRow) IndustrialBlue else LocalContentColor.current,
                    modifier = Modifier.size(19.dp)
                )
            }
        }
    }
}

/**
 * Symbol und Farbe je Sync-Zustand, gemeinsam für die Wolke oben und den Kopf des Status-Sheets.
 * Fehler bewusst nicht als durchgestrichene Wolke: die steht auf den Karten für „nur lokal“.
 */
@Composable
internal fun syncStateVisual(state: SyncStatusSummary.State, neutral: Color): Pair<ImageVector, Color> {
    val colors = MaterialTheme.colorScheme
    return when (state) {
        SyncStatusSummary.State.OK -> Icons.Outlined.CloudDone to neutral
        SyncStatusSummary.State.PENDING -> Icons.Outlined.CloudUpload to neutral
        SyncStatusSummary.State.ATTENTION -> Icons.Outlined.Cloud to colors.tertiary
        SyncStatusSummary.State.FAILED -> Icons.Outlined.SyncProblem to colors.tertiary
        SyncStatusSummary.State.STALE -> Icons.Outlined.SyncProblem to colors.error
        SyncStatusSummary.State.BLOCKED -> Icons.Outlined.SyncLock to colors.tertiary
    }
}

/** Eine Umdrehung der Pfeile in der Wolke, solange ein Sync läuft. */
private const val SYNC_ARROWS_TURN_MS = 1600

/**
 * UI-Beta (U6): ein Wolken-Symbol statt „Sync status“ und „Sync“. Zeigt Zustand und Zähler, Tippen
 * öffnet den Status, der „Try again“ anbietet. Der manuelle Sync kostet damit einen Tipp mehr,
 * Herunterziehen bleibt. Ohne eingerichteten Server ([onClick] = null) erscheint nichts.
 * Während eines Syncs (auch des stillen beim Öffnen der App) drehen sich Pfeile in der Wolke.
 */
@Composable
fun SyncCloudButton(state: SyncStatusSummary.State, isSyncing: Boolean, badgeCount: Int, onClick: (() -> Unit)?) {
    if (onClick == null) return
    val (icon, tint) = syncStateVisual(state, LocalContentColor.current)
    val description = stringResource(R.string.sync_legend_button)
    IconButton(onClick = onClick) {
        BadgedBox(
            badge = {
                if (badgeCount > 0 && !isSyncing) Badge { Text(badgeCount.toString()) }
            }
        ) {
            Crossfade(targetState = if (isSyncing) null else icon to tint, label = "syncCloud") { visual ->
                if (visual == null) {
                    SyncingCloud(description)
                } else {
                    Icon(visual.first, contentDescription = description, tint = visual.second)
                }
            }
        }
    }
}

/** Wolke mit drehenden Pfeilen darin, wie das Material-Symbol „cloud_sync“, nur bewegt. */
@Composable
private fun SyncingCloud(description: String) {
    val angle by rememberInfiniteTransition(label = "syncArrows").animateFloat(
        initialValue = 0f,
        // Gegen den Uhrzeigersinn, in Richtung der Pfeilspitzen.
        targetValue = -360f,
        animationSpec = infiniteRepeatable(tween(SYNC_ARROWS_TURN_MS, easing = LinearEasing)),
        label = "syncArrowsAngle"
    )
    Box(contentAlignment = Alignment.Center) {
        Icon(Icons.Outlined.Cloud, contentDescription = description)
        // Innenraum der Wolke liegt etwas unter der Mitte; 11 dp ist das Größte, was sich darin frei dreht.
        Icon(
            Icons.Outlined.Sync,
            contentDescription = null,
            modifier = Modifier.offset(y = 0.5.dp).size(11.dp).rotate(angle)
        )
    }
}

/**
 * v1.1.0-heynote: 顶部工具栏 `+` 快捷菜单按钮，点击弹出多项目创建菜单（新建文本笔记、新建清单/待办、新建文件夹）。
 */
@Composable
fun TopBarCreateMenuButton(
    showCreateFolder: Boolean,
    onCreateNote: (NoteType) -> Unit,
    onCreateFolder: () -> Unit,
    iconTint: Color = LocalContentColor.current
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(
                imageVector = Icons.Default.Add,
                contentDescription = stringResource(R.string.top_bar_create_menu_cd),
                tint = iconTint
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.fab_text_note)) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Outlined.Description,
                        contentDescription = null
                    )
                },
                onClick = {
                    expanded = false
                    onCreateNote(NoteType.TEXT)
                }
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.fab_checklist)) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.List,
                        contentDescription = null
                    )
                },
                onClick = {
                    expanded = false
                    onCreateNote(NoteType.CHECKLIST)
                }
            )
            if (showCreateFolder) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.fab_create_folder)) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.CreateNewFolder,
                            contentDescription = null
                        )
                    },
                    onClick = {
                        expanded = false
                        onCreateFolder()
                    }
                )
            }
        }
    }
}

/**
 * v2.6.0: 顶部栏高对比度工业蓝（#0062A1）「AI 问笔记」胶囊按钮。
 */
@Composable
fun TopBarAiAskButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = IndustrialBlue,
        contentColor = Color.White,
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Filled.AutoAwesome,
                contentDescription = "AI 问笔记",
                tint = Color.White,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = "AI 问笔记",
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
                style = MaterialTheme.typography.labelMedium.copy(
                    platformStyle = PlatformTextStyle(includeFontPadding = false)
                ),
                modifier = Modifier.padding(start = 4.dp)
            )
        }
    }
}
// Version: v2.6.1
