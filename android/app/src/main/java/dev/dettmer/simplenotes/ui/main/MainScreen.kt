// Version: V2.6.7-heynote
package dev.dettmer.simplenotes.ui.main

import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.view.WindowManager.LayoutParams.FLAG_SECURE
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlin.math.abs
import androidx.fragment.app.FragmentActivity
import dev.dettmer.simplenotes.R
import dev.dettmer.simplenotes.models.Folder
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.NoteType
import dev.dettmer.simplenotes.models.SortDirection
import dev.dettmer.simplenotes.models.SortOption
import dev.dettmer.simplenotes.security.AppLock
import dev.dettmer.simplenotes.security.PrivateSpaceLock
import dev.dettmer.simplenotes.security.showPrivateSpacePrompt
import dev.dettmer.simplenotes.sync.SyncStateManager
import dev.dettmer.simplenotes.ui.main.components.AiAskNotesSheet
import dev.dettmer.simplenotes.ui.main.components.BatchLabelDialog
import dev.dettmer.simplenotes.ui.main.components.CreateFolderDialog
import dev.dettmer.simplenotes.ui.main.components.DeleteSelectionDialog
import dev.dettmer.simplenotes.ui.main.components.ExcludeFolderSyncSheet
import dev.dettmer.simplenotes.ui.main.components.FilterChipRow
import dev.dettmer.simplenotes.ui.main.components.MoveToFolderSheet
import dev.dettmer.simplenotes.ui.main.components.NoteColorPickerSheet
import dev.dettmer.simplenotes.ui.main.components.NoteTypeFAB
import dev.dettmer.simplenotes.ui.main.components.RenameFolderDialog
import dev.dettmer.simplenotes.ui.main.components.SearchTopBar
import dev.dettmer.simplenotes.ui.main.components.SortDialog
import dev.dettmer.simplenotes.ui.main.components.SyncCloudButton
import dev.dettmer.simplenotes.ui.main.components.SyncProgressBanner
import dev.dettmer.simplenotes.ui.main.components.SyncStatusDialog
import dev.dettmer.simplenotes.ui.settings.SettingsRoute
import dev.dettmer.simplenotes.ui.theme.LocalNewDesign
import dev.dettmer.simplenotes.utils.ActivityLog
import kotlinx.coroutines.launch

private const val TIMESTAMP_UPDATE_INTERVAL_MS = 30_000L

// UI-Beta: Deckkraft der Übersicht, solange das Suchfeld aktiv und noch leer ist
private const val SEARCH_DIM_ALPHA = 0.45f

// Step 4: 四端响应式断点（>= 600.dp 切换联想小新 Pad Pro 左右双栏；左侧列表固定 340.dp）
private val TABLET_DUAL_PANE_BREAKPOINT = 600.dp
private val TABLET_LIST_PANE_WIDTH = 340.dp

/**
 * Main screen displaying the notes list
 * v1.5.0: Jetpack Compose MainActivity Redesign
 *
 * Performance optimized with proper state handling:
 * - LazyListState for scroll control
 * - Scaffold FAB slot for proper z-ordering
 * - Scroll-to-top on new note
 */
