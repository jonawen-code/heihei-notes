// Version: V2.0-HeyNote
package dev.dettmer.simplenotes.ui.main

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect

/**
 * V2.0-HeyNote: 需求 13——彻底移除上游原版首次启动弹出的 v2.5 更新日志 / 欢迎弹窗，
 * 仅保留兼容签名并立即触发 [onDismissed] 以不阻塞任何后续初始化流程。
 */
@Composable
fun UpdateChangelogSheet(
    onViewChangelog: () -> Unit = {},
    onDismissed: () -> Unit = {}
) {
    LaunchedEffect(Unit) {
        onDismissed()
    }
}
// Version: V2.0-HeyNote
