// Version: V2.6.0
package dev.dettmer.simplenotes.rag

import android.content.Context
import androidx.core.content.edit
import dev.dettmer.simplenotes.utils.Constants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URI
import java.util.concurrent.TimeUnit

data class RagStatusResult(
    val cloudConfigured: Boolean,
    val indexedTotal: Int,
    // V2.6.0: 兼容 Web 端 web-v1.2.0 新增的 web_version 字段
    val webVersion: String? = null
)

data class RagSourceNote(
    val title: String,
    val relPath: String,
    val folder: String?,
    val score: Double
)

data class RagEncryptedHint(
    val title: String,
    val relPath: String,
    val folder: String?,
    val score: Double
)

data class RagAskResult(
    val answer: String,
    val sources: List<RagSourceNote>,
    val encryptedHints: List<RagEncryptedHint>
)

data class RagIndexResult(
    val indexed: Int,
    val encryptedIndexed: Int,
    val skipped: Int,
    val deletedRemoved: Int,
    val elapsedMs: Long
)

data class RagMemoryItem(
    val id: Int,
    val category: String,
    val content: String,
    val updatedAt: String
)

data class RagSavedMessage(
    val question: String,
    val answer: String,
    val sources: List<RagSourceNote> = emptyList(),
    val encryptedHints: List<RagEncryptedHint> = emptyList()
)

data class RagSavedSession(
    val id: String,
    val title: String,
    val updatedAtMs: Long,
    val messages: List<RagSavedMessage>
)

class RagApiException(message: String, val httpCode: Int? = null) : IOException(message)

/**
 * v2.6.0: 手机端「AI 问笔记」轻量客户端（纯云端模式）。
 * 仅对接服务端 /api/rag/status、/api/rag/ask 与 /api/auth/login，
 * 不集成任何大模型 SDK，不在 App 端存放 API 密钥，不做任何本地算力探测。
 */
object RagApiClient {
    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    private const val SESSION_COOKIE_PREFIX = "heynote_session="
    private const val KEY_RAG_SESSIONS = "heynote_rag_sessions_v1"
    private const val MAX_RAG_SESSIONS = 30
    const val MAX_HISTORY_TURNS = 8

