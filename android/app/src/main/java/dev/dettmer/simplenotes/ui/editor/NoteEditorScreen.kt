// Version: V2.0-HeyNote
package dev.dettmer.simplenotes.ui.editor

import android.content.ClipData
import android.content.res.Configuration
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.placeCursorAtEnd
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.InsertLink
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Label
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import dev.dettmer.simplenotes.R
import dev.dettmer.simplenotes.markdown.MarkdownEngine
import dev.dettmer.simplenotes.markdown.MarkdownOutputTransformation
import dev.dettmer.simplenotes.markdown.findLinkAtOffset
import dev.dettmer.simplenotes.markdown.rememberHighlightColors
import dev.dettmer.simplenotes.markdown.rememberLinkColor
import dev.dettmer.simplenotes.markdown.MarkdownPreview
import dev.dettmer.simplenotes.markdown.TapAnchor
import dev.dettmer.simplenotes.models.NoteType
import dev.dettmer.simplenotes.security.PrivateSpaceLock
import dev.dettmer.simplenotes.security.showPrivateSpacePrompt
import dev.dettmer.simplenotes.ui.editor.components.ChecklistSortDialog
import dev.dettmer.simplenotes.ui.editor.components.ChecklistTargetPickerDialog
import dev.dettmer.simplenotes.ui.editor.components.EditorBarTitle
import dev.dettmer.simplenotes.ui.editor.components.MarkdownToolbar
import dev.dettmer.simplenotes.ui.editor.components.NoteMetaLine
import dev.dettmer.simplenotes.ui.editor.components.NoteStatsPill
import dev.dettmer.simplenotes.ui.editor.components.SaveStateButton
import dev.dettmer.simplenotes.ui.editor.components.SheetTitleField
import dev.dettmer.simplenotes.ui.editor.components.WordCounterVisibility
import dev.dettmer.simplenotes.ui.editor.components.collapseUp
import dev.dettmer.simplenotes.ui.editor.components.noteColorGradient
import dev.dettmer.simplenotes.ui.editor.components.rememberImeOpenFraction
import dev.dettmer.simplenotes.ui.editor.components.shrinkWithKeyboard
import dev.dettmer.simplenotes.ui.main.components.NoteColorPickerSheet
import dev.dettmer.simplenotes.ui.theme.Dimensions
import dev.dettmer.simplenotes.ui.theme.LocalFontSizeMultiplier
import dev.dettmer.simplenotes.ui.theme.LocalNewDesign
import dev.dettmer.simplenotes.ui.theme.NoteColorPalette
import dev.dettmer.simplenotes.utils.AssetReferences
import dev.dettmer.simplenotes.utils.NoteShareHelper
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal const val LAYOUT_DELAY_MS = 100L

// UI-Beta: Überblenden zwischen Lesen und Bearbeiten
private const val MODE_CROSSFADE_MS = 180
private const val IME_HIDE_TIMEOUT_MS = 600L

/**
 * Main Composable for the Note Editor screen.
 *
 * v1.5.0: Jetpack Compose NoteEditor Redesign
 * - Supports both TEXT and CHECKLIST notes
 * - Drag & Drop reordering for checklist items
 * - Auto-keyboard focus for new items
 */
