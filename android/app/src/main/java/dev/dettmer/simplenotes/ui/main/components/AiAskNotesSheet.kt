// Version: v2.6.1
package dev.dettmer.simplenotes.ui.main.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.dettmer.simplenotes.rag.RagApiClient
import dev.dettmer.simplenotes.rag.RagEncryptedHint
import dev.dettmer.simplenotes.rag.RagSourceNote
import kotlinx.coroutines.launch

private data class AiChatEntry(
    val id: Long,
    val question: String,
    val answer: String? = null,
    val sources: List<RagSourceNote> = emptyList(),
    val encryptedHints: List<RagEncryptedHint> = emptyList(),
    val error: String? = null,
    val isLoading: Boolean = false
)

private data class IndustrialPalette(
    val primary: Color,
    val onPrimary: Color,
    val headerBg: Color,
    val surface: Color,
    val cardBg: Color,
    val userBubbleBg: Color,
    val border: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val chipBg: Color,
    val chipText: Color,
    val chipBorder: Color,
    val badgeBg: Color,
    val badgeText: Color,
    val warnBg: Color,
    val warnBorder: Color,
    val warnText: Color,
    val errorBg: Color,
    val errorText: Color
)

@Composable
private fun rememberIndustrialPalette(): IndustrialPalette {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    return remember(isDark) {
        if (isDark) {
            IndustrialPalette(
                primary = Color(0xFF1E88E5),
                onPrimary = Color.White,
                headerBg = Color(0xFF0D253F),
                surface = Color(0xFF0E1117),
                cardBg = Color(0xFF161B22),
                userBubbleBg = Color(0xFF0F3D6E),
                border = Color(0xFF2D3748),
                textPrimary = Color(0xFFF8FAFC),
                textSecondary = Color(0xFFCBD5E1),
                chipBg = Color(0xFF102A43),
                chipText = Color(0xFF90CAF9),
                chipBorder = Color(0xFF1E88E5),
                badgeBg = Color(0xFF0D3B66),
                badgeText = Color(0xFFBBDEFB),
                warnBg = Color(0xFF2A1A0A),
                warnBorder = Color(0xFFF59E0B),
                warnText = Color(0xFFFDE68A),
                errorBg = Color(0xFF3B1219),
                errorText = Color(0xFFFECACA)
            )
        } else {
            IndustrialPalette(
                primary = Color(0xFF00529B),
                onPrimary = Color.White,
                headerBg = Color(0xFF004585),
                surface = Color(0xFFFFFFFF),
                cardBg = Color(0xFFF4F7FB),
                userBubbleBg = Color(0xFF00529B),
                border = Color(0xFFCBD5E1),
                textPrimary = Color(0xFF0F172A),
                textSecondary = Color(0xFF475569),
                chipBg = Color(0xFFE3F0FF),
                chipText = Color(0xFF003D75),
                chipBorder = Color(0xFF00529B),
                badgeBg = Color(0xFFDCEEFF),
                badgeText = Color(0xFF004080),
                warnBg = Color(0xFFFFF7ED),
                warnBorder = Color(0xFFEA580C),
                warnText = Color(0xFF9A3412),
                errorBg = Color(0xFFFEF2F2),
                errorText = Color(0xFFB91C1C)
            )
        }
    }
}

