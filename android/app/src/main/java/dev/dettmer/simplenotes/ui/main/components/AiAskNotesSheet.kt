// Version: V2.6.2
package dev.dettmer.simplenotes.ui.main.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material3.TextButton
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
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
import dev.dettmer.simplenotes.rag.RagMemoryItem
import dev.dettmer.simplenotes.rag.RagSavedMessage
import dev.dettmer.simplenotes.rag.RagSavedSession
import dev.dettmer.simplenotes.rag.RagSourceNote
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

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
    // V2.6.0: 展示服务端返回的 web_version（如 Web v1.2.0）
    var serverWebVersion by remember { mutableStateOf<String?>(null) }
    var statusLoading by remember { mutableStateOf(false) }
    var statusError by remember { mutableStateOf<String?>(null) }

    // V2.6.0: 更新索引状态与提示
    var isIndexing by remember { mutableStateOf(false) }
    var indexMessage by remember { mutableStateOf<String?>(null) }
    var indexMessageIsError by remember { mutableStateOf(false) }

    // V2.6.0: 多轮会话、本地历史记录与跨对话长期记忆
    val savedSessions = remember {
        mutableStateListOf<RagSavedSession>().apply { addAll(RagApiClient.loadSessions(context)) }
    }
    var activeSessionId by remember { mutableStateOf(savedSessions.firstOrNull()?.id) }
    var showHistoryPanel by remember { mutableStateOf(false) }
    var showMemoryPanel by remember { mutableStateOf(false) }
    var memoriesLoading by remember { mutableStateOf(false) }
    var memoriesError by remember { mutableStateOf<String?>(null) }
    val memories = remember { mutableStateListOf<RagMemoryItem>() }
    val extractedCounts = remember { mutableMapOf<String, Int>() }

    var inputQuery by remember { mutableStateOf("") }
    var isAsking by remember { mutableStateOf(false) }
    val messages = remember {
        mutableStateListOf<AiChatEntry>().apply {
            savedSessions.firstOrNull()?.messages?.forEachIndexed { idx, m ->
                add(
                    AiChatEntry(
                        id = System.nanoTime() + idx,
                        question = m.question,
                        answer = m.answer,
                        sources = m.sources,
                        encryptedHints = m.encryptedHints
                    )
                )
            }
        }
    }
    val listState = rememberLazyListState()
    val expandedSourceIds = remember { mutableStateListOf<Long>() }
    val isDarkTheme = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val inlineLinkColor = if (isDarkTheme) Color(0xFF03A9F4) else Color(0xFF0062A1)

    fun refreshStatus(url: String = serverUrl, pwd: String = webPassword) {
        if (url.isBlank()) {
            indexedTotal = null
            cloudConfigured = null
            serverWebVersion = null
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
                serverWebVersion = res.webVersion
                if (!res.cloudConfigured) {
                    statusError = "服务端尚未配置云端模型参数"
                }
            } catch (e: Exception) {
                indexedTotal = null
                cloudConfigured = null
                serverWebVersion = null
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

    fun persistCurrentSession() {
        val sid = activeSessionId ?: return
        val completed = messages.filter { !it.isLoading && it.error.isNullOrBlank() && !it.answer.isNullOrBlank() }
            .map {
                RagSavedMessage(
                    question = it.question,
                    answer = it.answer.orEmpty(),
                    sources = it.sources,
                    encryptedHints = it.encryptedHints
                )
            }
        if (completed.isEmpty()) return
        val title = completed.first().question.trim().take(24).ifEmpty { "新对话" }
        val updated = RagSavedSession(
            id = sid,
            title = title,
            updatedAtMs = System.currentTimeMillis(),
            messages = completed
        )
        val existingIdx = savedSessions.indexOfFirst { it.id == sid }
        if (existingIdx >= 0) savedSessions.removeAt(existingIdx)
        savedSessions.add(0, updated)
        RagApiClient.saveSessions(context, savedSessions.toList())
    }

    fun triggerMemoryExtractSilently(sid: String?, turns: List<Pair<String, String>>) {
        if (sid.isNullOrBlank() || turns.isEmpty() || serverUrl.isBlank()) return
        val prevCount = extractedCounts[sid] ?: 0
        if (prevCount >= turns.size) return
        extractedCounts[sid] = turns.size
        scope.launch {
            runCatching {
                RagApiClient.extractMemories(serverUrl, webPassword, turns)
            }.onFailure {
                if (extractedCounts[sid] == turns.size) extractedCounts[sid] = prevCount
            }
        }
    }

    fun loadMemories() {
        if (serverUrl.isBlank()) {
            memoriesError = "请先配置 AI 问笔记服务地址"
            return
        }
        scope.launch {
            memoriesLoading = true
            memoriesError = null
            try {
                val list = RagApiClient.fetchMemories(serverUrl, webPassword)
                memories.clear()
                memories.addAll(list)
            } catch (e: Exception) {
                memoriesError = e.message ?: "加载记忆失败"
            } finally {
                memoriesLoading = false
            }
        }
    }

    fun startNewChat() {
        if (isAsking) return
        val turns = messages.filter { !it.isLoading && it.error.isNullOrBlank() && !it.answer.isNullOrBlank() }
            .map { it.question to it.answer.orEmpty() }
        triggerMemoryExtractSilently(activeSessionId, turns)
        activeSessionId = null
        messages.clear()
        expandedSourceIds.clear()
        showHistoryPanel = false
        showMemoryPanel = false
    }

    fun switchToSession(session: RagSavedSession) {
        if (isAsking) return
        activeSessionId = session.id
        messages.clear()
        expandedSourceIds.clear()
        session.messages.forEachIndexed { idx, m ->
            messages.add(
                AiChatEntry(
                    id = System.nanoTime() + idx,
                    question = m.question,
                    answer = m.answer,
                    sources = m.sources,
                    encryptedHints = m.encryptedHints
                )
            )
        }
        showHistoryPanel = false
    }

    fun triggerIndexUpdate() {
        if (isIndexing) return
        if (serverUrl.isBlank()) {
            showQuickConfig = true
            statusError = "请先配置 AI 问笔记服务地址"
            return
        }
        scope.launch {
            isIndexing = true
            indexMessageIsError = false
            indexMessage = "正在增量更新索引，请稍候…"
            try {
                val stats = RagApiClient.triggerIndex(serverUrl, webPassword)
                val sec = String.format(Locale.US, "%.2f", stats.elapsedMs / 1000.0)
                indexMessage = "索引更新完成：新增/更新 ${stats.indexed} 篇，跳过 ${stats.skipped} 篇，清理 ${stats.deletedRemoved} 篇 · ${sec}s"
                indexMessageIsError = false
                refreshStatus()
            } catch (e: Exception) {
                indexMessage = e.message ?: "更新索引失败"
                indexMessageIsError = true
            } finally {
                isIndexing = false
            }
        }
    }

    fun handleDismiss() {
        val turns = messages.filter { !it.isLoading && it.error.isNullOrBlank() && !it.answer.isNullOrBlank() }
            .map { it.question to it.answer.orEmpty() }
        triggerMemoryExtractSilently(activeSessionId, turns)
        onDismiss()
    }

    fun submitQuestion() {
        val q = inputQuery.trim()
        if (q.isEmpty() || isAsking) return
        if (serverUrl.isBlank()) {
            showQuickConfig = true
            statusError = "请先配置 AI 问笔记服务地址"
            return
        }
        if (activeSessionId == null) {
            activeSessionId = "rag_${UUID.randomUUID().toString().take(8)}"
        }
        val historyPayload = messages
            .filter { !it.isLoading && it.error.isNullOrBlank() && !it.answer.isNullOrBlank() }
            .takeLast(RagApiClient.MAX_HISTORY_TURNS)
            .map { it.question to it.answer.orEmpty() }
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
                    query = q,
                    history = historyPayload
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
                persistCurrentSession()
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

    val versionSuffix = serverWebVersion?.let { " · Web v$it" }.orEmpty()
    val statusText = when {
        statusLoading -> "云端模型 · 连接中…"
        indexedTotal != null -> "云端模型 · 已索引 $indexedTotal 篇$versionSuffix"
        serverUrl.isBlank() -> "云端模型 · 未配置地址"
        else -> "云端模型 · 已索引 -- 篇"
    }

    Dialog(
        onDismissRequest = { handleDismiss() },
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
                        IconButton(onClick = { handleDismiss() }) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "关闭",
                                tint = Color.White
                            )
                        }
                    }

                    // V2.6.0: 紧凑功能工具栏（新对话 / 历史 / 记忆 / 更新索引）
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(palette.cardBg)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            TextButton(
                                onClick = { startNewChat() },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp), tint = palette.primary)
                                Spacer(modifier = Modifier.width(2.dp))
                                Text("新对话", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = palette.primary)
                            }
                            TextButton(
                                onClick = {
                                    val next = !showHistoryPanel
                                    showHistoryPanel = next
                                    if (next) showMemoryPanel = false
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Icon(Icons.Filled.History, contentDescription = null, modifier = Modifier.size(16.dp), tint = if (showHistoryPanel) palette.primary else palette.textSecondary)
                                Spacer(modifier = Modifier.width(2.dp))
                                Text("历史", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (showHistoryPanel) palette.primary else palette.textSecondary)
                            }
                            TextButton(
                                onClick = {
                                    val next = !showMemoryPanel
                                    showMemoryPanel = next
                                    if (next) {
                                        showHistoryPanel = false
                                        loadMemories()
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Icon(Icons.Filled.Psychology, contentDescription = null, modifier = Modifier.size(16.dp), tint = if (showMemoryPanel) palette.primary else palette.textSecondary)
                                Spacer(modifier = Modifier.width(2.dp))
                                Text("记忆", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (showMemoryPanel) palette.primary else palette.textSecondary)
                            }
                        }
                        TextButton(
                            onClick = { triggerIndexUpdate() },
                            enabled = !isIndexing,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            if (isIndexing) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = palette.primary)
                            } else {
                                Icon(Icons.Filled.Sync, contentDescription = null, modifier = Modifier.size(16.dp), tint = palette.primary)
                            }
                            Spacer(modifier = Modifier.width(3.dp))
                            Text(
                                text = if (isIndexing) "索引中…" else "更新索引",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.primary
                            )
                        }
                    }
                    HorizontalDivider(color = palette.border)

                    // 索引结果提示条
                    if (!indexMessage.isNullOrBlank()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(if (indexMessageIsError) palette.errorBg else palette.chipBg)
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = indexMessage!!,
                                color = if (indexMessageIsError) palette.errorText else palette.chipText,
                                fontSize = 12.sp,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(onClick = { indexMessage = null }, modifier = Modifier.size(22.dp)) {
                                Icon(Icons.Filled.Close, contentDescription = "关闭提示", modifier = Modifier.size(14.dp), tint = if (indexMessageIsError) palette.errorText else palette.chipText)
                            }
                        }
                    }

                    // 历史会话面板
                    if (showHistoryPanel) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(palette.cardBg)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("历史对话（${savedSessions.size}）", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = palette.textSecondary)
                                if (savedSessions.isNotEmpty()) {
                                    TextButton(
                                        onClick = {
                                            savedSessions.clear()
                                            RagApiClient.saveSessions(context, emptyList())
                                            activeSessionId = null
                                            messages.clear()
                                        },
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                                    ) {
                                        Text("清空全部", fontSize = 11.sp, color = palette.errorText)
                                    }
                                }
                            }
                            if (savedSessions.isEmpty()) {
                                Text("暂无历史对话记录", fontSize = 12.sp, color = palette.textSecondary, modifier = Modifier.padding(vertical = 4.dp))
                            } else {
                                val fmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }
                                savedSessions.take(8).forEach { sess ->
                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { switchToSession(sess) },
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (sess.id == activeSessionId) palette.chipBg else palette.surface,
                                        border = BorderStroke(1.dp, if (sess.id == activeSessionId) palette.primary else palette.border)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(sess.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Text("${sess.messages.size} 轮 · ${fmt.format(Date(sess.updatedAtMs))}", fontSize = 11.sp, color = palette.textSecondary)
                                            }
                                            IconButton(
                                                onClick = {
                                                    savedSessions.removeAll { it.id == sess.id }
                                                    RagApiClient.saveSessions(context, savedSessions.toList())
                                                    if (activeSessionId == sess.id) {
                                                        activeSessionId = null
                                                        messages.clear()
                                                    }
                                                },
                                                modifier = Modifier.size(28.dp)
                                            ) {
                                                Icon(Icons.Filled.DeleteOutline, contentDescription = "删除会话", modifier = Modifier.size(16.dp), tint = palette.textSecondary)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        HorizontalDivider(color = palette.border)
                    }

                    // 长期记忆面板（与 Web 端 /api/memory 同步）
                    if (showMemoryPanel) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(palette.cardBg)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("长期记忆（${memories.size}）", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = palette.textSecondary)
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    if (messages.any { !it.isLoading && !it.answer.isNullOrBlank() }) {
                                        TextButton(
                                            onClick = {
                                                val turns = messages.filter { !it.isLoading && it.error.isNullOrBlank() && !it.answer.isNullOrBlank() }
                                                    .map { it.question to it.answer.orEmpty() }
                                                scope.launch {
                                                    memoriesLoading = true
                                                    runCatching { RagApiClient.extractMemories(serverUrl, webPassword, turns) }
                                                        .onSuccess { loadMemories() }
                                                        .onFailure {
                                                            memoriesError = it.message ?: "提取记忆失败"
                                                            memoriesLoading = false
                                                        }
                                                }
                                            },
                                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                                        ) {
                                            Text("提炼当前对话", fontSize = 11.sp, color = palette.primary)
                                        }
                                    }
                                    TextButton(
                                        onClick = { loadMemories() },
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                                    ) {
                                        Text("刷新", fontSize = 11.sp, color = palette.primary)
                                    }
                                }
                            }
                            if (memoriesLoading) {
                                Text("记忆加载中…", fontSize = 12.sp, color = palette.textSecondary)
                            } else if (!memoriesError.isNullOrBlank()) {
                                Text(memoriesError!!, fontSize = 12.sp, color = palette.errorText)
                            } else if (memories.isEmpty()) {
                                Text("暂无长期记忆。新对话或关闭弹窗后会自动从对话中提炼。", fontSize = 12.sp, color = palette.textSecondary)
                            } else {
                                memories.take(10).forEach { mem ->
                                    val catLabel = when (mem.category) {
                                        "preference" -> "偏好"
                                        "correction" -> "纠错"
                                        else -> "事实"
                                    }
                                    Surface(
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(8.dp),
                                        color = palette.surface,
                                        border = BorderStroke(1.dp, palette.border)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(catLabel, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = palette.primary)
                                                Text(mem.content, fontSize = 12.5.sp, color = palette.textPrimary)
                                            }
                                            IconButton(
                                                onClick = {
                                                    scope.launch {
                                                        runCatching { RagApiClient.deleteMemory(serverUrl, webPassword, mem.id) }
                                                            .onSuccess { loadMemories() }
                                                    }
                                                },
                                                modifier = Modifier.size(28.dp)
                                            ) {
                                                Icon(Icons.Filled.DeleteOutline, contentDescription = "删除记忆", modifier = Modifier.size(16.dp), tint = palette.textSecondary)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        HorizontalDivider(color = palette.border)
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
                                                // V2.6.0: 解析回答正文中的《笔记标题》并渲染为可点击高亮链接
                                                val answerAnnotated = remember(entry.answer, entry.sources, inlineLinkColor) {
                                                    val raw = entry.answer.orEmpty()
                                                    val refMap = LinkedHashMap<String, RagSourceNote>()
                                                    entry.sources.forEach { s ->
                                                        val cleanT = s.title.replace(Regex("^\\s*null\\s*/\\s*", RegexOption.IGNORE_CASE), "").trim()
                                                        if (cleanT.isNotEmpty()) refMap[cleanT] = s
                                                        val rawT = s.title.trim()
                                                        if (rawT.isNotEmpty() && !refMap.containsKey(rawT)) refMap[rawT] = s
                                                    }
                                                    buildAnnotatedString {
                                                        val regex = Regex("《([^》]+)》")
                                                        var lastIdx = 0
                                                        for (m in regex.findAll(raw)) {
                                                            if (m.range.first > lastIdx) {
                                                                append(raw.substring(lastIdx, m.range.first))
                                                            }
                                                            val inner = m.groupValues[1]
                                                                .replace(Regex("^\\s*null\\s*/\\s*", RegexOption.IGNORE_CASE), "")
                                                                .trim()
                                                            val matched = refMap[inner] ?: refMap[m.groupValues[1].trim()]
                                                            if (matched != null) {
                                                                withLink(
                                                                    LinkAnnotation.Clickable(
                                                                        tag = "note_ref",
                                                                        styles = TextLinkStyles(
                                                                            style = SpanStyle(
                                                                                color = inlineLinkColor,
                                                                                fontWeight = FontWeight.SemiBold,
                                                                                textDecoration = TextDecoration.Underline
                                                                            )
                                                                        ),
                                                                        linkInteractionListener = {
                                                                            onOpenSourceNote(matched)
                                                                        }
                                                                    )
                                                                ) {
                                                                    append(m.value)
                                                                }
                                                            } else {
                                                                append(m.value)
                                                            }
                                                            lastIdx = m.range.last + 1
                                                        }
                                                        if (lastIdx < raw.length) {
                                                            append(raw.substring(lastIdx))
                                                        }
                                                    }
                                                }
                                                SelectionContainer {
                                                    Text(
                                                        text = answerAnnotated,
                                                        color = palette.textPrimary,
                                                        fontSize = 16.sp,
                                                        lineHeight = 24.sp
                                                    )
                                                }

                                                // V2.6.1: 与 Web 端完全一致的垂直单行来源引用列表（每行一条，左标题右文件夹·语义相关度，超过 4 条折叠）
                                                if (entry.sources.isNotEmpty()) {
                                                    val isExpanded = expandedSourceIds.contains(entry.id)
                                                    val visibleSources = if (isExpanded || entry.sources.size <= 4) {
                                                        entry.sources
                                                    } else {
                                                        entry.sources.take(4)
                                                    }
                                                    HorizontalDivider(color = palette.border)
                                                    Text(
                                                        text = "来源引用",
                                                        color = palette.textSecondary,
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.Bold
                                                    )
                                                    Column(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                                    ) {
                                                        visibleSources.forEach { src ->
                                                            val safeFolder = src.folder?.trim()?.takeIf {
                                                                it.isNotEmpty() && it.lowercase() !in setOf("null", "none", "~")
                                                            }
                                                            val safeTitle = src.title.replace(
                                                                Regex("^\\s*null\\s*/\\s*", RegexOption.IGNORE_CASE),
                                                                ""
                                                            ).trim()
                                                            val folderTxt = if (safeFolder != null) "$safeFolder · " else ""
                                                            val scoreLabel = when {
                                                                src.score >= 0.65 -> "高度相关"
                                                                src.score >= 0.48 -> "中度相关"
                                                                else -> "弱相关"
                                                            }
                                                            Surface(
                                                                modifier = Modifier
                                                                    .fillMaxWidth()
                                                                    .clickable { onOpenSourceNote(src) },
                                                                shape = RoundedCornerShape(7.dp),
                                                                color = palette.surface,
                                                                border = BorderStroke(1.dp, palette.border)
                                                            ) {
                                                                Row(
                                                                    modifier = Modifier
                                                                        .fillMaxWidth()
                                                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                                                    verticalAlignment = Alignment.CenterVertically,
                                                                    horizontalArrangement = Arrangement.SpaceBetween
                                                                ) {
                                                                    Row(
                                                                        modifier = Modifier.weight(1f),
                                                                        verticalAlignment = Alignment.CenterVertically,
                                                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                                    ) {
                                                                        Icon(
                                                                            imageVector = Icons.Outlined.Description,
                                                                            contentDescription = null,
                                                                            tint = palette.textSecondary,
                                                                            modifier = Modifier.size(14.dp)
                                                                        )
                                                                        Text(
                                                                            text = safeTitle,
                                                                            color = palette.textPrimary,
                                                                            fontSize = 13.sp,
                                                                            fontWeight = FontWeight.Medium,
                                                                            maxLines = 1,
                                                                            overflow = TextOverflow.Ellipsis
                                                                        )
                                                                    }
                                                                    Spacer(modifier = Modifier.width(8.dp))
                                                                    Text(
                                                                        text = "$folderTxt$scoreLabel",
                                                                        color = palette.textSecondary,
                                                                        fontSize = 12.sp,
                                                                        fontWeight = FontWeight.SemiBold,
                                                                        maxLines = 1
                                                                    )
                                                                }
                                                            }
                                                        }
                                                    }
                                                    if (entry.sources.size > 4) {
                                                        TextButton(
                                                            onClick = {
                                                                if (isExpanded) expandedSourceIds.remove(entry.id)
                                                                else expandedSourceIds.add(entry.id)
                                                            },
                                                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                                                        ) {
                                                            Text(
                                                                text = if (isExpanded) "收起" else "展开全部 (${entry.sources.size})",
                                                                fontSize = 12.sp,
                                                                fontWeight = FontWeight.SemiBold,
                                                                color = inlineLinkColor
                                                            )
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
// Version: V2.6.2