// Abbau: TECH_DEBT_ROADMAP.md Slice 5
@OptIn(ExperimentalMaterial3Api::class)
@Suppress("LongMethod", "CyclomaticComplexMethod")
@Composable
fun NoteEditorScreen(
    viewModel: NoteEditorViewModel,
    onNavigateBack: () -> Unit,
    isEmbeddedPane: Boolean = false
) {
    val uiState by viewModel.uiState.collectAsState()
    val checklistItems by viewModel.checklistItems.collectAsState()
    // 🆕 (#126-Nachgang): Anzeigemodus der Statistik-Pille, notizübergreifend gemerkt.
    val noteStatsMode by viewModel.noteStatsMode.collectAsState()

    // 🔧 v2.3.0: Block ALL rendering until async note load completes.
    // Must be before any remember/LaunchedEffect blocks so they never
    // execute with stale UiState defaults (noteType=TEXT, isNewNote=true).
    if (uiState.isLoading) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.surface
        ) {}
        return
    }

    // V2.0-HeyNote: 需求 8——新建笔记默认直接进入编辑态，打开已有笔记一律默认进入只读浏览模式（不弹键盘），
    // 需手动点击顶部“编辑（铅笔）”按钮才切换至编辑态。
    var savedPreviewMode by rememberSaveable { mutableStateOf(true) }
    var savedChecklistReadMode by rememberSaveable { mutableStateOf(true) }
    var isPreviewMode by rememberSaveable(uiState.isNewNote, uiState.noteType) {
        mutableStateOf(
            when {
                uiState.isNewNote -> false
                uiState.noteType == NoteType.CHECKLIST -> savedChecklistReadMode
                else -> savedPreviewMode
            }
        )
    }
    var showChecklistSortDialog by remember { mutableStateOf(false) } // 🔀 v1.8.0
    val lastChecklistSortOption by viewModel.lastChecklistSortOption.collectAsState() // 🔀 v1.8.0
    val autosaveIndicatorVisible by viewModel.autosaveIndicatorVisible.collectAsState() // 🆕 v1.9.0
    val canUndo by viewModel.canUndo.collectAsState() // 🆕 v1.10.0
    val canRedo by viewModel.canRedo.collectAsState() // 🆕 v1.10.0
    var showOverflowMenu by remember { mutableStateOf(false) } // 🆕 v1.10.0-Papa
    var showColorPicker by remember { mutableStateOf(false) } // 🆕 v2.5.0
    var showConvertDialog by remember { mutableStateOf(false) }
    var showAddLabelDialog by remember { mutableStateOf(false) }
    // V2.0-HeyNote: 需求 9——删除前二次确认、已有笔记修改后保存/退出二次确认
    var showDeleteConfirmDialog by remember { mutableStateOf(false) }
    var showUnsavedConfirmDialog by remember { mutableStateOf(false) }
    val allExistingLabels by viewModel.allExistingLabels.collectAsState()
    var focusNewItemId by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val editorContext = LocalContext.current
    val hostActivity = editorContext as? FragmentActivity
    val movePrivateSubtitle = stringResource(R.string.editor_private_prompt_move_subtitle)
    val removePrivateSubtitle = stringResource(R.string.editor_private_prompt_remove_subtitle)
    val privateUnavailableMsg = stringResource(R.string.private_space_unavailable_message)

    // 🆕 v2.2.0: Checklist Item Context Menu — State für Aktion 3
    var copyToChecklistItemId by remember { mutableStateOf<String?>(null) }
    val otherChecklists by viewModel.otherChecklists.collectAsState()
    val clipboard = LocalClipboard.current

    // v2.0.1: Compact toolbar for narrow displays or large font scale (Issue #48)
    // Uses LocalWindowInfo (preferred for foldable/multi-window) over LocalConfiguration.
    // effectiveWidth = window dp / fontScale — if < 360, Undo/Redo go to overflow and title is shortened
    val isCompactToolbar = with(LocalDensity.current) {
        LocalWindowInfo.current.containerSize.width.toDp().value / fontScale < 360f
    }

    // 🆕 v2.5.0: Resolve note accent colour for the 3 dp stripe below the TopAppBar.
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val noteAccentColor: Color? = NoteColorPalette
        .resolveContainer(uiState.color, isDark)
        .takeIf { it != Color.Unspecified }

    // UI-Beta: Editor als Blatt (E1-E11). Alter Pfad bleibt unverändert, bis die Beta entschieden ist.
    val newDesign = LocalNewDesign.current
    val hasUnsavedChanges by viewModel.hasUnsavedChanges.collectAsState()
    val lastEditedAt by viewModel.lastEditedAt.collectAsState()
    // E5: Haken nur, wenn es eine gespeicherte Fassung gibt (neue, nie gespeicherte Notiz → Diskette).
    val showSaved = newDesign && !hasUnsavedChanges && lastEditedAt != null
    // E10: Tipp auf den Text im Lesemodus öffnet das Bearbeiten an derselben Stelle.
    val previewScrollState = rememberScrollState()
    var tapAnchor by remember { mutableStateOf<TapAnchor?>(null) }

    // Strings for toast messages (avoid LocalContextGetResourceValueCall lint)
    val msgNoteIsEmpty = stringResource(R.string.note_is_empty)
    val msgNoteSaved = stringResource(R.string.note_saved)
    val msgNoteDeleted = stringResource(R.string.note_deleted)
    val msgItemCopiedToChecklist = stringResource(R.string.checklist_item_copied_toast) // 🆕 v2.2.0
    val msgNoteCopied = stringResource(R.string.toast_note_copied)
    val msgImageCopied = stringResource(R.string.toast_image_copied)
    val msgImagePlaceholder = stringResource(R.string.share_image_placeholder)
    val msgImagePlaceholderAltTemplate = stringResource(R.string.share_image_placeholder_alt)

    // v1.5.0: Auto-keyboard support
    val keyboardController = LocalSoftwareKeyboardController.current
    val imeInsets = WindowInsets.ime
    val density = LocalDensity.current
    val isImeVisible by remember { derivedStateOf { imeInsets.getBottom(density) > 0 } }
    val titleFocusRequester = remember { FocusRequester() }
    val contentFocusRequester = remember { FocusRequester() }
    var isTitleFocused by remember { mutableStateOf(false) }
    var isContentFocused by remember { mutableStateOf(false) }
    // E9 (#131): bei offener Tastatur rückt der Titel in die Leiste; Tippen darauf macht sie zum Titelfeld.
    var barTitleEditing by remember { mutableStateOf(false) }
    val barTitleFocusRequester = remember { FocusRequester() }
    val headerToBar = newDesign &&
        uiState.noteType == NoteType.TEXT &&
        !isPreviewMode &&
        (isContentFocused || barTitleEditing)
    val titleInBar = headerToBar && isImeVisible
    // E9: Kopf im Blatt und Titel in der Leiste folgen Bild für Bild der Tastatur statt eigener Animation, so
    // bewegen sich Text und Tastatur als eine Bewegung. Der Faktor fängt Wechsel bei offener Tastatur ab (Auge-Knopf).
    val headerToBarFactor = animateFloatAsState(if (headerToBar) 1f else 0f, label = "headerToBar")
    val imeOpen = rememberImeOpenFraction()
    val barProgress = remember { derivedStateOf { imeOpen.value * headerToBarFactor.value } }
    val barTitleShown by remember { derivedStateOf { barProgress.value > 0f } }
    LaunchedEffect(isImeVisible) {
        if (!isImeVisible) barTitleEditing = false
    }
    // UI-Beta: ein leerer Titel steht nur mit Schalter „Titelfeld“ da, in beiden Modi gleich, sonst
    // springt der Text beim Wechsel. „Titel hinzufügen“ im Menü blendet ihn einmalig ein, danach hält
    // ihn der Fokus bzw. der Text.
    var focusTitleOnShow by remember { mutableStateOf(false) }
    val showSheetTitle = uiState.title.isNotEmpty() ||
        isTitleFocused ||
        focusTitleOnShow ||
        uiState.titleFieldEnabled

    // 🆕 v1.9.0 (F07): Lifted TextFieldState for toolbar access
    val textFieldState = rememberTextFieldState(initialText = uiState.content)
    // v1.1.1-heynote: 图文原地分段编辑时，跟踪当前聚焦/激活的文字块 TextFieldState，供底部常驻工具栏与图片插入使用
    var activeTextFieldState by remember(textFieldState) { mutableStateOf(textFieldState) }

    // 🆕 Bild-Attachments: Photo-Picker → ViewModel verarbeitet + speichert → Markdown einfügen
    val isAttachingImage by viewModel.isAttachingImage.collectAsState()
    val imagePickerLauncher = rememberImagePickerLauncher(viewModel, { activeTextFieldState }, scope)

    // v2.0.0: Register content provider so saveOnBack() can read the latest
    // TextFieldState content directly — avoids snapshotFlow race condition
    DisposableEffect(textFieldState) {
        viewModel.contentProvider = { textFieldState.text.toString() }
        onDispose { viewModel.contentProvider = null }
    }

    // Cursor ans Ende setzen wenn Content geladen wird (einmalig)
    // 🔧 v2.3.0 (FIX-011): Sync TextFieldState when content arrives from async storage load.
    // rememberTextFieldState only uses initialText on first call; this LaunchedEffect handles
    // the case where uiState.content is updated after first composition.
    LaunchedEffect(uiState.content) {
        if (textFieldState.text.isEmpty() && uiState.content.isNotEmpty()) {
            textFieldState.edit {
                replace(0, length, uiState.content)
                placeCursorAtEnd()
            }
        }
    }

    // 🆕 v1.9.0 (F07): Auto-show keyboard when switching from preview → edit
    // v2.8.0: Also keeps savedPreviewMode in sync with isPreviewMode while in TEXT mode.
    // Guard !isNewNote prevents overwriting savedPreviewMode during the initial composition
    // (when isPreviewMode is false because the note hasn't loaded yet).
    LaunchedEffect(isPreviewMode) {
        if (uiState.noteType == NoteType.TEXT && !uiState.isNewNote) {
            savedPreviewMode = isPreviewMode
        }
        if (uiState.noteType == NoteType.CHECKLIST && !uiState.isNewNote) {
            savedChecklistReadMode = isPreviewMode
        }
        if (!isPreviewMode && uiState.noteType == NoteType.TEXT && !uiState.isNewNote) {
            delay(LAYOUT_DELAY_MS)
            contentFocusRequester.requestFocus()
            keyboardController?.show()
        }
    }

    // V2.0-HeyNote: 统一的保存与退出拦截逻辑（需求 9）：
    // - 已有笔记有实质修改：弹出“保存更改 / 放弃更改 / 继续编辑”确认框；
    // - 已有笔记未修改（含通过 Undo 恢复原状）：直接退出并保持原有 modified 时间戳不变；
    // - 新建笔记：直接保存/退出。
    val handleRequestSave: () -> Unit = {
        if (!uiState.isNewNote && viewModel.hasModificationsFromInitial()) {
            keyboardController?.hide()
            showUnsavedConfirmDialog = true
        } else {
            viewModel.saveNote()
        }
    }
    val handleRequestExit: () -> Unit = {
        if (!uiState.isNewNote && viewModel.hasModificationsFromInitial()) {
            keyboardController?.hide()
            showUnsavedConfirmDialog = true
        } else if (!uiState.isNewNote) {
            keyboardController?.hide()
            viewModel.restoreBaselineIfUnchanged { onNavigateBack() }
        } else {
            onNavigateBack()
        }
    }

    // 拦截系统返回手势：已有笔记存在未确认修改时先弹出二次确认对话框
    BackHandler(enabled = !isEmbeddedPane) {
        handleRequestExit()
    }

    // V2.0-HeyNote: 需求 8——仅新建笔记自动聚焦并弹出键盘，打开已有笔记严禁自动弹键盘
    LaunchedEffect(uiState.isNewNote) {
        if (!uiState.isNewNote) return@LaunchedEffect
        delay(LAYOUT_DELAY_MS)
        when {
            !uiState.newNoteFocusContent && (!newDesign || uiState.titleFieldEnabled) -> {
                titleFocusRequester.requestFocus()
                keyboardController?.show()
            }
            uiState.noteType == NoteType.TEXT -> {
                contentFocusRequester.requestFocus()
                keyboardController?.show()
            }
            else -> {
                focusNewItemId = checklistItems.firstOrNull()?.id
                keyboardController?.show()
            }
        }
    }

    // Handle events
    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is NoteEditorEvent.ShowToast -> {
                    val message = when (event.message) {
                        ToastMessage.NOTE_IS_EMPTY -> msgNoteIsEmpty
                        ToastMessage.NOTE_SAVED -> msgNoteSaved
                        ToastMessage.NOTE_DELETED -> msgNoteDeleted
                        ToastMessage.ITEM_COPIED_TO_CHECKLIST -> msgItemCopiedToChecklist // 🆕 v2.2.0
                    }
                    scope.launch { snackbarHostState.showSnackbar(message) }
                }
                is NoteEditorEvent.NavigateBack -> onNavigateBack()
                is NoteEditorEvent.RestoreContent -> { // 🆕 v1.10.0: Undo/Redo
                    textFieldState.edit {
                        replace(0, length, event.content)
                        placeCursorAtEnd()
                    }
                }
                // 🆕 v1.10.0-P2: handled by Activity (deletion forwarded to MainViewModel)
                is NoteEditorEvent.NoteDeleteRequested -> Unit
                is NoteEditorEvent.NoteArchiveToggleRequested -> Unit // 🆕 v2.11.0: handled by Activity
                // 🆕 v1.10.0-Papa: handled by Activity
                is NoteEditorEvent.OpenCalendar -> Unit
                is NoteEditorEvent.ShareAsText -> Unit
                is NoteEditorEvent.ShareAsMarkdown -> Unit
                is NoteEditorEvent.ShareAsLongImage -> Unit
                is NoteEditorEvent.ShareAsPdf -> Unit
                is NoteEditorEvent.CopyToClipboard -> {
                    scope.launch {
                        // 🆕 Bild-Attachments: bewusst reiner Text mit Platzhaltern. Ein Clip mit
                        // Text + Bild-URIs liefert pro Empfänger ein anderes Ergebnis (Telegram und
                        // Thunderbird nehmen den Text, Element X nur die Bilder und verliert den Text) —
                        // der Sender kann das nicht steuern. Bilder gehen über Teilen (SEND_MULTIPLE).
                        val text = if (AssetReferences.extractAssetNames(event.text).isEmpty()) {
                            event.text
                        } else {
                            NoteShareHelper.formatTextForShare(event.text) { alt ->
                                if (alt.isBlank()) msgImagePlaceholder else msgImagePlaceholderAltTemplate.format(alt)
                            }
                        }
                        clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("", text)))
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                            snackbarHostState.showSnackbar(msgNoteCopied)
                        }
                    }
                }
                is NoteEditorEvent.ActivatePreviewMode -> {
                    isPreviewMode = uiState.defaultStartInPreviewMode
                }
                is NoteEditorEvent.RequestContentFocus -> {
                    delay(LAYOUT_DELAY_MS)
                    contentFocusRequester.requestFocus()
                    keyboardController?.show()
                }
            }
        }
    }

    // Collect snackbar messages from Activity-originated actions (share, PDF, etc.)
    LaunchedEffect(Unit) {
        viewModel.showSnackbar.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    val noteStatsVisible = uiState.wordCounterVisibility.visibleIn(isPreviewMode)
    val surfaceColor = MaterialTheme.colorScheme.surface
    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = if (newDesign) Color.Transparent else surfaceColor,
        // contentColorFor(Transparent) fällt auf Schwarz zurück; Icons ohne tint wären im dunklen Theme unsichtbar.
        contentColor = MaterialTheme.colorScheme.onSurface,
        topBar = {
            TopAppBar(
                title = {
                    if (!newDesign) {
                        NoteEditorToolbarTitle(
                            toolbarTitle = uiState.toolbarTitle,
                            autosaveIndicatorVisible = autosaveIndicatorVisible,
                            compact = isCompactToolbar
                        )
                    }
                    // E3: ohne Tastatur bleibt die Leiste leer, der Titel steht groß im Blatt.
                    // E9: mit Tastatur gleitet er in die Leiste, im Gleichlauf mit dem Blatt-Titel unten.
                    if (newDesign && barTitleShown) {
                        Box(
                            modifier = Modifier.graphicsLayer {
                                val p = barProgress.value
                                alpha = p
                                translationY = (1f - p) * size.height / 2
                            }
                        ) {
                            EditorBarTitle(
                                title = uiState.title,
                                showTitle = uiState.title.isNotEmpty() || uiState.titleFieldEnabled,
                                editing = barTitleEditing,
                                onTitleChange = { viewModel.updateTitle(it) },
                                onStartEditing = { barTitleEditing = true },
                                onEditingDone = { backToText ->
                                    barTitleEditing = false
                                    if (backToText) contentFocusRequester.requestFocus()
                                },
                                focusRequester = barTitleFocusRequester,
                                meta = {
                                    NoteMetaLine(
                                        editedAt = null,
                                        text = uiState.content,
                                        mode = noteStatsMode,
                                        showStats = noteStatsVisible,
                                        onCycle = { viewModel.cycleNoteStatsMode() },
                                        style = MaterialTheme.typography.labelMedium,
                                        cycleOnTap = false
                                    )
                                }
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = handleRequestExit) {
                        Icon(
                            imageVector = if (isEmbeddedPane) Icons.Outlined.Close else Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.back)
                        )
                    }
                },
                actions = {
                    // E9: Leiste als Titelfeld zeigt nur Zurück und Speichern.
                    if (barTitleEditing && titleInBar) {
                        SaveStateButton(saved = showSaved) { handleRequestSave() }
                        return@TopAppBar
                    }
                    // 🆕 v1.9.0 (F07): Markdown Preview Toggle
                    // 🆕 Issue #156: auch für Checklisten (Lesemodus)
                    IconButton(
                        onClick = {
                            // Crossfade hält das Feld kurz weiter; die Tastatur soll trotzdem sofort gehen.
                            if (newDesign && !isPreviewMode) keyboardController?.hide()
                            isPreviewMode = !isPreviewMode
                        }
                    ) {
                        Icon(
                            imageVector = if (isPreviewMode) {
                                Icons.Outlined.Edit
                            } else {
                                Icons.Outlined.Visibility
                            },
                            contentDescription = stringResource(
                                if (uiState.noteType == NoteType.TEXT) {
                                    R.string.editor_toggle_preview
                                } else {
                                    R.string.editor_toggle_read_mode
                                }
                            )
                        )
                    }

                    // v2.0.1: Undo/Redo in toolbar for wide displays, overflow for narrow (Issue #48)
                    if (!isCompactToolbar) {
                        IconButton(
                            onClick = { viewModel.undo() },
                            enabled = canUndo
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Undo,
                                contentDescription = stringResource(R.string.editor_undo)
                            )
                        }
                        IconButton(
                            onClick = { viewModel.redo() },
                            enabled = canRedo
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Redo,
                                contentDescription = stringResource(R.string.editor_redo)
                            )
                        }
                    }

                    // Step 3: 星标收藏快捷切换按钮（高对比度实心琥珀星 / 空心星）
                    IconButton(onClick = { viewModel.toggleFavorite() }) {
                        Icon(
                            imageVector = if (uiState.isFavorite) Icons.Filled.Star else Icons.Outlined.StarBorder,
                            contentDescription = stringResource(R.string.action_toggle_favorite),
                            tint = if (uiState.isFavorite) {
                                if (isDark) Color(0xFFF59E0B) else Color(0xFFD97706)
                            } else {
                                LocalContentColor.current
                            }
                        )
                    }

                    // Save button (E5: im neuen Design mit Zustand)
                    SaveStateButton(saved = showSaved) { handleRequestSave() }

                    // 🆕 v1.10.0-Papa: Overflow menu (Calendar, Share, PDF, Delete)
                    // 🆕 v1.10.0-P2: Box ensures menu anchors to the ⋮ button,
                    // not to the full actions block (fixes position inconsistency
                    // between text and checklist note types)
                    Box {
                        IconButton(onClick = {
                            if (isImeVisible) {
                                // Issue #114: Das Menü-Popup misst sich nicht neu, wenn die Tastatur nach dem
                                // Öffnen verschwindet; Archiv/Löschen wären abgeschnitten. Erst Tastatur zu, dann Menü.
                                keyboardController?.hide()
                                scope.launch {
                                    withTimeoutOrNull(IME_HIDE_TIMEOUT_MS) { snapshotFlow { isImeVisible }.first { !it } }
                                    showOverflowMenu = true
                                }
                            } else {
                                showOverflowMenu = true
                            }
                        }) {
                            Icon(
                                imageVector = Icons.Default.MoreVert,
                                contentDescription = stringResource(R.string.share_overflow_menu)
                            )
                        }
                        EditorOverflowMenu(
                            expanded = showOverflowMenu,
                            onDismiss = { showOverflowMenu = false },
                            viewModel = viewModel,
                            uiState = uiState,
                            flags = EditorMenuFlags(
                                compactToolbar = isCompactToolbar,
                                canUndo = canUndo,
                                canRedo = canRedo,
                                isPreviewMode = isPreviewMode,
                                isAttachingImage = isAttachingImage,
                                newDesign = newDesign,
                                showSheetTitle = showSheetTitle
                            )
                        ) { action ->
                            when (action) {
                                EditorMenuAction.PICK_IMAGE -> imagePickerLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                                EditorMenuAction.SORT -> showChecklistSortDialog = true
                                EditorMenuAction.ADD_TITLE -> focusTitleOnShow = true
                                EditorMenuAction.COLOR -> showColorPicker = true
                                EditorMenuAction.CONVERT -> showConvertDialog = true
                                EditorMenuAction.DELETE -> showDeleteConfirmDialog = true
                                EditorMenuAction.TOGGLE_PRIVATE -> {
                                    val targetPrivate = !uiState.isPrivate
                                    if (PrivateSpaceLock.isUnlocked.value) {
                                        viewModel.togglePrivate(targetPrivate)
                                    } else if (hostActivity != null) {
                                        showPrivateSpacePrompt(
                                            activity = hostActivity,
                                            subtitle = if (targetPrivate) movePrivateSubtitle else removePrivateSubtitle,
                                            onSuccess = {
                                                PrivateSpaceLock.unlock()
                                                viewModel.togglePrivate(targetPrivate)
                                            },
                                            onCancelled = {},
                                            onUnavailable = {
                                                scope.launch { snackbarHostState.showSnackbar(privateUnavailableMsg) }
                                            }
                                        )
                                    } else {
                                        scope.launch { snackbarHostState.showSnackbar(privateUnavailableMsg) }
                                    }
                                }
                            }
                        }
                    } // Box
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    // 🆕 v2.5.0: neutral bar; accent shown as stripe below. E7: im neuen Design durchsichtig
                    // über dem Farbverlauf.
                    containerColor = if (newDesign) Color.Transparent else MaterialTheme.colorScheme.surface
                )
            )
        },
        modifier = Modifier
            .imePadding()
            .then(if (newDesign) Modifier.noteColorGradient(noteAccentColor, surfaceColor, isDark) else Modifier)
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            // 🆕 v2.5.0: 3 dp accent stripe, full width, outside content padding (E7: im neuen Design Verlauf)
            if (!newDesign) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(noteAccentColor ?: Color.Transparent)
                )
            }
            // V2.0-HeyNote: 需求 11——进入编辑态后，格式工具栏常驻固定在屏幕底部；
            // 键盘收起时贴底，键盘弹出时由 Scaffold 的 imePadding() 自动顶起在键盘上方
            val showFormattingBar = uiState.noteType == NoteType.TEXT && !isPreviewMode
            Column(
                modifier = Modifier
                    .weight(1f)
                    .wrapContentWidth(align = Alignment.CenterHorizontally) // 🆕 v1.10.0-P2: Center on tablets
                    .widthIn(max = 680.dp) // Step 4: 平板宽屏限制正文最大阅读宽度 680.dp 居中，防止出现过长面条字
                    .fillMaxWidth() // 🆕 v1.10.0-P2: Fill up to constrained width
                    .padding(
                        start = Dimensions.SpacingLarge,
                        end = Dimensions.SpacingLarge,
                        top = if (newDesign) Dimensions.SpacingSmall else Dimensions.SpacingLarge,
                        bottom = if (showFormattingBar) 0.dp else Dimensions.SpacingLarge
                    )
            ) {
                // 🆕 v2.16.0: Konflikt-Banner über allem anderen — die Entscheidung kommt vor
                // dem Weiterschreiben, sonst läuft der nächste Upload wieder in dasselbe 412.
                if (uiState.isPrivate) {
                    Surface(
                        color = Color(0xFF141C24),
                        contentColor = Color.White,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = Dimensions.SpacingMedium)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Lock,
                                contentDescription = null,
                                tint = Color(0xFFFFB300),
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = stringResource(R.string.editor_private_badge),
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White
                            )
                        }
                    }
                }
                if (uiState.decryptionFailed) {
                    Surface(
                        color = Color(0xFF7F1D1D),
                        contentColor = Color.White,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = Dimensions.SpacingMedium)
                    ) {
                        Text(
                            text = stringResource(R.string.editor_private_decrypt_failed),
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                        )
                    }
                }
                if (uiState.hasConflict) {
                    ConflictBanner(
                        onKeepLocal = { viewModel.resolveConflictKeepLocal() },
                        onUseServer = { viewModel.resolveConflictUseServer() },
                        onCompare = { viewModel.showConflictCompare() },
                        compareEnabled = !uiState.conflictCompareLoading,
                        modifier = Modifier.padding(bottom = Dimensions.SpacingMedium)
                    )
                }
                uiState.conflictVersions?.let { versions ->
                    ConflictCompareDialog(
                        versions = versions,
                        onKeepLocal = { viewModel.resolveConflictKeepLocal() },
                        onUseServer = { viewModel.resolveConflictUseServer() },
                        onDismiss = { viewModel.dismissConflictCompare() }
                    )
                }

                // 🆕 v1.8.2 (IMPL_09): Nach Enter/Next → ins passende Feld springen
                val titleKeyboardActions = KeyboardActions(
                    onNext = {
                        when (uiState.noteType) {
                            NoteType.TEXT -> {
                                // Text-Notiz: Fokus direkt ins Content-Feld
                                contentFocusRequester.requestFocus()
                            }
                            NoteType.CHECKLIST -> {
                                // Checkliste: Fokus auf erstes Item
                                val firstItemId = checklistItems.firstOrNull()?.id
                                if (firstItemId != null) {
                                    focusNewItemId = firstItemId
                                }
                            }
                        }
                    }
                )
                // Title Input (for both types)
                if (newDesign) {
                    // E1: Titel ohne Rahmen als Überschrift des Blatts. E9: bei offener Tastatur in der Leiste.
                    Column(modifier = Modifier.collapseUp { barProgress.value }) {
                        AnimatedVisibility(
                            visible = showSheetTitle,
                            enter = expandVertically() + fadeIn(),
                            exit = shrinkVertically() + fadeOut()
                        ) {
                            SheetTitleField(
                                title = uiState.title,
                                onTitleChange = { viewModel.updateTitle(it) },
                                keyboardActions = titleKeyboardActions,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(titleFocusRequester)
                                    .onFocusChanged { isTitleFocused = it.isFocused }
                            )
                            // Erst jetzt hängt der FocusRequester am Feld.
                            LaunchedEffect(focusTitleOnShow) {
                                if (focusTitleOnShow) {
                                    titleFocusRequester.requestFocus()
                                    keyboardController?.show()
                                    focusTitleOnShow = false
                                }
                            }
                        }
                        // V2.0-HeyNote: 需求 14——副标题仅保留时间信息（移除“· XX 词语”统计与分隔圆点）
                        NoteMetaLine(
                            editedAt = lastEditedAt,
                            text = uiState.content,
                            mode = noteStatsMode,
                            showStats = false,
                            onCycle = {},
                            checklistCounts = null,
                            modifier = Modifier.padding(
                                horizontal = Dimensions.SpacingSmall,
                                vertical = Dimensions.SpacingXSmall
                            )
                        )
                        Spacer(modifier = Modifier.height(Dimensions.SpacingMediumLarge))
                    }
                } else {
                    OutlinedTextField(
                        value = uiState.title,
                        onValueChange = { viewModel.updateTitle(it) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(titleFocusRequester)
                            .onFocusChanged { isTitleFocused = it.isFocused },
                        label = { Text(stringResource(R.string.title)) },
                        singleLine = true, // 🆕 v1.8.2 (IMPL_09): Enter navigiert statt Newline
                        // 🆕 v1.8.2: Auto-Großschreibung für Wortanfänge im Titel
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Words,
                            imeAction = ImeAction.Next // 🆕 v1.8.2 (IMPL_09): Weiter-Taste
                        ),
                        // 🆕 v1.8.2 (IMPL_09): Nach Enter/Next → ins passende Feld springen
                        keyboardActions = titleKeyboardActions,
                        shape = RoundedCornerShape(16.dp)
                    )

                    Spacer(modifier = Modifier.height(16.dp))
                }

                // Step 3 + V2.0-HeyNote: 编辑器多标签流式展示与管理栏（只读态隐藏编辑/移除按钮，防误触）
                EditorLabelsBar(
                    labels = uiState.labels,
                    isDark = isDark,
                    readOnly = isPreviewMode,
                    onRemoveLabel = { viewModel.removeLabel(it) },
                    onAddClick = { showAddLabelDialog = true },
                    modifier = Modifier.padding(bottom = Dimensions.SpacingMedium)
                )

                when (uiState.noteType) {
                    NoteType.TEXT -> {
                        val linkColor = rememberLinkColor()
                        val codeBackground = MaterialTheme.colorScheme.surfaceVariant
                        val codeColor = MaterialTheme.colorScheme.onSurfaceVariant
                        val markerColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)
                        val fontSizeMultiplier = LocalFontSizeMultiplier.current
                        val (highlightBackground, highlightColor) = rememberHighlightColors()
                        val markdownTransformation = remember(
                            linkColor,
                            codeBackground,
                            codeColor,
                            markerColor,
                            fontSizeMultiplier,
                            highlightBackground,
                            highlightColor
                        ) {
                            MarkdownOutputTransformation(
                                linkColor = linkColor,
                                codeBackground = codeBackground,
                                codeColor = codeColor,
                                markerColor = markerColor,
                                fontSizeMultiplier = fontSizeMultiplier,
                                highlightBackground = highlightBackground,
                                highlightColor = highlightColor
                            )
                        }
                        // 🔧 (#126-Nachgang): Inhalt und Statistik-Pille teilen sich eine Box —
                        // die Pille schwebt darüber, statt eine eigene 48-dp-Zeile zu belegen.
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                        ) {
                            // UI-Beta: Lesen und Bearbeiten stehen an derselben Stelle (E2), der Wechsel blendet über.
                            // Altes Design: snap() = sofortiger Wechsel wie bisher.
                            Crossfade(
                                targetState = isPreviewMode,
                                animationSpec = if (newDesign) tween(MODE_CROSSFADE_MS) else snap(),
                                label = "previewMode"
                            ) { preview ->
                                if (preview) {
                                    // 🆕 v1.9.0 (F07): Markdown rendered preview
                                    val blocks = remember(uiState.content) {
                                        MarkdownEngine.parse(uiState.content)
                                    }
                                    MarkdownPreview(
                                        blocks = blocks,
                                        modifier = Modifier.fillMaxSize(),
                                        scrollState = previewScrollState,
                                        // V2.0-HeyNote: 需求 8——只读浏览模式点击正文不自动切入编辑态，需手动点击顶部铅笔按钮
                                        onTextTap = null,
                                        // 🆕 Bild-Attachments v2: Long-Press-Menü schreibt Größe/Ausrichtung
                                        // zurück in die Markdown-Source. Explizites updateContent ist
                                        // zwingend: die snapshotFlow-Bridge lebt in TextNoteContent (im
                                        // Preview-Mode nicht komponiert), die Preview rendert aus uiState.content.
                                        onImageTokensChange = { image, size, align, altText ->
                                            applyImageTokenRewrite(textFieldState, viewModel, image, size, align, altText)
                                        },
                                        // Ab Android 13 zeigt das System selbst eine Kopier-Bestätigung.
                                        onImageCopied = {
                                            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                                                scope.launch { snackbarHostState.showSnackbar(msgImageCopied) }
                                            }
                                        },
                                        onCodeCopied = {
                                            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                                                scope.launch { snackbarHostState.showSnackbar(msgNoteCopied) }
                                            }
                                        }
                                    )
                                } else {
                                    // Content Input for TEXT notes（含图文原地分段 WYSIWYG 编辑）
                                    TextNoteContent(
                                        textFieldState = textFieldState,
                                        onContentChange = { viewModel.updateContent(it) },
                                        focusRequester = contentFocusRequester,
                                        outputTransformation = markdownTransformation,
                                        // 🆕 v2.12.0: Bilder aus der Zwischenablage
                                        onPasteImages = { uris ->
                                            scope.launch { attachAndInsertImages(viewModel, activeTextFieldState, uris) }
                                        },
                                        onFocusChanged = { isContentFocused = it },
                                        onBeforeCheckboxToggle = { viewModel.recordImmediateUndoCheckpoint() },
                                        onActiveTextFieldStateChange = { activeTextFieldState = it },
                                        onImageTokensChange = { image, size, align, altText ->
                                            applyImageTokenRewrite(textFieldState, viewModel, image, size, align, altText)
                                        },
                                        modifier = Modifier.fillMaxSize(),
                                        tapAnchor = tapAnchor,
                                        onTapAnchorApplied = { tapAnchor = null }
                                    )
                                }
                            }

                            // V2.0-HeyNote: 需求 14——移除词语统计浮窗
                        }

                        // V2.0-HeyNote: 编辑态光标落在网址或 Markdown 链接上时显示一键打开条
                        val uriHandler = LocalUriHandler.current
                        val activeLinkUrl = if (showFormattingBar) {
                            val cursor = activeTextFieldState.selection.min
                            val raw = activeTextFieldState.text.toString()
                            remember(raw, cursor) { findLinkAtOffset(raw, cursor) }
                        } else {
                            null
                        }
                        if (activeLinkUrl != null) {
                            ActiveLinkOpenBar(
                                url = activeLinkUrl,
                                linkColor = linkColor,
                                onOpen = { uriHandler.openUri(activeLinkUrl) },
                                modifier = Modifier.padding(bottom = Dimensions.SpacingXSmall)
                            )
                        }

                        // V2.0-HeyNote: 需求 11——编辑态底部常驻格式工具栏（键盘收起时贴底，弹出时由 imePadding 自动顶起在键盘上方）
                        if (showFormattingBar) {
                            MarkdownToolbar(
                                floating = newDesign,
                                modifier = Modifier.padding(bottom = Dimensions.SpacingSmall),
                                textFieldState = activeTextFieldState,
                                onBeforeAction = { viewModel.recordImmediateUndoCheckpoint() },
                                onImageClick = {
                                    imagePickerLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                },
                                isAttachingImage = isAttachingImage
                            )
                        }
                    }

                    NoteType.CHECKLIST -> {
                        // Checklist Editor
                        ChecklistEditor(
                            items = checklistItems,
                            scope = scope,
                            focusNewItemId = focusNewItemId,
                            currentSortOption = lastChecklistSortOption, // 🔀 v1.8.0
                            scrollTopOnUncheck = viewModel.scrollTopOnUncheck, // 🆕 Issue #112
                            checklistScrollAction = viewModel.checklistScrollAction, // 🆕 v1.9.0 (F14)
                            onTextChange = { id, text -> viewModel.updateChecklistItemText(id, text) },
                            onCheckedChange = { id, checked ->
                                viewModel.updateChecklistItemChecked(id, checked)
                            },
                            onDelete = { id -> viewModel.deleteChecklistItem(id) },
                            onAddNewItemAfter = { id ->
                                val newId = viewModel.addChecklistItemAfter(id)
                                focusNewItemId = newId
                            },
                            onCopyText = { itemId ->
                                // 🆕 v2.2.0
                                val text = checklistItems.find { it.id == itemId }?.text
                                if (!text.isNullOrBlank()) {
                                    scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("", text))) }
                                }
                            },
                            onDuplicate = { itemId ->
                                // 🆕 v2.2.0
                                val newId = viewModel.duplicateChecklistItem(itemId)
                                if (newId != null) {
                                    focusNewItemId = newId
                                }
                            },
                            onCopyToChecklist = { itemId ->
                                // 🆕 v2.2.0
                                copyToChecklistItemId = itemId
                                viewModel.loadOtherChecklists()
                            },
                            onAddToCalendar = { itemId ->
                                viewModel.openChecklistItemInCalendar(itemId)
                            },
                            onAddItemAtEnd = {
                                val newId = viewModel.addChecklistItemAtEnd()
                                focusNewItemId = newId
                            },
                            onMove = { from, to -> viewModel.moveChecklistItem(from, to) },
                            onIndent = { id -> viewModel.indentChecklistItem(id) },
                            onOutdent = { id -> viewModel.outdentChecklistItem(id) },
                            onDragStarted = { id -> viewModel.startChecklistDrag(id) },
                            onDragFinished = { viewModel.onChecklistDragFinished() },
                            onFocusHandled = { focusNewItemId = null },
                            onSortClick = { showChecklistSortDialog = true }, // 🔀 v1.8.0
                            readOnly = isPreviewMode, // 🆕 Issue #156
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                        )
                    }
                }
            }
        }
    }

    // 🔀 v1.8.0: Checklist Sort Dialog
    if (showChecklistSortDialog) {
        ChecklistSortDialog(
            currentOption = lastChecklistSortOption,
            onOptionSelected = { option ->
                viewModel.sortChecklistItems(option)
                showChecklistSortDialog = false
            },
            onDismiss = { showChecklistSortDialog = false }
        )
    }

    // 🆕 v2.5.0: Note color picker sheet
    if (showAddLabelDialog) {
        AddLabelDialog(
            currentLabels = uiState.labels,
            existingLabels = allExistingLabels,
            isDark = isDark,
            onAddLabel = { viewModel.addLabel(it) },
            onToggleExistingLabel = { viewModel.toggleLabel(it) },
            onDismiss = { showAddLabelDialog = false }
        )
    }

    if (showColorPicker) {
        NoteColorPickerSheet(
            currentColor = uiState.color,
            onColorSelected = { hex ->
                viewModel.setColor(hex)
            },
            onDismiss = { showColorPicker = false }
        )
    }

    // V2.0-HeyNote: 需求 9——删除笔记前二次确认对话框
    if (showDeleteConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirmDialog = false },
            title = { Text(stringResource(R.string.editor_delete_confirm_title)) },
            text = { Text(stringResource(R.string.editor_delete_confirm_message)) },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteConfirmDialog = false
                    viewModel.deleteNote()
                }) {
                    Text(
                        text = stringResource(R.string.delete),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirmDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    // V2.0-HeyNote: 需求 9——修改已有笔记后保存或返回退出前的三选一二次确认对话框（保存更改 / 放弃更改 / 继续编辑）
    if (showUnsavedConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showUnsavedConfirmDialog = false },
            title = { Text(stringResource(R.string.editor_unsaved_confirm_title)) },
            text = { Text(stringResource(R.string.editor_unsaved_confirm_message)) },
            confirmButton = {
                TextButton(onClick = {
                    showUnsavedConfirmDialog = false
                    viewModel.saveNote()
                }) {
                    Text(stringResource(R.string.editor_unsaved_save))
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = {
                        showUnsavedConfirmDialog = false
                        viewModel.discardChangesAndExit { onNavigateBack() }
                    }) {
                        Text(
                            text = stringResource(R.string.editor_unsaved_discard),
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    TextButton(onClick = { showUnsavedConfirmDialog = false }) {
                        Text(stringResource(R.string.editor_unsaved_continue))
                    }
                }
            }
        )
    }

    if (showConvertDialog) {
        AlertDialog(
            onDismissRequest = { showConvertDialog = false },
            title = {
                Text(
                    stringResource(
                        if (uiState.noteType == NoteType.CHECKLIST) {
                            R.string.action_convert_to_note
                        } else {
                            R.string.action_convert_to_checklist
                        }
                    )
                )
            },
            text = {
                Text(
                    stringResource(
                        if (uiState.noteType == NoteType.CHECKLIST) {
                            R.string.confirm_convert_to_note
                        } else {
                            R.string.confirm_convert_to_checklist
                        }
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showConvertDialog = false
                    viewModel.convertNoteType()
                }) {
                    Text(stringResource(R.string.action_convert))
                }
            },
            dismissButton = {
                TextButton(onClick = { showConvertDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    // 🆕 v2.2.0: Checklist Target Picker Dialog (Aktion 3)
    otherChecklists?.let { checklists ->
        ChecklistTargetPickerDialog(
            checklists = checklists,
            onSelect = { targetNoteId ->
                copyToChecklistItemId?.let { itemId ->
                    viewModel.copyItemToChecklist(itemId, targetNoteId)
                }
                copyToChecklistItemId = null
            },
            onDismiss = {
                viewModel.dismissChecklistPicker()
                copyToChecklistItemId = null
            }
        )
    }
}

@Composable
private fun ActiveLinkOpenBar(
    url: String,
    linkColor: Color,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onOpen)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.InsertLink,
                contentDescription = null,
                tint = linkColor,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = url,
                style = MaterialTheme.typography.bodySmall,
                color = linkColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = stringResource(R.string.md_link_open_action),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = linkColor
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                    contentDescription = stringResource(R.string.md_link_open_action),
                    tint = linkColor,
                    modifier = Modifier.size(15.dp)
                )
            }
        }
    }
}

