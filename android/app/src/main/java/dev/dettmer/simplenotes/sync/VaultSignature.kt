// Version: V2.6.8-heynote
package dev.dettmer.simplenotes.sync

import android.content.SharedPreferences
import androidx.core.content.edit
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import dev.dettmer.simplenotes.sync.webdav.WebDavClient
import dev.dettmer.simplenotes.sync.webdav.isWebDavNotFound
import dev.dettmer.simplenotes.utils.Constants
import dev.dettmer.simplenotes.utils.Logger
import java.net.URI
import java.util.UUID

/**
 * V2.6.8-heynote: WebDAV 根目录 `.heynote_vault.json` 签名文件工具。
 *
 * 用于区分「同一仓库的不同访问地址（如局域网 IP / ZeroTier / 反代域名）」与「不同的笔记仓库」，
 * 避免切换地址时误判为更换服务器并触发全量重传。
 */
internal object VaultSignature {
    private const val TAG = "VaultSignature"
    private const val SCHEMA_VERSION = 1
    private val NON_NOTE_JSON_FILES = setOf("folders.json", "deletions.json")
    private val gson = Gson()

    data class VaultMeta(
        @SerializedName("vaultId") val vaultId: String,
        @SerializedName("version") val version: Int = SCHEMA_VERSION,
        @SerializedName("createdAt") val createdAt: Long = System.currentTimeMillis()
    )

    sealed class ProbeResult {
        data class Match(val vaultId: String) : ProbeResult()
        data object MissingEmpty : ProbeResult()
        data object MissingWithNotes : ProbeResult()
        data class Mismatch(val remoteVaultId: String, val localVaultId: String) : ProbeResult()
        data class Error(val message: String, val signatureUrl: String = "") : ProbeResult()
    }

    fun readLocalVaultId(prefs: SharedPreferences): String? =
        prefs.getString(Constants.KEY_VAULT_ID, null)?.takeIf { it.isNotBlank() }

    fun saveLocalVaultId(prefs: SharedPreferences, vaultId: String) {
        prefs.edit { putString(Constants.KEY_VAULT_ID, vaultId) }
    }

    fun generateVaultId(): String = UUID.randomUUID().toString()

    /**
     * 读取远端签名文件。404 返回 `null`；认证失败/超时/5xx 等异常直接向上抛出。
     */
    fun readRemote(webdav: WebDavClient, url: String): VaultMeta? = try {
        webdav.get(url).use { input ->
            val raw = input.bufferedReader(Charsets.UTF_8).readText()
            gson.fromJson(raw, VaultMeta::class.java)
                ?.takeIf { !it.vaultId.isNullOrBlank() }
        }
    } catch (e: Exception) {
        if (e.isWebDavNotFound()) {
            null
        } else {
            throw e
        }
    }

    /**
     * 将签名写入远端 `<base>/.heynote_vault.json`。
     */
    fun writeRemote(webdav: WebDavClient, url: String, vaultId: String): VaultMeta {
        val meta = VaultMeta(
            vaultId = vaultId,
            version = SCHEMA_VERSION,
            createdAt = System.currentTimeMillis()
        )
        val payload = gson.toJson(meta).toByteArray(Charsets.UTF_8)
        webdav.put(url, payload, "application/json")
        Logger.i(TAG, "✍️ Wrote vault signature: $url (vaultId=$vaultId)")
        return meta
    }

    /**
     * 检查远端同步目录（`<syncFolder>/` 或 `<syncFolder>-md/`）是否已存在笔记文件或子目录。
     */
    fun hasExistingNotes(
        webdav: WebDavClient,
        urlBuilder: SyncUrlBuilder,
        serverUrl: String
    ): Boolean {
        val notesUrl = urlBuilder.getNotesUrl(serverUrl)
        val notesEntries = webdav.listOrNull(notesUrl)
        if (notesEntries != null) {
            val notesDirPath = normalizedPath(notesUrl)
            val hasNoteOrSubdir = notesEntries.any { res ->
                val isSelf = res.href.path.trimEnd('/') == notesDirPath
                if (isSelf) return@any false
                res.isDirectory ||
                    (res.name.endsWith(".json", ignoreCase = true) && res.name !in NON_NOTE_JSON_FILES)
            }
            if (hasNoteOrSubdir) return true
        }

        val mdUrl = urlBuilder.getMarkdownUrl(serverUrl)
        val mdEntries = webdav.listOrNull(mdUrl)
        if (mdEntries != null) {
            val mdDirPath = normalizedPath(mdUrl)
            val hasMdOrSubdir = mdEntries.any { res ->
                val isSelf = res.href.path.trimEnd('/') == mdDirPath
                if (isSelf) return@any false
                res.isDirectory || res.name.endsWith(".md", ignoreCase = true)
            }
            if (hasMdOrSubdir) return true
        }

        return false
    }

    /**
     * 4 态探测远端仓库签名。
     */
    fun probe(
        webdav: WebDavClient,
        urlBuilder: SyncUrlBuilder,
        serverUrl: String,
        localVaultId: String?
    ): ProbeResult {
        val signatureUrl = urlBuilder.getVaultSignatureUrl(serverUrl)
        Logger.i(TAG, "🔍 Probing vault signature at: $signatureUrl (localVaultId=${localVaultId ?: "<none>"})")
        return try {
            val remote = readRemote(webdav, signatureUrl)
            when {
                remote != null && !localVaultId.isNullOrBlank() && remote.vaultId == localVaultId -> {
                    Logger.i(TAG, "✅ Vault signature matched: ${remote.vaultId} ($signatureUrl)")
                    ProbeResult.Match(remote.vaultId)
                }
                remote != null -> {
                    Logger.w(
                        TAG,
                        "⚠️ Vault signature mismatch at $signatureUrl: local=${localVaultId ?: "<none>"}, remote=${remote.vaultId}"
                    )
                    ProbeResult.Mismatch(remoteVaultId = remote.vaultId, localVaultId = localVaultId.orEmpty())
                }
                hasExistingNotes(webdav, urlBuilder, serverUrl) -> {
                    Logger.i(TAG, "📦 No vault signature at $signatureUrl, but existing notes detected")
                    ProbeResult.MissingWithNotes
                }
                else -> {
                    Logger.i(TAG, "🆕 No vault signature at $signatureUrl and directory is empty")
                    ProbeResult.MissingEmpty
                }
            }
        } catch (e: Exception) {
            val detail = "${e.javaClass.simpleName}: ${e.message ?: "unknown"}"
            Logger.w(TAG, "⚠️ Vault signature probe failed at $signatureUrl: $detail")
            ProbeResult.Error(message = detail, signatureUrl = signatureUrl)
        }
    }

    private fun normalizedPath(url: String): String = try {
        URI(url).path.trimEnd('/')
    } catch (_: Exception) {
        url.trimEnd('/')
    }
}
// Version: V2.6.8-heynote
