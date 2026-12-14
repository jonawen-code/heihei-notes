// Version: 1.0.0-heihei
package dev.dettmer.simplenotes.ui.main

import android.app.Application
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import dev.dettmer.simplenotes.R
import dev.dettmer.simplenotes.models.NoteType
import dev.dettmer.simplenotes.security.PrivateSpaceLock
import dev.dettmer.simplenotes.security.PrivateSpaceLockOverlay
import dev.dettmer.simplenotes.security.showPrivateSpacePrompt
import dev.dettmer.simplenotes.ui.editor.EditorShareDispatcher
import dev.dettmer.simplenotes.ui.editor.NoteEditorEvent
import dev.dettmer.simplenotes.ui.editor.NoteEditorScreen
import dev.dettmer.simplenotes.ui.editor.NoteEditorViewModel

/** 平板双栏（>= 600.dp）右侧编辑区当前加载的目标笔记。 */
internal sealed interface TabletDetailTarget {
    val key: String
    val isPrivateContext: Boolean

    data class ExistingNote(
        val noteId: String,
        override val isPrivateContext: Boolean
    ) : TabletDetailTarget {
        override val key: String get() = "existing:$noteId"
    }

    data class NewNote(
        val noteType: NoteType,
        val folderName: String?,
        override val isPrivateContext: Boolean,
        val token: Long
    ) : TabletDetailTarget {
        override val key: String get() = "new:${noteType.name}:${folderName.orEmpty()}:$isPrivateContext:$token"
    }
}

/**
 * 平板双栏右侧编辑面板：为每次选中独立托管 [ViewModelStore]，切换笔记或关闭时自动保存并释放内存，
 * 复用 [NoteEditorScreen]（限制最大阅读宽度 680.dp 居中排版）与完整分享/导出能力。
 */
@Composable
internal fun TabletNoteDetailPane(
    target: TabletDetailTarget,
    onClose: () -> Unit,
    onRefreshMainList: () -> Unit,
    onDeleteRequested: (String) -> Unit,
    onArchiveToggleRequested: (String) -> Unit,
    onPrivateStateChanged: (Boolean) -> Unit = {}
) {
    val context = LocalContext.current
    val application = context.applicationContext as Application
    val activity = context as? FragmentActivity

    key(target.key) {
        val scopedStore = remember(target.key) { ViewModelStore() }
        val editorViewModel = remember(target.key) {
            val handle = SavedStateHandle().apply {
                when (target) {
                    is TabletDetailTarget.ExistingNote -> {
                        this[NoteEditorViewModel.ARG_NOTE_ID] = target.noteId
                    }
                    is TabletDetailTarget.NewNote -> {
                        this[NoteEditorViewModel.ARG_NOTE_TYPE] = target.noteType.name
                        this[NoteEditorViewModel.ARG_FOLDER] = target.folderName
                        this[NoteEditorViewModel.ARG_IS_PRIVATE] = target.isPrivateContext
                    }
                }
            }
            val factory = object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    NoteEditorViewModel(application, handle) as T
            }
            ViewModelProvider(scopedStore, factory)[NoteEditorViewModel::class.java]
        }

        val editorUiState by editorViewModel.uiState.collectAsState()
        val lastEditedAt by editorViewModel.lastEditedAt.collectAsState()
        val privateUnlocked by PrivateSpaceLock.isUnlocked.collectAsState()

        // 将当前右侧详情页是否为私密笔记同步给 MainScreen，统一动态管理 FLAG_SECURE
        LaunchedEffect(editorUiState.isPrivate, target.isPrivateContext) {
            onPrivateStateChanged(editorUiState.isPrivate || target.isPrivateContext)
        }

        // 右侧编辑落盘后同步刷新左侧列表
        LaunchedEffect(lastEditedAt, editorUiState.isFavorite, editorUiState.labels, editorUiState.isPrivate) {
            if (lastEditedAt != null) onRefreshMainList()
        }

        // 分发编辑器宿主事件（分享/导出/删除/归档）
        LaunchedEffect(editorViewModel, activity) {
            editorViewModel.events.collect { event ->
                when (event) {
                    is NoteEditorEvent.NoteDeleteRequested -> {
                        onDeleteRequested(event.noteId)
                        onClose()
                    }
                    is NoteEditorEvent.NoteArchiveToggleRequested -> {
                        onArchiveToggleRequested(event.noteId)
                        onClose()
                    }
                    else -> {
                        if (activity != null) {
                            EditorShareDispatcher.handleShareOrExportEvent(activity, editorViewModel, event)
                        }
                    }
                }
            }
        }

        DisposableEffect(target.key) {
            onDispose {
                onPrivateStateChanged(false)
                editorViewModel.saveOnBack()
                scopedStore.clear()
                onRefreshMainList()
            }
        }

        if (editorUiState.isPrivate && !privateUnlocked) {
            PrivateSpaceLockOverlay(
                onUnlockClick = {
                    if (activity != null) {
                        showPrivateSpacePrompt(
                            activity = activity,
                            onSuccess = {
                                PrivateSpaceLock.unlock()
                                editorViewModel.onPrivateSpaceUnlocked()
                            }
                        )
                    }
                },
                onBackClick = onClose
            )
        } else {
            NoteEditorScreen(
                viewModel = editorViewModel,
                onNavigateBack = {
                    editorViewModel.saveOnBack()
                    onRefreshMainList()
                    onClose()
                },
                isEmbeddedPane = true
            )
        }
    }
}

/** 平板双栏右侧空态占位（高对比度，无淡紫色）。 */
@Composable
internal fun TabletDetailEmptyState(
    inPrivateSpace: Boolean,
    onCreateNote: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val btnContainer = if (isDark) Color(0xFFF1F5F9) else Color(0xFF141C24)
    val btnContent = if (isDark) Color(0xFF0F172A) else Color.White

    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.surface
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = if (inPrivateSpace) Icons.Outlined.Lock else Icons.Outlined.Description,
                    contentDescription = null,
                    tint = if (inPrivateSpace) Color(0xFFFFB300) else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(48.dp)
                )
                Text(
                    text = stringResource(
                        if (inPrivateSpace) R.string.tablet_detail_private_empty_title else R.string.tablet_detail_empty_title
                    ),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = stringResource(R.string.tablet_detail_empty_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = onCreateNote,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = btnContainer,
                        contentColor = btnContent
                    )
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Add,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(text = stringResource(R.string.fab_new_note))
                    }
                }
            }
        }
    }
}
// Version: 1.0.0-heihei