/**
 * Step 3: 编辑器横向流式标签管理栏（FlowRow）。
 * 高对比度胶囊样式（深炭底白字 / 暗色模式亮白底深炭字），禁止淡紫背景；
 * 所有横向图文严格 `Alignment.CenterVertically` 并消除字体上下默认留白。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditorLabelsBar(
    labels: List<String>,
    isDark: Boolean,
    readOnly: Boolean = false,
    onRemoveLabel: (String) -> Unit,
    onAddClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (readOnly && labels.isEmpty()) return
    val chipBg = if (isDark) Color(0xFFF1F5F9) else Color(0xFF141C24)
    val chipFg = if (isDark) Color(0xFF0F172A) else Color.White
    val addBg = if (isDark) Color(0xFF1E293B) else Color(0xFFF8FAFC)
    val addFg = if (isDark) Color(0xFFF8FAFC) else Color(0xFF0F172A)
    val addBorder = if (isDark) Color(0xFF64748B) else Color(0xFF475569)
    val labelStyle = MaterialTheme.typography.labelMedium.copy(
        fontWeight = FontWeight.SemiBold,
        platformStyle = PlatformTextStyle(includeFontPadding = false)
    )

    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        labels.forEach { label ->
            Surface(
                shape = CircleShape,
                color = chipBg,
                contentColor = chipFg,
                border = BorderStroke(1.dp, chipBg)
            ) {
                Row(
                    modifier = Modifier.padding(
                        start = 10.dp,
                        end = if (readOnly) 10.dp else 6.dp,
                        top = 5.dp,
                        bottom = 5.dp
                    ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Label,
                        contentDescription = null,
                        tint = chipFg,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = label,
                        style = labelStyle,
                        color = chipFg,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!readOnly) {
                        Box(
                            modifier = Modifier
                                .size(18.dp)
                                .clip(CircleShape)
                                .clickable { onRemoveLabel(label) },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = stringResource(R.string.editor_remove_label_cd, label),
                                tint = chipFg,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }
                }
            }
        }

        if (!readOnly) {
            Surface(
                shape = CircleShape,
                color = addBg,
                contentColor = addFg,
                border = BorderStroke(1.dp, addBorder),
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(onClick = onAddClick)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Add,
                        contentDescription = null,
                        tint = addFg,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = stringResource(R.string.editor_add_label),
                        style = labelStyle,
                        color = addFg,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

/**
 * Step 3: 编辑器添加/管理标签弹窗（支持输入新标签或一键勾选历史已有标签）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddLabelDialog(
    currentLabels: List<String>,
    existingLabels: List<String>,
    isDark: Boolean,
    onAddLabel: (String) -> Unit,
    onToggleExistingLabel: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var inputText by remember { mutableStateOf("") }
    val selectedBg = if (isDark) Color(0xFFF1F5F9) else Color(0xFF141C24)
    val selectedFg = if (isDark) Color(0xFF0F172A) else Color.White
    val unselectedBg = if (isDark) Color(0xFF1E293B) else Color(0xFFF8FAFC)
    val unselectedFg = if (isDark) Color(0xFFE2E8F0) else Color(0xFF1E293B)
    val unselectedBorder = if (isDark) Color(0xFF64748B) else Color(0xFF94A3B8)
    val chipStyle = MaterialTheme.typography.labelMedium.copy(
        fontWeight = FontWeight.SemiBold,
        platformStyle = PlatformTextStyle(includeFontPadding = false)
    )

    val submitInput = {
        val trimmed = inputText.trim()
        if (trimmed.isNotEmpty()) {
            onAddLabel(trimmed)
            inputText = ""
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.editor_label_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    placeholder = { Text(stringResource(R.string.editor_label_input_hint)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submitInput() }),
                    modifier = Modifier.fillMaxWidth()
                )
                if (existingLabels.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.editor_label_existing_section),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        existingLabels.forEach { tag ->
                            val isChecked = currentLabels.any { it.equals(tag, ignoreCase = true) }
                            Surface(
                                shape = CircleShape,
                                color = if (isChecked) selectedBg else unselectedBg,
                                contentColor = if (isChecked) selectedFg else unselectedFg,
                                border = BorderStroke(
                                    width = if (isChecked) 1.5.dp else 1.dp,
                                    color = if (isChecked) selectedBg else unselectedBorder
                                ),
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable { onToggleExistingLabel(tag) }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Label,
                                        contentDescription = null,
                                        tint = if (isChecked) selectedFg else unselectedFg,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = tag,
                                        style = chipStyle,
                                        color = if (isChecked) selectedFg else unselectedFg,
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
                    submitInput()
                    onDismiss()
                }
            ) {
                Text(
                    if (inputText.isNotBlank()) {
                        stringResource(R.string.editor_label_add_action)
                    } else {
                        stringResource(R.string.ok)
                    }
                )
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
