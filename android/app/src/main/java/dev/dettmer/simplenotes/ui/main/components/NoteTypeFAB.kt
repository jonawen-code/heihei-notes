// Version: 1.1.0-heynote
package dev.dettmer.simplenotes.ui.main.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.dettmer.simplenotes.R
import dev.dettmer.simplenotes.models.NoteType

/**
 * v1.1.0-heynote: 首页右下角悬浮 `+` 按钮（FAB）改为一键直达新建空白文本笔记，不再弹出二级菜单；
 * 原多项目创建菜单（新建文件夹、新建清单/待办等）已迁至顶部工具栏 `+` 按钮。
 */
@Composable
fun NoteTypeFAB(
    modifier: Modifier = Modifier,
    @Suppress("UNUSED_PARAMETER") showCreateFolder: Boolean = false,
    onCreateNote: (NoteType) -> Unit,
    @Suppress("UNUSED_PARAMETER") onCreateFolder: () -> Unit = {}
) {
    Box(modifier = modifier.fillMaxSize()) {
        FloatingActionButton(
            onClick = { onCreateNote(NoteType.TEXT) },
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            elevation = FloatingActionButtonDefaults.elevation(
                defaultElevation = 8.dp,
                pressedElevation = 12.dp,
                hoveredElevation = 10.dp,
                focusedElevation = 10.dp
            ),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(bottom = 16.dp, end = 16.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Add,
                contentDescription = stringResource(R.string.fab_new_note)
            )
        }
    }
}
// Version: 1.1.0-heynote