    private val statusClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .build()
    }

    private val askClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    private val indexClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(180, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    @Volatile
    private var cachedCookieBaseUrl: String = ""

    @Volatile
    private var cachedSessionCookie: String? = null

    fun getSavedBaseUrl(context: Context): String {
        val prefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(Constants.KEY_AI_SERVER_URL, "").orEmpty().trim()
    }

    fun getSavedWebPassword(context: Context): String {
        val prefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(Constants.KEY_AI_WEB_PASSWORD, "").orEmpty()
    }

    fun saveConfig(context: Context, baseUrl: String, webPassword: String) {
        val normalized = normalizeBaseUrl(baseUrl)
        val prefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit {
            putString(Constants.KEY_AI_SERVER_URL, normalized)
            putString(Constants.KEY_AI_WEB_PASSWORD, webPassword)
        }
        clearSessionCookie()
    }

    fun clearSessionCookie() {
        cachedCookieBaseUrl = ""
        cachedSessionCookie = null
    }

    /** 若用户已配置 WebDAV 地址，提取主机名生成 http://<host>:3005 作为输入提示。 */
    fun suggestPlaceholderUrl(context: Context): String {
        val prefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        val webDavUrl = prefs.getString(Constants.KEY_SERVER_URL, "").orEmpty().trim()
        if (webDavUrl.isBlank()) return "http://192.168.x.x:3005"
        return runCatching {
            val host = URI(webDavUrl).host
            if (!host.isNullOrBlank()) "http://$host:3005" else "http://192.168.x.x:3005"
        }.getOrDefault("http://192.168.x.x:3005")
    }

    fun normalizeBaseUrl(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isEmpty()) return ""
        return if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "http://$trimmed"
        }
    }

    suspend fun fetchStatus(baseUrl: String, webPassword: String): RagStatusResult =
        withContext(Dispatchers.IO) {
            val normalized = normalizeBaseUrl(baseUrl)
            if (normalized.isEmpty()) {
                throw RagApiException("请先配置 AI 问笔记服务地址")
            }
            val bodyStr = executeWithAuthRetry(
                client = statusClient,
                baseUrl = normalized,
                path = "/api/rag/status",
                jsonPayload = null,
                webPassword = webPassword
            )
            val json = parseJsonObject(bodyStr)
            val webVer = json.optString("web_version", "").trim().ifEmpty { null }
            RagStatusResult(
                cloudConfigured = json.optBoolean("cloud_configured", false),
                indexedTotal = json.optInt("indexed_total", 0),
                webVersion = webVer
            )
        }

    suspend fun askNotes(
        baseUrl: String,
        webPassword: String,
        query: String,
        topK: Int = 10,
        history: List<Pair<String, String>> = emptyList()
    ): RagAskResult = withContext(Dispatchers.IO) {
        val normalized = normalizeBaseUrl(baseUrl)
        if (normalized.isEmpty()) {
            throw RagApiException("请先配置 AI 问笔记服务地址")
        }
        val cleanQuery = query.trim()
        if (cleanQuery.isEmpty()) {
            throw RagApiException("请输入问题内容")
        }
        val historyArr = JSONArray()
        history.takeLast(MAX_HISTORY_TURNS).forEach { (q, a) ->
            if (q.isNotBlank() && a.isNotBlank()) {
                historyArr.put(
                    JSONObject().apply {
                        put("question", q)
                        put("answer", a)
                    }
                )
            }
        }
        val payload = JSONObject().apply {
            put("query", cleanQuery)
            put("top_k", topK)
            if (historyArr.length() > 0) put("history", historyArr)
        }.toString()

        val bodyStr = executeWithAuthRetry(
            client = askClient,
            baseUrl = normalized,
            path = "/api/rag/ask",
            jsonPayload = payload,
            webPassword = webPassword
        )
        val json = parseJsonObject(bodyStr)
        val answer = json.optString("answer", "").ifBlank { "未返回回答内容。" }
        val sources = parseSources(json.optJSONArray("sources"))
        val encryptedHints = parseEncryptedHints(json.optJSONArray("encrypted_hints"))
        RagAskResult(
            answer = answer,
            sources = sources,
            encryptedHints = encryptedHints
        )
    }

    suspend fun triggerIndex(baseUrl: String, webPassword: String): RagIndexResult =
        withContext(Dispatchers.IO) {
            val normalized = normalizeBaseUrl(baseUrl)
            if (normalized.isEmpty()) {
                throw RagApiException("请先配置 AI 问笔记服务地址")
            }
            val bodyStr = executeWithAuthRetry(
                client = indexClient,
                baseUrl = normalized,
                path = "/api/rag/index",
                jsonPayload = "{}",
                webPassword = webPassword
            )
            val json = parseJsonObject(bodyStr)
            RagIndexResult(
                indexed = json.optInt("indexed", 0),
                encryptedIndexed = json.optInt("encrypted_indexed", 0),
                skipped = json.optInt("skipped", 0),
                deletedRemoved = json.optInt("deleted_removed", 0),
                elapsedMs = json.optLong("elapsed_ms", 0L)
            )
        }

    suspend fun fetchMemories(baseUrl: String, webPassword: String): List<RagMemoryItem> =
        withContext(Dispatchers.IO) {
            val normalized = normalizeBaseUrl(baseUrl)
            if (normalized.isEmpty()) {
                throw RagApiException("请先配置 AI 问笔记服务地址")
            }
            val bodyStr = executeWithAuthRetry(
                client = statusClient,
                baseUrl = normalized,
                path = "/api/memory",
                jsonPayload = null,
                webPassword = webPassword
            )
            val json = parseJsonObject(bodyStr)
            val arr = json.optJSONArray("memories") ?: return@withContext emptyList()
            val list = ArrayList<RagMemoryItem>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                list.add(
                    RagMemoryItem(
                        id = obj.optInt("id", 0),
                        category = obj.optString("category", "fact").ifBlank { "fact" },
                        content = obj.optString("content", ""),
                        updatedAt = obj.optString("updated_at", "")
                    )
                )
            }
            list
        }

    suspend fun deleteMemory(baseUrl: String, webPassword: String, memoryId: Int): Boolean =
        withContext(Dispatchers.IO) {
            val normalized = normalizeBaseUrl(baseUrl)
            if (normalized.isEmpty()) return@withContext false
            executeDeleteWithAuthRetry(
                client = statusClient,
                baseUrl = normalized,
                path = "/api/memory/$memoryId",
                webPassword = webPassword
            )
            true
        }

    suspend fun extractMemories(
        baseUrl: String,
        webPassword: String,
        history: List<Pair<String, String>>
    ): Int = withContext(Dispatchers.IO) {
        val normalized = normalizeBaseUrl(baseUrl)
        if (normalized.isEmpty() || history.isEmpty()) return@withContext 0
        val arr = JSONArray()
        history.takeLast(MAX_HISTORY_TURNS).forEach { (q, a) ->
            if (q.isNotBlank() && a.isNotBlank()) {
                arr.put(
                    JSONObject().apply {
                        put("question", q)
                        put("answer", a)
                    }
                )
            }
        }
        if (arr.length() == 0) return@withContext 0
        val payload = JSONObject().put("history", arr).toString()
        val bodyStr = executeWithAuthRetry(
            client = askClient,
            baseUrl = normalized,
            path = "/api/memory/extract",
            jsonPayload = payload,
            webPassword = webPassword
        )
        val json = parseJsonObject(bodyStr)
        val added = json.optJSONArray("added")?.length() ?: 0
        val updated = json.optJSONArray("updated")?.length() ?: 0
        added + updated
    }

    fun loadSessions(context: Context): List<RagSavedSession> {
        val prefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_RAG_SESSIONS, null).orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val list = ArrayList<RagSavedSession>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id", "").ifBlank { continue }
                val title = obj.optString("title", "新对话")
                val updatedAtMs = obj.optLong("updatedAtMs", 0L)
                val msgsArr = obj.optJSONArray("messages") ?: JSONArray()
                val msgs = ArrayList<RagSavedMessage>(msgsArr.length())
                for (j in 0 until msgsArr.length()) {
                    val m = msgsArr.optJSONObject(j) ?: continue
                    val q = m.optString("q", "")
                    val a = m.optString("a", "")
                    if (q.isBlank() || a.isBlank()) continue
                    msgs.add(
                        RagSavedMessage(
                            question = q,
                            answer = a,
                            sources = parseSources(m.optJSONArray("sources")),
                            encryptedHints = parseEncryptedHints(m.optJSONArray("encrypted_hints"))
                        )
                    )
                }
                list.add(RagSavedSession(id, title, updatedAtMs, msgs))
            }
            list.sortedByDescending { it.updatedAtMs }
        }.getOrDefault(emptyList())
    }

    fun saveSessions(context: Context, sessions: List<RagSavedSession>) {
        val trimmed = sessions.sortedByDescending { it.updatedAtMs }.take(MAX_RAG_SESSIONS)
        val arr = JSONArray()
        trimmed.forEach { s ->
            val msgsArr = JSONArray()
            s.messages.forEach { m ->
                val srcArr = JSONArray()
                m.sources.forEach { src ->
                    srcArr.put(
                        JSONObject().apply {
                            put("title", src.title)
                            put("rel_path", src.relPath)
                            if (src.folder != null) put("folder", src.folder)
                            put("score", src.score)
                        }
                    )
                }
                val encArr = JSONArray()
                m.encryptedHints.forEach { h ->
                    encArr.put(
                        JSONObject().apply {
                            put("title", h.title)
                            put("rel_path", h.relPath)
                            if (h.folder != null) put("folder", h.folder)
                            put("score", h.score)
                        }
                    )
                }
                msgsArr.put(
                    JSONObject().apply {
                        put("q", m.question)
                        put("a", m.answer)
                        put("sources", srcArr)
                        put("encrypted_hints", encArr)
                    }
                )
            }
            arr.put(
                JSONObject().apply {
                    put("id", s.id)
                    put("title", s.title)
                    put("updatedAtMs", s.updatedAtMs)
                    put("messages", msgsArr)
                }
            )
        }
        val prefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit { putString(KEY_RAG_SESSIONS, arr.toString()) }
    }

    private fun executeWithAuthRetry(
        client: OkHttpClient,
        baseUrl: String,
        path: String,
        jsonPayload: String?,
        webPassword: String
    ): String {
        val firstResponse = executeRaw(client, baseUrl, path, jsonPayload)
        if (firstResponse.first == 401) {
            if (webPassword.isBlank()) {
                throw RagApiException("服务端已开启密码保护，请填写 Web 访问密码", 401)
            }
            loginAndCacheCookie(baseUrl, webPassword)
            val retryResponse = executeRaw(client, baseUrl, path, jsonPayload)
            if (retryResponse.first !in 200..299) {
                throw buildHttpError(retryResponse.first, retryResponse.second)
            }
            return retryResponse.second
        }
        if (firstResponse.first !in 200..299) {
            throw buildHttpError(firstResponse.first, firstResponse.second)
        }
        return firstResponse.second
    }

    private fun executeDeleteWithAuthRetry(
        client: OkHttpClient,
        baseUrl: String,
        path: String,
        webPassword: String
    ): String {
        val first = executeRaw(client, baseUrl, path, jsonPayload = null, method = "DELETE")
        if (first.first == 401) {
            if (webPassword.isBlank()) {
                throw RagApiException("服务端已开启密码保护，请填写 Web 访问密码", 401)
            }
            loginAndCacheCookie(baseUrl, webPassword)
            val retry = executeRaw(client, baseUrl, path, jsonPayload = null, method = "DELETE")
            if (retry.first !in 200..299) {
                throw buildHttpError(retry.first, retry.second)
            }
            return retry.second
        }
        if (first.first !in 200..299) {
            throw buildHttpError(first.first, first.second)
        }
        return first.second
    }

    private fun executeRaw(
        client: OkHttpClient,
        baseUrl: String,
        path: String,
        jsonPayload: String?,
        method: String? = null
    ): Pair<Int, String> {
        val builder = Request.Builder().url(baseUrl + path)
        if (cachedCookieBaseUrl == baseUrl && !cachedSessionCookie.isNullOrBlank()) {
            builder.header("Cookie", cachedSessionCookie!!)
        }
        when {
            method == "DELETE" -> builder.delete()
            jsonPayload != null -> builder.post(jsonPayload.toRequestBody(JSON_MEDIA_TYPE))
            else -> builder.get()
        }
        try {
            client.newCall(builder.build()).execute().use { response ->
                val text = response.body?.string().orEmpty()
                return response.code to text
            }
        } catch (e: RagApiException) {
            throw e
        } catch (e: Exception) {
            throw RagApiException("无法连接 AI 服务，请检查网络或服务地址（${e.localizedMessage ?: "连接失败"}）")
        }
    }

    private fun loginAndCacheCookie(baseUrl: String, webPassword: String) {
        val payload = JSONObject().put("password", webPassword).toString()
        val request = Request.Builder()
            .url("$baseUrl/api/auth/login")
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        try {
            statusClient.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (response.code == 401) {
                    clearSessionCookie()
                    throw RagApiException("Web 访问密码错误，请在设置中核对", 401)
                }
                if (!response.isSuccessful) {
                    throw buildHttpError(response.code, body)
                }
                val sessionCookie = response.headers("Set-Cookie")
                    .mapNotNull { header ->
                        header.split(';').firstOrNull()?.trim()
                    }
                    .firstOrNull { it.startsWith(SESSION_COOKIE_PREFIX) }
                if (!sessionCookie.isNullOrBlank()) {
                    cachedCookieBaseUrl = baseUrl
                    cachedSessionCookie = sessionCookie
                }
            }
        } catch (e: RagApiException) {
            throw e
        } catch (e: Exception) {
            throw RagApiException("登录验证失败：${e.localizedMessage ?: "网络异常"}")
        }
    }

    private fun buildHttpError(code: Int, body: String): RagApiException {
        val detail = runCatching { JSONObject(body).optString("detail", "") }.getOrDefault("")
        val message = when {
            code == 401 -> "登录已过期或 Web 访问密码错误"
            detail.isNotBlank() -> sanitizeErrorMessage(detail)
            else -> "请求失败（HTTP $code）"
        }
        return RagApiException(message, code)
    }

    private fun sanitizeErrorMessage(raw: String): String {
        // V2.6.0: 直接透传后端返回的可读 JSON detail（含 503 硅基流动/配置提示），仅在纯 Ollama 离线时附带友好引导
        val lower = raw.lowercase()
        return if (lower.contains("ollama") && !raw.contains("硅基流动") && !raw.contains("SILICONFLOW")) {
            "云端模型服务暂不可用，请检查服务端配置（$raw）"
        } else {
            raw
        }
    }

    private fun parseJsonObject(body: String): JSONObject {
        return try {
            JSONObject(body)
        } catch (e: Exception) {
            throw RagApiException("服务端返回格式异常，请检查 AI 问笔记服务地址")
        }
    }

    private fun cleanFolder(raw: String): String? {
        val trimmed = raw.trim()
        return if (trimmed.isEmpty() || trimmed.lowercase() in setOf("null", "none", "~")) null else trimmed
    }

    private fun parseSources(array: JSONArray?): List<RagSourceNote> {
        if (array == null) return emptyList()
        val seenKeys = LinkedHashSet<String>()
        val result = ArrayList<RagSourceNote>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val title = obj.optString("title", "").trim()
            val relPath = obj.optString("rel_path", "").trim()
            if (title.isEmpty() && relPath.isEmpty()) continue
            val folder = cleanFolder(obj.optString("folder", ""))
            val dedupKey = "${folder.orEmpty()}|${title.ifEmpty { relPath }}"
            if (!seenKeys.add(dedupKey)) continue
            result.add(
                RagSourceNote(
                    title = title.ifEmpty { relPath.substringAfterLast('/').removeSuffix(".md") },
                    relPath = relPath,
                    folder = folder,
                    score = obj.optDouble("score", 0.0)
                )
            )
        }
        return result
    }

    private fun parseEncryptedHints(array: JSONArray?): List<RagEncryptedHint> {
        if (array == null) return emptyList()
        val seenKeys = LinkedHashSet<String>()
        val result = ArrayList<RagEncryptedHint>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val title = obj.optString("title", "").trim()
            val relPath = obj.optString("rel_path", "").trim()
            if (title.isEmpty() && relPath.isEmpty()) continue
            val folder = cleanFolder(obj.optString("folder", ""))
            val dedupKey = "${folder.orEmpty()}|${title.ifEmpty { relPath }}"
            if (!seenKeys.add(dedupKey)) continue
            result.add(
                RagEncryptedHint(
                    title = title.ifEmpty { relPath.substringAfterLast('/').removeSuffix(".md") },
                    relPath = relPath,
                    folder = folder,
                    score = obj.optDouble("score", 0.0)
                )
            )
        }
        return result
    }
}
// Version: V2.6.0