// Abbau: TECH_DEBT_ROADMAP.md Slice 5
@OptIn(ExperimentalMaterial3Api::class)
@Suppress("LongMethod", "CyclomaticComplexMethod") // 🔧 v2.5.0: color picker state + sheet push over limit
@Composable
fun MainScreen(
    viewModel: MainViewModel,
    onOpenNote: (String?) -> Unit,
    onOpenSettings: (String?) -> Unit, // 🆕 v2.19.0: Startseite der Einstellungen (null = Übersicht)
    onCreateNote: (NoteType, String?, Boolean) -> Unit
) {
    // 🆕 v2.7.0 (Folders): ordner-unabhängige Liste; jede Pane filtert selbst nach ihrem folderKey.
    val notes by viewModel.sortedNotesUnfoldered.collectAsState()
    val syncState by viewModel.sync.syncState.collectAsState()
    val scrollToTop by viewModel.scrollToTop.collectAsState()
    // 🆕 v1.9.0 (F13): Scroll-to-top after manual sync
    val syncScrollToTop by viewModel.sync.syncCompletedScrollToTop.collectAsState()

    // 🆕 v1.8.0: Einziges Banner-System
    val syncProgress by viewModel.sync.syncProgress.collectAsState()

    // Multi-Select State
    val selectedNotes by viewModel.selection.selectedNotes.collectAsState()
    val selectedFolders by viewModel.selection.selectedFolders.collectAsState() // 🆕 v2.7.0 (Folders)
    val isSelectionMode by viewModel.selection.isSelectionMode.collectAsState()

    // 🆕 v2.7.0 (Folders): folder state
    val currentFolder by viewModel.folders.currentFolder.collectAsState()
    val folders by viewModel.folders.list.collectAsState()
    val folderNoteCounts by viewModel.folderNoteCounts.collectAsState()
    val localOnlyFolderNames by viewModel.folders.localOnlyFolderNames.collectAsState() // 🆕 v2.8.0 (Local-Only Folders)
    val inPrivateSpace by viewModel.inPrivateSpace.collectAsState()
    val isPrivateDecrypting by viewModel.isPrivateDecrypting.collectAsState()

    val context = LocalContext.current
    val activity = context as? FragmentActivity
    var showPrivateUnavailableDialog by remember { mutableStateOf(false) }
    var showAiAskSheet by remember { mutableStateOf(false) } // V2.5.0-heynote: AI 问笔记轻量弹窗
    var canScrollToTop by remember { mutableStateOf(false) } // V2.4.0-heynote: 一键回顶按钮显隐状态

    // Step 4: 平板双栏右侧当前编辑目标；锁定或退出私密空间时立即清理右侧私密笔记状态
    var activeDetail by remember { mutableStateOf<TabletDetailTarget?>(null) }
    var activeDetailIsPrivate by remember { mutableStateOf(false) }
    val privateUnlocked by PrivateSpaceLock.isUnlocked.collectAsState()
    LaunchedEffect(activeDetail) {
        if (activeDetail == null) {
            activeDetailIsPrivate = false
        }
    }
    LaunchedEffect(inPrivateSpace, privateUnlocked) {
        val current = activeDetail
        if (current != null && current.isPrivateContext && (!inPrivateSpace || !privateUnlocked)) {
            activeDetail = null
            activeDetailIsPrivate = false
        }
    }
    // 仅在私密空间或平板右侧打开私密笔记时动态添加 FLAG_SECURE，浏览普通笔记时解除限制
    LaunchedEffect(inPrivateSpace, activeDetailIsPrivate, activity) {
        val win = activity?.window ?: return@LaunchedEffect
        if (inPrivateSpace || activeDetailIsPrivate) {
            win.addFlags(FLAG_SECURE)
        } else {
            win.clearFlags(FLAG_SECURE)
        }
    }
    DisposableEffect(activity) {
        onDispose {
            activity?.window?.clearFlags(FLAG_SECURE)
        }
    }

    val onOpenPrivateSpace: () -> Unit = {
        val hostActivity = activity
        if (hostActivity != null) {
            showPrivateSpacePrompt(
                activity = hostActivity,
                onSuccess = { viewModel.enterPrivateSpace() },
                onCancelled = {},
                onUnavailable = { showPrivateUnavailableDialog = true }
            )
        } else {
            showPrivateUnavailableDialog = true
        }
    }

    // Back press handler for selection mode, private space, and folders
    BackHandler(enabled = isSelectionMode) {
        viewModel.selection.clearSelection()
    }
    BackHandler(enabled = !isSelectionMode && inPrivateSpace) {
        viewModel.exitPrivateSpace()
    }
    BackHandler(enabled = !isSelectionMode && !inPrivateSpace && currentFolder != null) {
        viewModel.folders.goToRoot()
    }

    val isServerConfigured by viewModel.isServerConfigured.collectAsState()
    val syncStatusSummary by viewModel.sync.syncStatusSummary.collectAsState() // 🆕 v2.19.0
    val syncPolicy by viewModel.sync.syncPolicy.collectAsState() // 🆕 v1.1.0-heynote
    val newDesign = LocalNewDesign.current // UI-Beta: Übersicht (U1-U7)
    val showSyncStatus by viewModel.sync.showSyncStatus.collectAsState() // 🆕 v2.19.0

    // 🎨 v1.7.0: Display mode (list or grid)
    val displayMode by viewModel.display.displayMode.collectAsState()
    // 🆕 v2.1.0 (F46): Grid column control
    val gridAdaptiveScaling by viewModel.display.gridAdaptiveScaling.collectAsState()
    val gridManualColumns by viewModel.display.gridManualColumns.collectAsState()
    // 🆕 v2.11.0: Note preview length preset (List + Grid)
    val notePreviewLength by viewModel.display.notePreviewLength.collectAsState()
    // 🆕 Issue #100: Zeitstempel/Icon auf Notizkarten ausblendbar
    val showNoteTimestamp by viewModel.display.showNoteTimestamp.collectAsState()
    val showNoteTypeIcon by viewModel.display.showNoteTypeIcon.collectAsState()
    val hideCheckedInPreview by viewModel.display.hideCheckedInPreview.collectAsState()
    // 🆕 collapsible sections (Pinned / Folders / Notes)
    val collapsedSections by viewModel.display.collapsedSections.collectAsState()
    // 🆕 section reordering
    val sectionOrder by viewModel.display.sectionOrder.collectAsState()
    // 🆕 v1.9.0 (F05): Custom App Title
    val customAppTitle by viewModel.display.customAppTitle.collectAsState()

    // Delete confirmation dialog state
    var showBatchDeleteDialog by remember { mutableStateOf(false) }
    // 🆕 v2.5.0: Bulk color-picker dialog
    var showBatchColorPicker by remember { mutableStateOf(false) }
    // V2.0-HeyNote: 批量贴标签弹窗状态
    var showBatchLabelDialog by remember { mutableStateOf(false) }
    // 🆕 v2.7.0 (Folders): folder dialogs
    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var showMoveSheet by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    // 🆕 v2.8.0 (Local-Only Folders): Auswahl "Server behalten / entfernen" beim Ausschließen
    var showExcludeSyncSheet by remember { mutableStateOf(false) }

    // 🔀 v1.8.0: Sort dialog state
    var showSortDialog by remember { mutableStateOf(false) }
    // v2.6.0: 排序/单双列/视图已上移至顶部双行工具栏，筛选行默认收起（点击搜索框内筛选图标展开）
    var showFilterRow by remember { mutableStateOf(false) }
    val sortOption by viewModel.query.sortOption.collectAsState()
    val sortDirection by viewModel.query.sortDirection.collectAsState()
    // 🆕 v1.9.0 (F06): Note filter state
    val noteFilter by viewModel.query.noteFilter.collectAsState()
    // 🆕 v1.9.0 (F10): Search query state
    val searchQuery by viewModel.query.searchQuery.collectAsState()
    // UI-Beta: Tippen ins Suchfeld lässt die Übersicht zurücktreten, bis der erste Buchstabe filtert.
    var searchFieldActive by remember { mutableStateOf(false) }
    val paneAlpha by animateFloatAsState(
        targetValue = if (newDesign && searchFieldActive && searchQuery.isEmpty()) SEARCH_DIM_ALPHA else 1f,
        label = "searchDim"
    )
    // 🆕 v2.16.0 (#141): Suche läuft → ordnerübergreifende, flache Trefferliste (siehe NotesPane)
    val searchActive by viewModel.searchActive.collectAsState()
    // 🆕 v2.5.0: Farbfilter-State
    val colorFilter by viewModel.query.colorFilter.collectAsState()
    val availableColors by viewModel.availableColors.collectAsState()
    // V2.0-HeyNote: 顶部标签下拉菜单数据（全部笔记/无标签笔记/所有已有标签计数）
    val labelFilter by viewModel.query.labelFilter.collectAsState()
    val availableLabels by viewModel.availableLabels.collectAsState()
    val labelFilterSummary by viewModel.labelFilterSummary.collectAsState()
    val batchPrivatePromptSubtitle = stringResource(R.string.batch_private_prompt_subtitle)
    val showArchived by viewModel.query.showArchived.collectAsState() // 🆕 v2.11.0 (Archive)
    val focusManager = LocalFocusManager.current

    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    // ⏱️ Timestamp ticker - increments every 30 seconds to trigger recomposition of relative times
    var timestampTicker by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(TIMESTAMP_UPDATE_INTERVAL_MS)
            timestampTicker = System.currentTimeMillis()
        }
    }

    // Compute isSyncing once
    val isSyncing = syncState == SyncStateManager.SyncState.SYNCING

    val isSyncAvailable = isServerConfigured
    val canSync = isSyncAvailable && !isSyncing

    // Handle snackbar events from ViewModel
    LaunchedEffect(Unit) {
        viewModel.showSnackbar.collect { data ->
            scope.launch {
                val result = snackbarHostState.showSnackbar(
                    message = data.message,
                    actionLabel = data.actionLabel,
                    duration = if (data.actionLabel != null || data.longDuration) {
                        SnackbarDuration.Long
                    } else {
                        SnackbarDuration.Short
                    }
                )
                if (result == SnackbarResult.ActionPerformed) {
                    data.onAction?.invoke()
                }
            }
        }
    }

    // v1.5.0 Hotfix: FAB manuell mit zIndex platzieren für garantierte Sichtbarkeit
    // Step 4: BoxWithConstraints 监听实时可用宽度（< 600.dp 手机单栏 / >= 600.dp 平板左右双栏）
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isDualPane = maxWidth >= TABLET_DUAL_PANE_BREAKPOINT
        val openNoteHandler: (String?) -> Unit = { noteId ->
            if (isDualPane && noteId != null) {
                activeDetail = TabletDetailTarget.ExistingNote(noteId, isPrivateContext = inPrivateSpace)
            } else {
                onOpenNote(noteId)
            }
        }
        val createNoteHandler: (NoteType, String?, Boolean) -> Unit = { noteType, folder, isPrivate ->
            if (isDualPane) {
                activeDetail = TabletDetailTarget.NewNote(
                    noteType = noteType,
                    folderName = folder,
                    isPrivateContext = isPrivate,
                    token = System.nanoTime()
                )
            } else {
                onCreateNote(noteType, folder, isPrivate)
            }
        }

        BackHandler(enabled = isDualPane && !isSelectionMode && activeDetail != null) {
            activeDetail = null
        }

        Row(modifier = Modifier.fillMaxSize()) {
            // 左侧列表区：手机端占满全屏，平板端固定 340.dp
            Box(
                modifier = if (isDualPane) {
                    Modifier
                        .width(TABLET_LIST_PANE_WIDTH)
                        .fillMaxHeight()
                } else {
                    Modifier.fillMaxSize()
                }
            ) {
        Scaffold(
            topBar = {
                // Animated switch between normal and selection TopBar
                androidx.compose.animation.AnimatedVisibility(
                    visible = isSelectionMode,
                    enter = slideInVertically() + fadeIn(),
                    exit = slideOutVertically() + fadeOut()
                ) {
                    // 🆕 v2.8.0 (Local-Only Folders): alle selektierten Ordner bereits ausgeschlossen?
                    val selectedAllLocalOnly = selectedFolders.isNotEmpty() &&
                        selectedFolders.all { it in localOnlyFolderNames }
                    SelectionTopBar(
                        selectedNoteCount = selectedNotes.size,
                        selectedFolderCount = selectedFolders.size,
                        totalCount = notes.size +
                            (if (currentFolder == null && !showArchived && !searchActive) folders.size else 0),
                        allSelectedPinned = notes.filter { it.id in selectedNotes }.all { it.isPinned == true },
                        isSelectedFolderLocalOnly = selectedAllLocalOnly,
                        isArchiveView = showArchived, // 🆕 v2.11.0 (Archive)
                        inPrivateSpace = inPrivateSpace,
                        onCloseSelection = { viewModel.selection.clearSelection() },
                        onSelectAll = { viewModel.selection.selectAll() },
                        onTogglePinSelected = { viewModel.togglePinForSelected() },
                        onToggleArchiveSelected = { viewModel.toggleArchiveForSelected() }, // 🆕 v2.11.0 (Archive)
                        onColorClick = { showBatchColorPicker = true },
                        onLabelClick = { showBatchLabelDialog = true },
                        onMoveToPrivateClick = {
                            val hostActivity = activity
                            if (PrivateSpaceLock.isUnlocked.value) {
                                viewModel.moveSelectedNotesToPrivateSpace()
                            } else if (hostActivity != null) {
                                showPrivateSpacePrompt(
                                    activity = hostActivity,
                                    subtitle = batchPrivatePromptSubtitle,
                                    onSuccess = {
                                        PrivateSpaceLock.unlock()
                                        viewModel.moveSelectedNotesToPrivateSpace()
                                    },
                                    onCancelled = {},
                                    onUnavailable = { showPrivateUnavailableDialog = true }
                                )
                            } else {
                                showPrivateUnavailableDialog = true
                            }
                        },
                        onMoveOutOfPrivateClick = { viewModel.moveSelectedNotesOutOfPrivateSpace() },
                        onMoveClick = { showMoveSheet = true },
                        onRename = { showRenameDialog = true },
                        onToggleLocalOnly = {
                            when {
                                selectedAllLocalOnly -> viewModel.folders.includeFoldersInSync(selectedFolders)
                                // Server konfiguriert → User entscheidet über die Server-Kopien
                                isServerConfigured -> showExcludeSyncSheet = true
                                else -> viewModel.folders.excludeFoldersFromSync(selectedFolders, removeFromServer = false)
                            }
                        },
                        // 🆕 v2.9.0 (Trash): reine Notiz-Auswahl wandert direkt in den Papierkorb
                        // (kein Bestätigungs-Sheet); nur bei Ordnern im Spiel erscheint der Dialog.
                        onDeleteSelected = {
                            if (selectedFolders.isNotEmpty()) {
                                showBatchDeleteDialog = true
                            } else {
                                viewModel.trash.moveSelectedToTrash()
                            }
                        }
                    )
                }
                val headerHaptic = LocalHapticFeedback.current
                androidx.compose.animation.AnimatedVisibility(
                    visible = !isSelectionMode,
                    enter = slideInVertically() + fadeIn(),
                    exit = slideOutVertically() + fadeOut()
                ) {
                    // V2.6.7-heynote: 顶部 Header 区域从左向右划至少半屏进入/切换私密区，不拦截点击与搜索框输入
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .pointerInput(inPrivateSpace) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    val swipeThresholdPx = size.width * 0.5f
                                    var totalDx = 0f
                                    var totalDy = 0f
                                    var triggered = false
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!change.pressed) break
                                        val delta = change.position - change.previousPosition
                                        totalDx += delta.x
                                        totalDy += delta.y
                                        if (!triggered && swipeThresholdPx > 0f &&
                                            totalDx >= swipeThresholdPx &&
                                            totalDx > abs(totalDy) * 1.5f
                                        ) {
                                            triggered = true
                                            headerHaptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            if (inPrivateSpace) {
                                                viewModel.exitPrivateSpace()
                                            } else {
                                                onOpenPrivateSpace()
                                            }
                                            change.consume()
                                        }
                                    }
                                }
                            }
                    ) {
                    if (inPrivateSpace) {
                        PrivateSpaceTopBar(
                            showFilterRow = showFilterRow,
                            onFilterToggle = { showFilterRow = !showFilterRow },
                            onCreateNote = { type -> createNoteHandler(type, null, true) },
                            labelFilterSummary = labelFilterSummary,
                            selectedLabelFilter = labelFilter,
                            onSelectLabelFilter = {
                                focusManager.clearFocus()
                                viewModel.query.selectLabelFilter(it)
                            },
                            onLockAndExit = { viewModel.exitPrivateSpace() }
                        )
                    } else if (newDesign) {
                        // v2.6.0: 手机端双行高对比度工业蓝顶部栏
                        SearchTopBar(
                            placeholder = currentFolder ?: customAppTitle.ifBlank { stringResource(R.string.main_title) },
                            searchQuery = searchQuery,
                            onSearchQueryChanged = { viewModel.query.setSearchQuery(it) },
                            showFilterRow = showFilterRow,
                            onFilterToggle = { showFilterRow = !showFilterRow },
                            onBack = if (currentFolder != null) ({ viewModel.folders.goToRoot() }) else null,
                            showCreateFolder = currentFolder == null && !showArchived,
                            onCreateNote = { type -> createNoteHandler(type, currentFolder, false) },
                            onCreateFolder = { showCreateFolderDialog = true },
                            labelFilterSummary = labelFilterSummary,
                            selectedLabelFilter = labelFilter,
                            onSelectLabelFilter = {
                                focusManager.clearFocus()
                                viewModel.query.selectLabelFilter(it)
                            },
                            onPrivateSpaceClick = onOpenPrivateSpace,
                            onAiAskClick = { showAiAskSheet = true },
                            onSortClick = { showSortDialog = true },
                            displayMode = displayMode,
                            onToggleDisplayMode = { viewModel.display.toggleDisplayMode() },
                            notePreviewLength = notePreviewLength,
                            onCyclePreviewLength = { viewModel.display.cycleNotePreviewLength() },
                            isSyncing = isSyncing || syncState == SyncStateManager.SyncState.SYNCING_SILENT,
                            syncEnabled = isSyncAvailable,
                            onSyncClick = {
                                // v2.6.0: 点击「同步」直接按既定配置一键同步并给出状态反馈
                                when {
                                    !isSyncAvailable -> scope.launch {
                                        snackbarHostState.showSnackbar("请先在设置中配置同步服务器")
                                    }
                                    isSyncing -> scope.launch {
                                        snackbarHostState.showSnackbar("正在同步中，请稍候…")
                                    }
                                    else -> {
                                        viewModel.sync.triggerManualSync(ActivityLog.Trigger.TOOLBAR)
                                        scope.launch {
                                            snackbarHostState.showSnackbar("正在按当前配置一键同步…")
                                        }
                                    }
                                }
                            },
                            onSettingsClick = { onOpenSettings(null) },
                            onSearchingChange = { searchFieldActive = it }
                        )
                    } else if (currentFolder != null) {
                        FolderTopBar(
                            folderName = currentFolder!!,
                            onBack = { viewModel.folders.goToRoot() },
                            syncEnabled = canSync,
                            onSyncLegendClick = if (isSyncAvailable) ({ viewModel.sync.openSyncStatus() }) else null,
                            syncLegendBadgeCount = syncStatusSummary.badgeCount, // 🆕 v2.19.0
                            showFilterRow = showFilterRow,
                            onFilterToggle = { showFilterRow = !showFilterRow },
                            onCreateNote = { type -> createNoteHandler(type, currentFolder, false) },
                            labelFilterSummary = labelFilterSummary,
                            selectedLabelFilter = labelFilter,
                            onSelectLabelFilter = {
                                focusManager.clearFocus()
                                viewModel.query.selectLabelFilter(it)
                            },
                            onPrivateSpaceClick = onOpenPrivateSpace,
                            onAiAskClick = { showAiAskSheet = true },
                            onSyncClick = { viewModel.sync.triggerManualSync(ActivityLog.Trigger.TOOLBAR) },
                            onSettingsClick = { onOpenSettings(null) }
                        )
                    } else {
                        MainTopBar(
                            customTitle = customAppTitle, // 🆕 v1.9.0 (F05)
                            syncEnabled = canSync,
                            onSyncLegendClick = if (isSyncAvailable) ({ viewModel.sync.openSyncStatus() }) else null,
                            syncLegendBadgeCount = syncStatusSummary.badgeCount, // 🆕 v2.19.0
                            // 🆕 v1.9.0 (F11): Sort button replaced by filter row toggle
                            showFilterRow = showFilterRow,
                            onFilterToggle = { showFilterRow = !showFilterRow },
                            showCreateFolder = !showArchived,
                            onCreateNote = { type -> createNoteHandler(type, null, false) },
                            onCreateFolder = { showCreateFolderDialog = true },
                            labelFilterSummary = labelFilterSummary,
                            selectedLabelFilter = labelFilter,
                            onSelectLabelFilter = {
                                focusManager.clearFocus()
                                viewModel.query.selectLabelFilter(it)
                            },
                            onPrivateSpaceClick = onOpenPrivateSpace,
                            onAiAskClick = { showAiAskSheet = true },
                            onSyncClick = { viewModel.sync.triggerManualSync(ActivityLog.Trigger.TOOLBAR) },
                            onSettingsClick = { onOpenSettings(null) }
                        )
                    }
                    }
                }
            },
            // FAB liegt als Fullscreen-Overlay außerhalb des Scaffolds (siehe NoteTypeFAB-Block
            // weiter unten). Das Scaffold kennt den FAB nicht und kann die Snackbar nicht
            // automatisch darüber anheben. 72.dp = 56.dp (Material Standard-FAB-Höhe) +
            // 16.dp (Column bottom padding in NoteTypeFAB).
            // Kein navigationBarsPadding() hier — das Scaffold konsumiert die Navbar-Insets
            // für seinen Layout-Bereich; innerhalb des snackbarHost-Slots wäre der Modifier
            // ein No-Op und würde die Snackbar fälschlicherweise doppelt anheben.
            snackbarHost = {
                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier
                        .padding(bottom = 72.dp)
                )
            },
            containerColor = MaterialTheme.colorScheme.surface
        ) { paddingValues ->
            // V2.6.6-heynote: 列表区域无论普通区还是私密区，下拉均统一触发「一键同步」
            PullToRefreshBox(
                isRefreshing = isSyncing,
                onRefresh = {
                    if (isSyncAvailable) {
                        viewModel.sync.triggerManualSync(ActivityLog.Trigger.PULL_REFRESH)
                    }
                },
                // Nur oben: die Liste läuft unten hinter der Gestenleiste weiter,
                // NotesList/NotesStaggeredGrid halten den Navbar-Abstand selbst im contentPadding.
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = paddingValues.calculateTopPadding())
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    // Main content column
                    Column(modifier = Modifier.fillMaxSize()) {
                        // 私密空间解锁状态条（高对比度深炭底 + 白字 + 琥珀金图标）
                        AnimatedVisibility(
                            visible = inPrivateSpace,
                            enter = expandVertically() + fadeIn(),
                            exit = shrinkVertically() + fadeOut()
                        ) {
                            PrivateSpaceStatusBanner()
                        }

                        // 🆕 v1.8.0: Einziges Sync Banner (Progress + Ergebnis)
                        SyncProgressBanner(
                            progress = syncProgress,
                            modifier = Modifier.fillMaxWidth()
                        )
                        // Play-Flavor: Banner für In-App-Updates (Download, dann „Neu starten“), sonst No-op.
                        InAppUpdateBanner()

                        // V2.0-HeyNote: 已将多行平铺标签栏迁移至顶部工具栏 `🏷️` 下拉单选，彻底释放首屏空间。
                        // 首页单行横向可滚动自适应快捷工具栏（排序/双列单列/摘要行数/待办/收藏/颜色/更多）
                        AnimatedVisibility(
                            visible = showFilterRow,
                            enter = expandVertically() + fadeIn(),
                            exit = shrinkVertically() + fadeOut()
                        ) {
                            FilterChipRow(
                                currentFilter = noteFilter,
                                onFilterSelected = { viewModel.query.setNoteFilter(it) },
                                displayMode = displayMode,
                                onToggleDisplayMode = { viewModel.display.toggleDisplayMode() },
                                notePreviewLength = notePreviewLength,
                                onCyclePreviewLength = { viewModel.display.cycleNotePreviewLength() },
                                currentColorFilter = colorFilter, // 🆕 v2.5.0
                                onColorFilterSelected = { viewModel.query.setColorFilter(it) }, // 🆕 v2.5.0
                                availableColors = availableColors, // 🆕 v2.5.0
                                archiveActive = showArchived, // 🆕 v2.11.0 (Archive)
                                onArchiveToggle = { viewModel.setShowArchived(!showArchived) }, // 🆕 v2.11.0 (Archive)
                                searchQuery = searchQuery,
                                onSearchQueryChanged = { viewModel.query.setSearchQuery(it) },
                                onSortClick = { showSortDialog = true },
                                modifier = Modifier.fillMaxWidth(),
                                showSearchField = !newDesign || inPrivateSpace,
                                showLayoutActions = !newDesign || inPrivateSpace
                            )
                        }

                        // 🆕 v2.7.0 (Folders): Ordner-Navigation mit Shared-Axis-Animation (wie Notiz öffnen).
                        // 🔧 Fix Flash beim Ordnerwechsel: jede Pane sortiert sich anhand IHRES EIGENEN
                        // folderKey selbst (statt der einen globalen, aktiven Sortierung zu vertrauen) —
                        // sonst übernimmt die gerade verschwindende Pane während der Animation kurz die
                        // Sortierung des neuen Ordners. Aktiver Ordner nutzt die reaktiven StateFlows
                        // (live-Update bei Sortierdialog); jeder andere Ordner liest seine eigene
                        // gespeicherte Einstellung.
                        val sortSettingsForPane: (String?) -> Pair<SortOption, SortDirection> = { folderKey ->
                            if (folderKey == currentFolder) {
                                sortOption to sortDirection
                            } else {
                                viewModel.query.sortSettingsFor(folderKey)
                            }
                        }
                        val sortAndPinForFolder: (List<Note>, String?) -> List<Note> = { list, folderKey ->
                            val (option, direction) = sortSettingsForPane(folderKey)
                            val sorted = sortNotes(list, option, direction)
                            sorted.filter { it.isPinned == true } + sorted.filter { it.isPinned != true }
                        }
                        // Ordner-Section folgt derselben Sortierung wie die Notizen der Pane.
                        val sortFoldersForFolder: (List<Folder>, String?) -> List<Folder> = { list, folderKey ->
                            val (option, direction) = sortSettingsForPane(folderKey)
                            sortFolders(list, option, direction)
                        }
                        // 🔧 Fix Flash aufgeklappter Sections: analog sortAndPinForFolder — aktiver Ordner
                        // nutzt die reaktive StateFlow (Live-Toggle), jeder andere seinen eigenen
                        // gespeicherten Zustand, damit die verschwindende Pane während der Animation
                        // stabil bleibt.
                        val collapsedSectionsForFolder: (String?) -> Set<String> = { folderKey ->
                            if (folderKey == currentFolder) collapsedSections else viewModel.display.collapsedSectionsFor(folderKey)
                        }
                        AnimatedContent(
                            targetState = currentFolder,
                            transitionSpec = { folderNavTransition(forward = targetState != null) },
                            label = "folderNav",
                            modifier = Modifier
                                .weight(1f)
                                .graphicsLayer { alpha = paneAlpha }
                        ) { folderKey ->
                            NotesPane(
                                folderKey = folderKey,
                                isActive = folderKey == currentFolder,
                                notes = notes,
                                sortOption = sortOption,
                                sortDirection = sortDirection,
                                sortAndPin = sortAndPinForFolder,
                                sortFoldersFn = sortFoldersForFolder,
                                displayMode = displayMode,
                                folders = folders,
                                folderNoteCounts = folderNoteCounts,
                                isServerConfigured = isServerConfigured,
                                selectedNotes = selectedNotes,
                                selectedFolders = selectedFolders,
                                localOnlyFolderNames = localOnlyFolderNames, // 🆕 v2.8.0 (Local-Only Folders)
                                isSelectionMode = isSelectionMode,
                                timestampTicker = timestampTicker,
                                gridAdaptiveScaling = gridAdaptiveScaling,
                                gridManualColumns = gridManualColumns,
                                notePreviewLength = notePreviewLength,
                                showNoteTimestamp = showNoteTimestamp,
                                showNoteTypeIcon = showNoteTypeIcon,
                                hideCheckedInPreview = hideCheckedInPreview,
                                collapsedSectionsForFolder = collapsedSectionsForFolder,
                                sectionOrder = sectionOrder,
                                scrollToTop = scrollToTop,
                                syncScrollToTop = syncScrollToTop,
                                noteFilter = noteFilter,
                                colorFilter = colorFilter,
                                labelFilter = labelFilter,
                                showArchived = showArchived, // 🆕 v2.11.0 (Archive)
                                inPrivateSpace = inPrivateSpace,
                                isPrivateDecrypting = isPrivateDecrypting,
                                searchActive = searchActive, // 🆕 v2.16.0 (#141)
                                onResetScrollToTop = { viewModel.resetScrollToTop() },
                                onResetSyncScrollToTop = { viewModel.sync.resetSyncCompletedScrollToTop() },
                                onEnterFolder = { viewModel.folders.enterFolder(it) },
                                onFolderLongPress = { viewModel.selection.startSelectionWithFolder(it) },
                                onFolderSelectionToggle = { viewModel.selection.toggleFolderSelection(it) },
                                onToggleSection = { viewModel.display.toggleSectionCollapsed(it) },
                                onMoveSection = { from, to -> viewModel.display.swapSections(from, to) },
                                onOpenNote = { openNoteHandler(it) },
                                onStartSelection = { viewModel.selection.startSelectionMode(it) },
                                onToggleSelection = { viewModel.selection.toggleNoteSelection(it) },
                                onCanScrollToTopChanged = { canScrollToTop = it },
                                focusManager = focusManager
                            )
                        }
                    }

                    // FAB ist jetzt außerhalb des Scaffolds als Fullscreen-Overlay — siehe unten
                }
            }
            if (showBatchDeleteDialog) {
                // 🆕 v2.9.0 (Trash): nur noch der Ordner-Branch; Notizen-only löscht direkt (siehe oben).
                val hasNonEmptyFolders = selectedFolders.any { (folderNoteCounts[it] ?: 0) > 0 }
                DeleteSelectionDialog(
                    noteCount = selectedNotes.size,
                    folderCount = selectedFolders.size,
                    hasNonEmptyFolders = hasNonEmptyFolders,
                    onDismiss = { showBatchDeleteDialog = false },
                    onConfirm = { keep ->
                        viewModel.trash.deleteSelection(keepContainedNotes = keep)
                        showBatchDeleteDialog = false
                    }
                )
            }

            // 🆕 v2.19.0: Sync-Status-Dialog (vorher nur Symbol-Legende) + v1.1.0-heynote 同步模式选择
            if (showSyncStatus) {
                SyncStatusDialog(
                    summary = syncStatusSummary,
                    // Auch still: ein Retry während eines stillen Syncs promotet ihn nur.
                    isSyncing = syncState == SyncStateManager.SyncState.SYNCING ||
                        syncState == SyncStateManager.SyncState.SYNCING_SILENT,
                    syncPolicy = syncPolicy,
                    onSyncModeChange = { viewModel.sync.setSyncMode(it) },
                    onUploadOverwriteChange = { viewModel.sync.setUploadOverwriteServer(it) },
                    onUploadSaveCopyChange = { viewModel.sync.setUploadSaveCopyOnConflict(it) },
                    onDownloadOverwriteChange = { viewModel.sync.setDownloadOverwriteLocal(it) },
                    // ponytail: zählt als Toolbar-Sync (beides „vom Nutzer"); eigener Trigger, falls die Rohdaten das trennen müssen
                    onRetry = { viewModel.sync.triggerManualSync(ActivityLog.Trigger.TOOLBAR) },
                    onOpenNote = { id ->
                        viewModel.sync.closeSyncStatus()
                        openNoteHandler(id)
                    },
                    onOpenSettings = { route ->
                        viewModel.sync.closeSyncStatus()
                        onOpenSettings(route)
                    },
                    onDismiss = { viewModel.sync.closeSyncStatus() }
                )
            }

            // 🔀 v1.8.0: Sort Dialog
            if (showSortDialog) {
                SortDialog(
                    currentOption = sortOption,
                    currentDirection = sortDirection,
                    onOptionSelected = { option ->
                        viewModel.query.setSortOption(option)
                    },
                    onDirectionToggled = {
                        viewModel.query.toggleSortDirection()
                    },
                    onResetToDefault = { viewModel.query.resetSortToDefault() },
                    onDismiss = { showSortDialog = false }
                )
            }
        } // end Scaffold

        // 🆕 v2.5.0: Einheitliche Farbe der Selektion für den Batch-ColorPicker:
        // 1 Notiz oder alle Notizen gleiche Farbe → diese Farbe anzeigen
        // Gemischte Farben oder leere Selektion → null (kein Highlight)
        val selectedDisplayColor: String? by remember {
            derivedStateOf {
                val noteColors = notes.filter { it.id in selectedNotes }.map { it.color }
                val folderColors = folders.filter { it.name in selectedFolders }.map { it.color }
                (noteColors + folderColors).distinct().singleOrNull()
            }
        }

        // 🆕 v2.5.0: Bulk colour picker — shown as overlay above Scaffold
        if (showBatchColorPicker) {
            NoteColorPickerSheet(
                currentColor = selectedDisplayColor,
                onColorSelected = { hex ->
                    viewModel.setColorForSelected(hex)
                    showBatchColorPicker = false
                },
                onDismiss = { showBatchColorPicker = false }
            )
        }

        // V2.0-HeyNote: 批量“贴标签”多选面板
        if (showBatchLabelDialog && selectedNotes.isNotEmpty()) {
            val selectedNoteObjs = remember(notes, selectedNotes) {
                notes.filter { it.id in selectedNotes }
            }
            val anyLabels = remember(selectedNoteObjs) {
                selectedNoteObjs.flatMap { it.labels.orEmpty() }
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .toSet()
            }
            val commonLabels = remember(selectedNoteObjs, anyLabels) {
                if (selectedNoteObjs.isEmpty()) {
                    emptySet()
                } else {
                    anyLabels.filter { tag ->
                        selectedNoteObjs.all { n -> n.labels.orEmpty().any { it.equals(tag, ignoreCase = true) } }
                    }.toSet()
                }
            }
            BatchLabelDialog(
                selectedNoteCount = selectedNotes.size,
                existingLabels = availableLabels,
                selectedNotesCommonLabels = commonLabels,
                selectedNotesAnyLabels = anyLabels,
                onApply = { toAdd, toRemove ->
                    viewModel.batchUpdateLabelsForSelected(toAdd, toRemove)
                },
                onDismiss = { showBatchLabelDialog = false }
            )
        }

        // 🆕 v2.7.0 (Folders): Folder dialogs/sheet
        if (showCreateFolderDialog) {
            CreateFolderDialog(
                showLocalOnlyOption = isServerConfigured, // 🆕 v2.8.0 (Local-Only Folders)
                onConfirm = { name, localOnly ->
                    viewModel.folders.createFolder(name, localOnly)
                    showCreateFolderDialog = false
                },
                onDismiss = { showCreateFolderDialog = false }
            )
        }
        // 🆕 v2.8.0 (Local-Only Folders): Auswahl was mit den Server-Kopien passieren soll
        if (showExcludeSyncSheet) {
            ExcludeFolderSyncSheet(
                onRemoveFromServer = {
                    viewModel.folders.excludeFoldersFromSync(selectedFolders, removeFromServer = true)
                    showExcludeSyncSheet = false
                },
                onKeepOnServer = {
                    viewModel.folders.excludeFoldersFromSync(selectedFolders, removeFromServer = false)
                    showExcludeSyncSheet = false
                },
                onDismiss = { showExcludeSyncSheet = false }
            )
        }
        if (showMoveSheet) {
            MoveToFolderSheet(
                folders = folders,
                currentFolder = currentFolder,
                onMoveToRoot = {
                    viewModel.folders.moveSelectedNotesTo(null)
                    showMoveSheet = false
                },
                onMoveToFolder = { f ->
                    viewModel.folders.moveSelectedNotesTo(f)
                    showMoveSheet = false
                },
                onCreateFolder = { name -> viewModel.folders.createFolder(name) },
                onDismiss = { showMoveSheet = false }
            )
        }
        // 🆕 v2.7.0 (Folders): Rename-Dialog für genau 1 selektierten Ordner
        if (showRenameDialog) {
            val renameTarget = selectedFolders.singleOrNull()
            if (renameTarget != null) {
                RenameFolderDialog(
                    currentName = renameTarget,
                    existingNames = folders.map { it.name },
                    onConfirm = { newName ->
                        viewModel.folders.renameFolder(renameTarget, newName)
                        showRenameDialog = false
                    },
                    onDismiss = { showRenameDialog = false }
                )
            } else {
                showRenameDialog = false
            }
        }

        // V2.5.0-heynote: AI 问笔记全宽轻量对话弹窗（纯云端模式，支持点击来源笔记直接跳转）
        if (showAiAskSheet) {
            AiAskNotesSheet(
                onDismiss = { showAiAskSheet = false },
                onOpenSourceNote = { src ->
                    val targetTitle = src.title.trim()
                    val targetFolder = src.folder?.trim().orEmpty()
                    val stemFromPath = src.relPath.substringAfterLast('/').removeSuffix(".md").trim()
                    val matched = notes.firstOrNull { n ->
                        n.title.trim().equals(targetTitle, ignoreCase = true) &&
                            n.folderName.orEmpty().trim().equals(targetFolder, ignoreCase = true)
                    } ?: notes.firstOrNull { n ->
                        n.title.trim().equals(targetTitle, ignoreCase = true)
                    } ?: notes.firstOrNull { n ->
                        stemFromPath.isNotEmpty() && n.title.trim().equals(stemFromPath, ignoreCase = true)
                    }
                    if (matched != null) {
                        showAiAskSheet = false
                        openNoteHandler(matched.id)
                    } else {
                        scope.launch {
                            snackbarHostState.showSnackbar("未在本地笔记中找到《$targetTitle》，请先同步或检查归档/私密空间")
                        }
                    }
                },
                onOpenServerSettings = {
                    onOpenSettings(SettingsRoute.Server.route)
                }
            )
        }

        if (showPrivateUnavailableDialog) {
            AlertDialog(
                onDismissRequest = { showPrivateUnavailableDialog = false },
                title = { Text(stringResource(R.string.private_space_unavailable_title)) },
                text = { Text(stringResource(R.string.private_space_unavailable_message)) },
                confirmButton = {
                    TextButton(onClick = {
                        showPrivateUnavailableDialog = false
                        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            @Suppress("InlinedApi")
                            Intent(Settings.ACTION_BIOMETRIC_ENROLL).apply {
                                putExtra(
                                    Settings.EXTRA_BIOMETRIC_AUTHENTICATORS_ALLOWED,
                                    AppLock.allowedAuthenticators()
                                )
                            }
                        } else {
                            Intent(Settings.ACTION_SECURITY_SETTINGS)
                        }
                        runCatching { context.startActivity(intent) }
                    }) { Text(stringResource(R.string.app_lock_open_settings)) }
                },
                dismissButton = {
                    TextButton(onClick = { showPrivateUnavailableDialog = false }) {
                        Text(stringResource(R.string.cancel))
                    }
                }
            )
        }

        // V2.4.0-heynote: 右下角 + 按钮上方随滚动显示的「一键返回最顶端」悬浮按钮
        androidx.compose.animation.AnimatedVisibility(
            visible = canScrollToTop && !isSelectionMode,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(end = 20.dp, bottom = 84.dp)
                .zIndex(Float.MAX_VALUE - 1f)
        ) {
            androidx.compose.material3.SmallFloatingActionButton(
                onClick = { viewModel.scrollToTop() },
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer
            ) {
                androidx.compose.material3.Icon(
                    imageVector = Icons.Filled.KeyboardArrowUp,
                    contentDescription = stringResource(R.string.action_scroll_to_top)
                )
            }
        }

        // 🆕 v1.11.0: FAB als Fullscreen-Overlay ÜBER dem Scaffold — Scrim deckt Statusbar ab
        // 🆕 v2.11.0 (Archive): FAB im Archiv ausgeblendet (Archiv legt keine neuen Notizen an).
        androidx.compose.animation.AnimatedVisibility(
            visible = !isSelectionMode && !showArchived,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .fillMaxSize()
                .zIndex(Float.MAX_VALUE)
        ) {
            NoteTypeFAB(
                showCreateFolder = currentFolder == null && !inPrivateSpace,
                onCreateNote = { type -> createNoteHandler(type, if (inPrivateSpace) null else currentFolder, inPrivateSpace) },
                onCreateFolder = { showCreateFolderDialog = true }
            )
        }
            } // end left pane Box

            if (isDualPane) {
                VerticalDivider(
                    thickness = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                ) {
                    val detail = activeDetail
                    if (detail == null) {
                        TabletDetailEmptyState(
                            inPrivateSpace = inPrivateSpace,
                            onCreateNote = {
                                createNoteHandler(
                                    NoteType.TEXT,
                                    if (inPrivateSpace) null else currentFolder,
                                    inPrivateSpace
                                )
                            }
                        )
                    } else {
                        TabletNoteDetailPane(
                            target = detail,
                            onClose = { activeDetail = null },
                            onRefreshMainList = { viewModel.loadNotes(forceReload = true) },
                            onDeleteRequested = { noteId -> viewModel.trash.moveToTrashFromEditor(noteId) },
                            onArchiveToggleRequested = { noteId -> viewModel.toggleArchiveFromEditor(noteId) },
                            onPrivateStateChanged = { isPriv -> activeDetailIsPrivate = isPriv }
                        )
                    }
                }
            }
        } // end Row
    } // end BoxWithConstraints
}
// Version: V2.6.7-heynote