/**
 * v2.6.0: 高对比度工业蓝「AI 问笔记」全宽轻量对话弹窗（纯云端模式）。
 * - 顶部固定展示：`云端模型 · 已索引 X 篇`
 * - 每条回答右上角固定展示高对比度纯文字：`云端`（移除白色背景下看不清的云朵 emoji）
 * - 支持来源笔记标题点击跳转与相关加密笔记提醒
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiAskNotesSheet(
    onDismiss: () -> Unit,
    onOpenSourceNote: (RagSourceNote) -> Unit,
    onOpenServerSettings: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val palette = rememberIndustrialPalette()

    var serverUrl by remember { mutableStateOf(RagApiClient.getSavedBaseUrl(context)) }
    var webPassword by remember { mutableStateOf(RagApiClient.getSavedWebPassword(context)) }

    var showQuickConfig by remember { mutableStateOf(serverUrl.isBlank()) }
    var passwordDraft by remember { mutableStateOf("") } // v2.6.0: 禁止回显已保存密码
    val hasSavedPassword = webPassword.isNotEmpty()

    var indexedTotal by remember { mutableStateOf<Int?>(null) }
    var cloudConfigured by remember { mutableStateOf<Boolean?>(null) }
    var statusLoading by remember { mutableStateOf(false) }
    var statusError by remember { mutableStateOf<String?>(null) }

    var inputQuery by remember { mutableStateOf("") }
    var isAsking by remember { mutableStateOf(false) }
    val messages = remember { mutableStateListOf<AiChatEntry>() }
    val listState = rememberLazyListState()

    fun refreshStatus(url: String = serverUrl, pwd: String = webPassword) {
        if (url.isBlank()) {
            indexedTotal = null
            cloudConfigured = null
            statusError = "请先配置 AI 问笔记服务地址"
            return
        }
        scope.launch {
            statusLoading = true
            statusError = null
            try {
                val res = RagApiClient.fetchStatus(url, pwd)
                indexedTotal = res.indexedTotal
                cloudConfigured = res.cloudConfigured
                if (!res.cloudConfigured) {
                    statusError = "服务端尚未配置云端模型参数"
                }
            } catch (e: Exception) {
                indexedTotal = null
                cloudConfigured = null
                statusError = e.message ?: "无法连接服务"
            } finally {
                statusLoading = false
            }
        }
    }

    LaunchedEffect(Unit) {
        if (serverUrl.isNotBlank()) {
            refreshStatus(serverUrl, webPassword)
        }
    }

    fun submitQuestion() {
        val q = inputQuery.trim()
        if (q.isEmpty() || isAsking) return
        if (serverUrl.isBlank()) {
            showQuickConfig = true
            statusError = "请先配置 AI 问笔记服务地址"
            return
        }
        inputQuery = ""
        val entryId = System.nanoTime()
        messages.add(AiChatEntry(id = entryId, question = q, isLoading = true))
        isAsking = true
        scope.launch {
            listState.animateScrollToItem(messages.lastIndex)
            try {
                val res = RagApiClient.askNotes(
                    baseUrl = serverUrl,
                    webPassword = webPassword,
                    query = q
                )
                val idx = messages.indexOfFirst { it.id == entryId }
                if (idx >= 0) {
                    messages[idx] = messages[idx].copy(
                        answer = res.answer,
                        sources = res.sources,
                        encryptedHints = res.encryptedHints,
                        isLoading = false
                    )
                }
            } catch (e: Exception) {
                val idx = messages.indexOfFirst { it.id == entryId }
                if (idx >= 0) {
                    messages[idx] = messages[idx].copy(
                        error = e.message ?: "请求失败，请稍后重试",
                        isLoading = false
                    )
                }
            } finally {
                isAsking = false
                if (messages.isNotEmpty()) {
                    listState.animateScrollToItem(messages.lastIndex)
                }
            }
        }
    }

    val statusText = when {
        statusLoading -> "云端模型 · 连接中…"
        indexedTotal != null -> "云端模型 · 已索引 $indexedTotal 篇"
        serverUrl.isBlank() -> "云端模型 · 未配置地址"
        else -> "云端模型 · 已索引 -- 篇"
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.55f))
                .imePadding()
                .padding(horizontal = 6.dp, vertical = 18.dp),
            contentAlignment = Alignment.BottomCenter
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.92f),
                shape = RoundedCornerShape(14.dp),
                color = palette.surface,
                border = BorderStroke(1.5.dp, palette.primary),
                shadowElevation = 10.dp
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    // 顶部工业蓝高对比度标题与状态栏
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(palette.headerBg)
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Filled.AutoAwesome,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "AI 问笔记",
                                color = Color.White,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                            Text(
                                text = statusText,
                                color = Color(0xFFDBEAFE),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(onClick = { refreshStatus() }, enabled = !statusLoading) {
                            Icon(
                                imageVector = Icons.Filled.Refresh,
                                contentDescription = "刷新状态",
                                tint = Color.White
                            )
                        }
                        IconButton(onClick = { showQuickConfig = !showQuickConfig }) {
                            Icon(
                                imageVector = Icons.Filled.Settings,
                                contentDescription = "配置服务地址",
                                tint = Color.White
                            )
                        }
                        IconButton(onClick = onDismiss) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "关闭",
                                tint = Color.White
                            )
                        }
                    }

                    // 状态错误提示条（若有）
                    if (!statusError.isNullOrBlank()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(palette.errorBg)
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = statusError!!,
                                color = palette.errorText,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    // 快捷服务地址配置区（未配置时自动展开，或点击齿轮展开）
                    if (showQuickConfig) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(palette.cardBg)
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "AI 问笔记服务地址（例如 https://your-server）",
                                color = palette.textPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                            OutlinedTextField(
                                value = serverUrl,
                                onValueChange = { serverUrl = it },
                                placeholder = { Text("https://your-server", fontSize = 14.sp) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = palette.primary,
                                    unfocusedBorderColor = palette.border,
                                    focusedLabelColor = palette.primary,
                                    cursorColor = palette.primary
                                )
                            )
                            OutlinedTextField(
                                value = passwordDraft,
                                onValueChange = { passwordDraft = it },
                                // v2.6.1: 常驻显示已配置状态，未聚焦也能一眼识别
                                label = {
                                    Text(
                                        text = if (hasSavedPassword && passwordDraft.isEmpty()) {
                                            "Web 访问密码（已配置）"
                                        } else {
                                            "Web 访问密码（可选）"
                                        },
                                        fontSize = 13.sp
                                    )
                                },
                                placeholder = {
                                    Text(
                                        text = if (hasSavedPassword) {
                                            "已配置（••••••••），留空保持不变"
                                        } else {
                                            "请输入访问密码"
                                        },
                                        fontSize = 13.sp
                                    )
                                },
                                supportingText = {
                                    Text(
                                        text = if (hasSavedPassword) {
                                            "已配置（••••••••），留空保持不变"
                                        } else {
                                            "仅在服务端启用了访问密码时需要填写"
                                        },
                                        fontSize = 11.sp
                                    )
                                },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = palette.primary,
                                    unfocusedBorderColor = palette.border,
                                    focusedLabelColor = palette.primary,
                                    cursorColor = palette.primary
                                )
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = {
                                        val normalized = RagApiClient.normalizeBaseUrl(serverUrl)
                                        val nextPassword = if (passwordDraft.isNotEmpty()) passwordDraft else webPassword
                                        serverUrl = normalized
                                        webPassword = nextPassword
                                        passwordDraft = ""
                                        RagApiClient.saveConfig(context, normalized, nextPassword)
                                        showQuickConfig = false
                                        refreshStatus(normalized, nextPassword)
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = palette.primary,
                                        contentColor = palette.onPrimary
                                    ),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("保存并连接", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                }
                                OutlinedButton(
                                    onClick = {
                                        onDismiss()
                                        onOpenServerSettings()
                                    },
                                    border = BorderStroke(1.dp, palette.primary),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.primary)
                                ) {
                                    Text("服务器设置", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                        HorizontalDivider(color = palette.border)
                    }

                    // 对话列表区（全宽大字体）
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (messages.isEmpty()) {
                            item {
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(10.dp),
                                    color = palette.cardBg,
                                    border = BorderStroke(1.dp, palette.border)
                                ) {
                                    Column(
                                        modifier = Modifier.padding(16.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = "直接向你的全部笔记提问",
                                            color = palette.textPrimary,
                                            fontSize = 17.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = "例如：\"我之前记录的服务器部署步骤是什么？\" 或 \"总结一下最近的体检/行程安排\"。回答将附带可点击跳转的来源笔记标题。",
                                            color = palette.textSecondary,
                                            fontSize = 15.sp,
                                            lineHeight = 22.sp
                                        )
                                    }
                                }
                            }
                        }

                        items(messages, key = { it.id }) { entry ->
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                // 用户问题气泡（右对齐工业蓝）
                                Box(
                                    modifier = Modifier.fillMaxWidth(),
                                    contentAlignment = Alignment.CenterEnd
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(12.dp, 12.dp, 2.dp, 12.dp),
                                        color = palette.userBubbleBg
                                    ) {
                                        Text(
                                            text = entry.question,
                                            color = Color.White,
                                            fontSize = 16.sp,
                                            lineHeight = 23.sp,
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                                        )
                                    }
                                }

                                // AI 回答卡片（全宽 + 右上角固定纯文字标识）
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    color = palette.cardBg,
                                    border = BorderStroke(1.dp, palette.border)
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = "笔记回答",
                                                color = palette.primary,
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = palette.badgeBg
                                            ) {
                                                Text(
                                                    text = "云端",
                                                    color = palette.badgeText,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                                )
                                            }
                                        }

                                        when {
                                            entry.isLoading -> {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                                    modifier = Modifier.padding(vertical = 6.dp)
                                                ) {
                                                    CircularProgressIndicator(
                                                        modifier = Modifier.size(20.dp),
                                                        strokeWidth = 2.5.dp,
                                                        color = palette.primary
                                                    )
                                                    Text(
                                                        text = "正在检索笔记并生成回答…",
                                                        color = palette.textSecondary,
                                                        fontSize = 15.sp
                                                    )
                                                }
                                            }

                                            !entry.error.isNullOrBlank() -> {
                                                Text(
                                                    text = entry.error,
                                                    color = palette.errorText,
                                                    fontSize = 15.sp,
                                                    lineHeight = 22.sp
                                                )
                                            }

                                            else -> {
                                                SelectionContainer {
                                                    Text(
                                                        text = entry.answer.orEmpty(),
                                                        color = palette.textPrimary,
                                                        fontSize = 16.sp,
                                                        lineHeight = 24.sp
                                                    )
                                                }

                                                // v2.6.1: 调小「来源引用」标题与标签字号并收紧内边距，突出上方回答正文
                                                if (entry.sources.isNotEmpty()) {
                                                    HorizontalDivider(color = palette.border)
                                                    Text(
                                                        text = "来源引用笔记（点击跳转）",
                                                        color = palette.textSecondary,
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.Medium
                                                    )
                                                    FlowRow(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                                    ) {
                                                        entry.sources.forEach { src ->
                                                            Surface(
                                                                shape = RoundedCornerShape(6.dp),
                                                                color = palette.chipBg,
                                                                border = BorderStroke(1.dp, palette.chipBorder),
                                                                modifier = Modifier.clickable {
                                                                    onOpenSourceNote(src)
                                                                }
                                                            ) {
                                                                Row(
                                                                    modifier = Modifier.padding(
                                                                        horizontal = 8.dp,
                                                                        vertical = 5.dp
                                                                    ),
                                                                    verticalAlignment = Alignment.CenterVertically,
                                                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                                ) {
                                                                    Icon(
                                                                        imageVector = Icons.Outlined.Description,
                                                                        contentDescription = null,
                                                                        tint = palette.chipText,
                                                                        modifier = Modifier.size(13.dp)
                                                                    )
                                                                    Text(
                                                                        text = if (!src.folder.isNullOrBlank()) {
                                                                            "${src.folder} / ${src.title}"
                                                                        } else {
                                                                            src.title
                                                                        },
                                                                        color = palette.chipText,
                                                                        fontSize = 12.sp,
                                                                        fontWeight = FontWeight.Medium,
                                                                        maxLines = 1,
                                                                        overflow = TextOverflow.Ellipsis
                                                                    )
                                                                }
                                                            }
                                                        }
                                                    }
                                                }

                                                // 相关加密笔记提醒（若有）
                                                if (entry.encryptedHints.isNotEmpty()) {
                                                    Surface(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        shape = RoundedCornerShape(8.dp),
                                                        color = palette.warnBg,
                                                        border = BorderStroke(1.dp, palette.warnBorder)
                                                    ) {
                                                        Row(
                                                            modifier = Modifier.padding(10.dp),
                                                            verticalAlignment = Alignment.Top,
                                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                        ) {
                                                            Icon(
                                                                imageVector = Icons.Filled.Lock,
                                                                contentDescription = null,
                                                                tint = palette.warnBorder,
                                                                modifier = Modifier
                                                                    .padding(top = 2.dp)
                                                                    .size(16.dp)
                                                            )
                                                            val titles = entry.encryptedHints.joinToString("、") {
                                                                "《${it.title}》"
                                                            }
                                                            Text(
                                                                text = "检测到相关加密笔记：$titles。因隐私保护未索引正文，请前往私密空间解锁查阅。",
                                                                color = palette.warnText,
                                                                fontSize = 14.sp,
                                                                lineHeight = 20.sp
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = palette.border)

                    // 底部全宽输入与发送栏
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(palette.surface)
                            .padding(horizontal = 10.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = inputQuery,
                            onValueChange = { inputQuery = it },
                            placeholder = {
                                Text(
                                    text = "输入关于笔记的问题…",
                                    fontSize = 16.sp,
                                    color = palette.textSecondary
                                )
                            },
                            textStyle = MaterialTheme.typography.bodyLarge.copy(
                                fontSize = 16.sp,
                                color = palette.textPrimary
                            ),
                            maxLines = 3,
                            enabled = !isAsking,
                            modifier = Modifier.weight(1f),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = { submitQuestion() }),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = palette.primary,
                                unfocusedBorderColor = palette.border,
                                cursorColor = palette.primary
                            )
                        )
                        Button(
                            onClick = { submitQuestion() },
                            enabled = !isAsking && inputQuery.isNotBlank(),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.primary,
                                contentColor = palette.onPrimary,
                                disabledContainerColor = palette.border,
                                disabledContentColor = palette.textSecondary
                            )
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Send,
                                contentDescription = "发送",
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
// Version: v2.6.1
