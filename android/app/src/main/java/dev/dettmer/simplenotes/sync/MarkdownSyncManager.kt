// Version: V2.6.8-heynote
package dev.dettmer.simplenotes.sync

import android.content.SharedPreferences
import androidx.core.content.edit
import dev.dettmer.simplenotes.models.ChecklistNesting
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.NoteType
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.models.holdsLocalEdit
import dev.dettmer.simplenotes.security.PrivateNoteCipher
import dev.dettmer.simplenotes.storage.NotesStorage
import dev.dettmer.simplenotes.sync.webdav.WebDavClient
import dev.dettmer.simplenotes.sync.webdav.WebDavException
import dev.dettmer.simplenotes.sync.webdav.WebDavResource
import dev.dettmer.simplenotes.sync.webdav.etagsMatch
import dev.dettmer.simplenotes.sync.webdav.isWebDavNotFound
import dev.dettmer.simplenotes.sync.webdav.listTreeOrNull
import dev.dettmer.simplenotes.utils.ActivityLog
import dev.dettmer.simplenotes.utils.Constants
import dev.dettmer.simplenotes.utils.Logger
import java.security.MessageDigest
import java.util.Collections
import java.util.Date
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * 🆕 v2.0.0: Extrahiert Markdown-Export/-Import-Logik aus WebDavSyncService.
 * Verantwortlich für alle Operationen mit notes-md/ auf dem WebDAV-Server.
 */
// Abbau: TECH_DEBT_ROADMAP.md §4 (Bestand, keinem Refactoring-Slice zugeordnet)
@Suppress("TooManyFunctions", "LongParameterList", "LargeClass")
internal class MarkdownSyncManager(
    private val prefs: SharedPreferences,
    private val storage: NotesStorage,
    private val eTagCache: ETagCache,
    private val urlBuilder: SyncUrlBuilder,
    private val connectionManager: ConnectionManager,
    private val timestampManager: SyncTimestampManager,
    private val ioDispatcher: CoroutineDispatcher,
    private val folderStore: dev.dettmer.simplenotes.storage.FolderStore
) {
    companion object {
        private const val TAG = "MarkdownSyncManager"
        private const val MAX_FILENAME_LENGTH = 200
        private const val ETAG_PREVIEW_LENGTH = 8
        private const val CONTENT_PREVIEW_LENGTH = 50
        private const val SHORT_ID_LENGTH = 8

        /** 404 = Parent fehlt, 409 = Conflict (Parent-Collection existiert nicht). */
        private val MISSING_DIR_STATUS_CODES = setOf(404, 409)

        /** V2.4.1-heynote: 兼容标准 UUID 与带引号/非十六进制历史迁移 ID（如 `id: "miui_443"`）。 */
        private val FRONTMATTER_ID = Regex("""\A---\s*\n(?:.*?\n)?id:\s*["']?([^"'\r\n]+)["']?""", RegexOption.DOT_MATCHES_ALL)
        private val FRONTMATTER_OPEN = Regex("""\A---(\r?\n)""")

        /** V2.3.0-heynote: 跨设备并发冲突时间窗口（60 秒 = 60,000 ms）。 */
        internal const val CROSS_DEVICE_CONFLICT_WINDOW_MS = 60_000L

        /**
         * V2.3.0-heynote: 仅当最后修改设备标识不同（跨设备）且修改时间差 <= 60 秒时，
         * 才判定为并发冲突并弹窗询问；否则一律按最新时间戳（LWW）自动覆盖。
         */
        internal fun isCrossDeviceConcurrentConflict(
            localDeviceId: String,
            remoteDeviceId: String,
            localUpdatedAtMs: Long,
            remoteUpdatedAtMs: Long
        ): Boolean {
            val localDev = localDeviceId.trim()
            val remoteDev = remoteDeviceId.trim()
            val isDifferentDevice = localDev.isNotEmpty() &&
                remoteDev.isNotEmpty() &&
                !localDev.equals(remoteDev, ignoreCase = true)
            val timeDiffMs = kotlin.math.abs(localUpdatedAtMs - remoteUpdatedAtMs)
            return isDifferentDevice && timeDiffMs <= CROSS_DEVICE_CONFLICT_WINDOW_MS
        }

        /** V2.3.0-heynote: 检查 YAML Frontmatter 中是否包含 `deleted: true`。 */
        internal fun isFrontmatterDeleted(content: String): Boolean {
            val open = FRONTMATTER_OPEN.find(content) ?: return false
            val yaml = content.substring(open.range.last + 1).substringBefore("\n---")
            for (line in yaml.lineSequence()) {
                val colon = line.indexOf(':')
                if (colon <= 0) continue
                val key = line.substring(0, colon).trim()
                if (key == "deleted") {
                    val value = line.substring(colon + 1).trim().removeSurrounding("\"").removeSurrounding("'")
                    return value.equals("true", ignoreCase = true)
                }
            }
            return false
        }

        /** V2.3.0-heynote: 读取 YAML Frontmatter 中的 `deleted_at` ISO-8601 时间戳（毫秒，兼容 API 24+）。 */
        internal fun frontmatterDeletedAt(content: String): Long? {
            val open = FRONTMATTER_OPEN.find(content) ?: return null
            val yaml = content.substring(open.range.last + 1).substringBefore("\n---")
            for (line in yaml.lineSequence()) {
                val colon = line.indexOf(':')
                if (colon <= 0) continue
                val key = line.substring(0, colon).trim()
                if (key == "deleted_at") {
                    val raw = line.substring(colon + 1).trim().removeSurrounding("\"").removeSurrounding("'")
                    if (raw.isEmpty()) return null
                    val patterns = listOf(
                        "yyyy-MM-dd'T'HH:mm:ss'Z'",
                        "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
                        "yyyy-MM-dd'T'HH:mm:ssXXX",
                        "yyyy-MM-dd'T'HH:mm:ss.SSSXXX"
                    )
                    for (pattern in patterns) {
                        try {
                            val sdf = java.text.SimpleDateFormat(pattern, java.util.Locale.US)
                            if (pattern.endsWith("'Z'")) {
                                sdf.timeZone = java.util.TimeZone.getTimeZone("UTC")
                            }
                            sdf.parse(raw)?.time?.let { return it }
                        } catch (_: Exception) {
                            // try next pattern
                        }
                    }
                    return null
                }
            }
            return null
        }
    }

    /**
     * 🆕 v2.14.0: URLs der in diesem Sync-Zyklus selbst exportierten MD-Dateien. [importAll]
     * überspringt sie, bevor es sie herunterlädt — bisher wurde die Datei erst geladen und dann
     * anhand der ID aus dem YAML-Header verworfen.
     *
     * Synchronized, weil [exportSingle] aus parallelen Upload-Coroutinen läuft.
     */
    private val exportedThisCycle = Collections.synchronizedSet(mutableSetOf<String>())

    /** Setzt [exportedThisCycle] zurück. Ohne diesen Reset wüchse das Set über Syncs hinweg. */
    fun beginSyncCycle() = exportedThisCycle.clear()

    // ─────────────────────────────────────────────────────────────
    // Export
    // ─────────────────────────────────────────────────────────────

    /**
     * Exportiert einzelne Note als Markdown.
     *
     * 🔧 v1.9.0 (Opt 1): markdownDirExists-Parameter eliminiert redundanten exists()-Call
     * 🔧 v1.9.0 (Opt 6): MD-Content-Hash-Cache für Skip bei unverändertem Inhalt
     */
    fun exportSingle(
        webdav: WebDavClient,
        serverUrl: String,
        note: Note,
        markdownDirExists: Boolean = true,
        forceExport: Boolean = false,
        skipIfExistsOnServer: Boolean = false,
        saveCopyOnConflict: Boolean = false
    ) {
        // 🆕 v2.7.0 (Folders): Basis-md-Ordner sicherstellen, danach ggf. das Subdir der Notiz.
        val mdRootUrl = urlBuilder.getMarkdownUrl(serverUrl)
        if (!markdownDirExists) {
            if (!webdav.exists(mdRootUrl)) {
                webdav.createDirectory(mdRootUrl)
                Logger.d(TAG, "📁 Created notes-md/ directory")
            }
        }
        val mdUrl = urlBuilder.getMarkdownFolderUrl(serverUrl, note.folderName)
        if (note.folderName != null) {
            try {
                webdav.createDirectory(mdUrl)
            } catch (e: Exception) {
                Logger.w(TAG, "createDirectory($mdUrl) failed (continuing): ${e.message}")
            }
        }

        val baseFilename = sanitizeFilename(note.title)
        // V2.6.8-heynote: 统一采用方案 A 命名「标题__<id前8位>.md」，彻底避免同标题笔记互相覆盖
        val schemeAName = schemeAFilename(note.title, note.id)
        val noteUrlBySchemeA = "${mdUrl.trimEnd('/')}/$schemeAName.md"

        // 🆕 v1.9.0 (Opt 6): MD-Content-Hash berechnen und mit Cache vergleichen
        // 私密笔记写入 .md 镜像前强制确保正文已加密（ENC_V1:），严禁明文同步至 NAS
        val noteToExport = if (note.isPrivate) PrivateNoteCipher.encryptNote(note) else note
        val mdContentStr = rewriteAssetLinksForMdMirror(noteToExport.toMarkdown(), noteToExport.folderName)
        val mdContentBytes = mdContentStr.toByteArray()
        val mdHash = MessageDigest.getInstance("SHA-256")
            .digest(mdContentBytes)
            .joinToString("") { "%02x".format(it) }
        val cachedMdHash = prefs.getString("content_hash_md_${note.id}", null)
        val cachedMdETag = eTagCache.getMdETag(note.id)

        if (!forceExport && !saveCopyOnConflict && mdHash == cachedMdHash && cachedMdETag != null) {
            Logger.d(TAG, "   ⏭️ MD skip: ${note.title} (content unchanged)")
            return
        }

        val noteUrl = resolveExportUrl(webdav, note, mdUrl, baseFilename, noteUrlBySchemeA)
        if (saveCopyOnConflict) {
            val remoteExists = try {
                webdav.exists(noteUrl)
            } catch (_: Exception) {
                false
            }
            if (remoteExists) {
                val remoteBytes = try {
                    webdav.get(noteUrl).use { it.readBytes() }
                } catch (_: Exception) {
                    null
                }
                val remoteSame = remoteBytes != null && remoteBytes.contentEquals(mdContentBytes)
                if (remoteSame) {
                    Logger.d(TAG, "   ⏭️ MD upload-only (save copy): identical content at $noteUrl, skipping")
                    return
                }
                // V2.6.8-heynote: 远端同名/同 ID 但内容不一致 → 生成全新 UUID + 标题追加 (1)/(2)/(3) 另存副本上传
                val newId = java.util.UUID.randomUUID().toString()
                var copyIndex = 1
                var copyTitle = "${note.title} ($copyIndex)"
                var copyUrl = "${mdUrl.trimEnd('/')}/${schemeAFilename(copyTitle, newId)}.md"
                while (copyIndex < 100 && try { webdav.exists(copyUrl) } catch (_: Exception) { false }) {
                    copyIndex++
                    copyTitle = "${note.title} ($copyIndex)"
                    copyUrl = "${mdUrl.trimEnd('/')}/${schemeAFilename(copyTitle, newId)}.md"
                }
                val copyNote = noteToExport.copy(
                    id = newId,
                    title = copyTitle,
                    updatedAt = System.currentTimeMillis()
                )
                val copyBytes = rewriteAssetLinksForMdMirror(copyNote.toMarkdown(), copyNote.folderName).toByteArray()
                putMarkdown(webdav, copyUrl, copyBytes)
                exportedThisCycle.add(copyUrl)
                Logger.i(TAG, "   📄 MD upload-only (save copy): saved conflict copy as $copyUrl (newId=$newId)")
                return
            }
        } else if (skipIfExistsOnServer) {
            val alreadyExists = try {
                webdav.exists(noteUrl)
            } catch (_: Exception) {
                false
            }
            if (alreadyExists) {
                Logger.d(TAG, "   ⏭️ MD upload-only (new only): skipping existing $noteUrl")
                return
            }
        }

        // Upload
        val putETag = putMarkdown(webdav, noteUrl, mdContentBytes)
        exportedThisCycle.add(noteUrl)
        replacePreviousCopy(webdav, serverUrl, note.id, noteUrl)

        // 🆕 v1.9.0 (Opt 6): MD-Hash und E-Tag nach erfolgreichem Upload cachen
        // 🆕 v2.14.0: ETag aus der PUT-Antwort bevorzugen — PROPFIND nur als Fallback.
        try {
            val mdETag = putETag ?: webdav.list(noteUrl, 0).firstOrNull()?.etag
            prefs.edit {
                putString("content_hash_md_${note.id}", mdHash)
                if (mdETag != null) {
                    putString("etag_md_${note.id}", mdETag)
                }
                putString(mdUrlMetaKey(noteUrl), buildServerMetaSignature(mdETag, mdContentBytes.size.toLong()))
            }
            Logger.d(TAG, "   ⚡ MD E-Tag cached: ${mdETag?.takeLast(ETAG_PREVIEW_LENGTH)}")
        } catch (e: Exception) {
            // Non-fatal: Hash trotzdem cachen für nächsten Content-Vergleich
            prefs.edit { putString("content_hash_md_${note.id}", mdHash) }
            Logger.w(TAG, "   ⚠️ MD E-Tag fetch failed: ${e.message}")
        }
    }

    /**
     * V2.6.8-heynote: 统一采用方案 A 命名 `标题__<id前8位>.md`，确保同标题笔记绝不互覆盖。
     */
    private fun resolveExportUrl(
        webdav: WebDavClient,
        note: Note,
        mdUrl: String,
        baseFilename: String,
        noteUrlBySchemeA: String
    ): String {
        val existingId = try {
            if (!webdav.exists(noteUrlBySchemeA)) return noteUrlBySchemeA
            frontmatterId(webdav.get(noteUrlBySchemeA).use { it.bufferedReader().readText() })
        } catch (e: Exception) {
            Logger.w(TAG, "⚠️ Could not check existing file: ${e.message}")
            return noteUrlBySchemeA
        }

        if (existingId == null || existingId == note.id) return noteUrlBySchemeA

        // 极低概率 8 位前缀撞车时，使用完整 ID 区分
        val filename = "${baseFilename}__${note.id}.md"
        Logger.d(TAG, "📝 Short ID collision, using full ID: $filename")
        return "${mdUrl.trimEnd('/')}/$filename"
    }

    /**
     * PUT der MD-Datei.
     *
     * 🆕 v2.14.0 Self-Heal: 404/409 heißt, das persistierte "notes-md/ existiert"-Flag ist stale.
     *
     * @return den ETag der PUT-Antwort, oder `null` wenn der Server keinen schickt.
     */
    private fun putMarkdown(webdav: WebDavClient, noteUrl: String, bytes: ByteArray): String? = try {
        webdav.put(noteUrl, bytes, "text/markdown")
    } catch (e: WebDavException) {
        if (e.statusCode in MISSING_DIR_STATUS_CODES) {
            connectionManager.markdownDirEnsured = false
            Logger.d(TAG, "🔄 markdownDirEnsured cleared (PUT → ${e.statusCode})")
        }
        throw e
    }

    /**
     * 🆕 v2.19.0: Die Kopie folgt der Notiz. Lag sie vorher unter einem anderen Pfad (Umbenennen,
     * Ordnerwechsel, Import einer Editor-Datei), wird die alte Datei gelöscht und der neue Pfad
     * gemerkt. Fehler beim Löschen brechen den Export nicht ab.
     *
     * Gelöscht wird nur, wenn die alte Datei noch die ID der Notiz trägt (+1 GET, nur bei
     * Pfadwechsel). Ein gemerkter Pfad kann aus [healStaleMirrors] stammen, und dort gehört die
     * Titeldatei womöglich einer Editor-Notiz, die noch nicht importiert ist.
     */
    private fun replacePreviousCopy(webdav: WebDavClient, serverUrl: String, noteId: String, noteUrl: String) {
        val previous = rememberedMdPath(noteId, serverUrl)
        if (previous != null && previous != noteUrl && readFrontmatterId(webdav, previous) == noteId) {
            try {
                if (deleteIfPresent(webdav, previous)) Logger.d(TAG, "🗑️ Removed previous MD copy: $previous")
            } catch (e: Exception) {
                // ponytail: die alte Kopie ist danach vergessen; healStaleMirrors räumt sie beim
                // nächsten Config-Wechsel, eine Retry-Liste lohnt sich erst bei Häufung.
                Logger.w(TAG, "⚠️ Could not remove previous MD copy $previous: ${e.message}")
            }
        }
        eTagCache.setMdPath(noteId, noteUrl)
    }

    /** Gemerkter Pfad der MD-Kopie, nur wenn er unter der MD-Wurzel des aktuellen Servers liegt. */
    private fun rememberedMdPath(noteId: String, serverUrl: String): String? =
        eTagCache.getMdPath(noteId)?.takeIf { it.startsWith(urlBuilder.getMarkdownUrl(serverUrl).trimEnd('/') + "/") }

    /** DELETE, 404-tolerant. @return `false`, wenn die Datei schon fehlte. */
    private fun deleteIfPresent(webdav: WebDavClient, url: String): Boolean = try {
        webdav.delete(url)
        true
    } catch (e: java.io.IOException) {
        if (!e.isWebDavNotFound()) throw e
        false
    }

    /**
     * 🆕 v2.9.0 (Trash): Löscht den Server-Markdown-Spiegel einer Notiz, die soeben in den
     * Papierkorb verschoben wurde. Spiegelt den MD-Delete-Block aus
     * [NoteDownloader.deleteFromServer], 404-tolerant.
     *
     * 🆕 v2.19.0: Der gemerkte Pfad hat Vorrang vor dem Titelpfad. Der Titelpfad kann einer anderen
     * Notiz gehören (`<titel>_<kurz-id>.md`) oder nach einer Umbenennung ins Leere zeigen.
     *
     * Invalidiert anschließend MD-Content-Hash + E-Tag, damit ein späteres Restore die Datei neu
     * exportiert (sonst würde der Skip-per-Hash den Re-Export verschlucken).
     */
    fun deleteSingle(webdav: WebDavClient, serverUrl: String, note: Note) {
        val mdUrl = rememberedMdPath(note.id, serverUrl)
            ?: (urlBuilder.getMarkdownFolderUrl(serverUrl, note.folderName).trimEnd('/') + "/" + sanitizeFilename(note.title) + ".md")
        if (deleteIfPresent(webdav, mdUrl)) {
            Logger.d(TAG, "🗑️ Deleted server MD (trashed): $mdUrl")
        } else {
            Logger.d(TAG, "ℹ️ Server MD not found (already gone): $mdUrl")
        }
        prefs.edit {
            remove("content_hash_md_${note.id}")
            remove("etag_md_${note.id}")
        }
        eTagCache.clearMdPath(note.id)
    }

    /**
     * Exportiert ALLE lokalen Notizen als Markdown (Initial-Export).
     *
     * Wird beim ersten Aktivieren der Desktop-Integration aufgerufen.
     * Exportiert auch bereits synchronisierte Notizen.
     *
     * @return Anzahl exportierter Notizen
     */
    suspend fun exportAll(
        serverUrl: String,
        username: String,
        password: String,
        onProgress: (current: Int, total: Int) -> Unit = { _, _ -> }
    ): Int = withContext(ioDispatcher) {
        Logger.d(TAG, "🔄 Starting initial Markdown export for all notes...")

        val webdav = WebDavClient(
            ConnectionManager.buildHttpClient(
                connectionManager.getTimeoutMs(),
                username,
                password,
                TrustedCertificate.pin(prefs, serverUrl)
            )
        )

        try {
            val mdUrl = urlBuilder.getMarkdownUrl(serverUrl)

            // Ordner sollte bereits existieren, aber Sicherheitscheck
            ensureMarkdownDirExists(webdav, serverUrl)

            // Hole ALLE lokalen Notizen (inklusive SYNCED)
            // 🆕 v2.9.0 (Trash): getrashte Notizen nicht exportieren — ihr MD-Spiegel wird beim
            // Trashen gelöscht (siehe deleteSingle), ein Re-Export würde ihn wiederbeleben.
            val allNotes = storage.loadAllNotes().filter { it.trashedAt == null }
            val totalCount = allNotes.size
            var exportedCount = 0

            Logger.d(TAG, "📝 Found $totalCount notes to export")

            // 🆕 v2.7.0 (Folders): Dedup pro Ordner; Subdir idempotent anlegen.
            val usedFilenamesByFolder = mutableMapOf<String?, MutableSet<String>>()
            val ensuredFolders = mutableSetOf<String>()

            allNotes.forEachIndexed { index, note ->
                try {
                    // Progress-Callback
                    onProgress(index + 1, totalCount)

                    val folderUrl = urlBuilder.getMarkdownFolderUrl(serverUrl, note.folderName)
                    if (note.folderName != null && ensuredFolders.add(note.folderName)) {
                        try {
                            webdav.createDirectory(folderUrl)
                        } catch (e: Exception) {
                            Logger.w(TAG, "createDirectory($folderUrl) failed: ${e.message}")
                        }
                    }
                    val used = usedFilenamesByFolder.getOrPut(note.folderName) { mutableSetOf() }
                    val filename = getUniqueFilename(note, used) + ".md"
                    // 🔧 v1.8.2 (IMPL_025): trimEnd('/') verhindert Double-Slash
                    val noteUrl = "${folderUrl.trimEnd('/')}/$filename"

                    // Konvertiere zu Markdown（私密笔记导出前强制确保密文）
                    val noteToExport = if (note.isPrivate) PrivateNoteCipher.encryptNote(note) else note
                    val mdContent = rewriteAssetLinksForMdMirror(noteToExport.toMarkdown(), noteToExport.folderName).toByteArray()

                    // Upload (überschreibt falls vorhanden)
                    // 🆕 v2.19.0: PUT-ETag merken — sonst erkennt importAll den eigenen Spiegel nicht.
                    val putEtag = webdav.put(noteUrl, mdContent, "text/markdown")
                    prefs.edit {
                        if (putEtag != null) {
                            putString("etag_md_${note.id}", putEtag)
                        }
                        putString(mdUrlMetaKey(noteUrl), buildServerMetaSignature(putEtag, mdContent.size.toLong()))
                    }
                    replacePreviousCopy(webdav, serverUrl, note.id, noteUrl)

                    exportedCount++
                    Logger.d(TAG, "   ✅ Exported [${index + 1}/$totalCount]: ${note.title} -> $filename")
                } catch (e: Exception) {
                    Logger.e(TAG, "❌ Failed to export ${note.title}: ${e.message}")
                    // Continue mit nächster Note (keine Abbruch bei Einzelfehlern)
                }
            }

            Logger.d(TAG, "✅ Initial export completed: $exportedCount/$totalCount notes")

            // ⚡ v1.3.1: Set lastSyncTimestamp to enable timestamp-based skip on next sync
            if (exportedCount > 0) {
                val timestamp = System.currentTimeMillis()
                prefs.edit { putLong("last_sync_timestamp", timestamp) }
                Logger.d(TAG, "💾 Set lastSyncTimestamp after initial export (enables fast next sync)")
            }

            return@withContext exportedCount
        } finally {
            // 🐛 FIX: Connection Leak — WebDavClient explizit schließen
            webdav.close()
        }
    }

    // ─────────────────────────────────────────────────────────────
    // Auto-Import
    // ─────────────────────────────────────────────────────────────

    /**
     * Auto-import Markdown files during regular sync.
     * Called automatically if KEY_MARKDOWN_AUTO_IMPORT is enabled.
     *
     * 🆕 v1.11.0: excludeNoteIds verhindert Re-Import von soeben exportierten Dateien.
     */
    // Abbau: TECH_DEBT_ROADMAP.md §4 (Bestand, keinem Refactoring-Slice zugeordnet)
    internal data class MdImportResult(
        val importedCount: Int,
        val serverNoteIds: Set<String> = emptySet(),
        val listingComplete: Boolean = true,
        val discoveredFolders: Set<String> = emptySet(),
        val softDeletedCount: Int = 0
    )

    @Suppress("NestedBlockDepth", "LoopWithTooManyJumpStatements", "CyclomaticComplexMethod", "LongMethod")
    suspend fun importAll(
        webdav: WebDavClient,
        serverUrl: String,
        excludeNoteIds: Set<String> = emptySet()
    ): Int = importAllWithPolicy(
        webdav = webdav,
        serverUrl = serverUrl,
        excludeNoteIds = excludeNoteIds
    ).importedCount

    @Suppress("NestedBlockDepth", "LoopWithTooManyJumpStatements", "CyclomaticComplexMethod", "LongMethod")
    suspend fun importAllWithPolicy(
        webdav: WebDavClient,
        serverUrl: String,
        excludeNoteIds: Set<String> = emptySet(),
        readOnlyServer: Boolean = false,
        newOnly: Boolean = false,
        forceOverwriteLocal: Boolean = false
    ): MdImportResult {
        return try {
            Logger.d(TAG, "📝 Importing Markdown files (readOnly=$readOnlyServer, newOnly=$newOnly, forceOverwrite=$forceOverwriteLocal)...")

            val mdUrl = urlBuilder.getMarkdownUrl(serverUrl)

            // 🆕 v2.14.0: Ist das Verzeichnis für die aktuelle Server-Config schon verifiziert,
            // spart der Short-Circuit den HEAD. Ein zwischenzeitlich gelöschtes notes-md/ fällt
            // beim folgenden list() auf und heilt das Flag dort.
            if (!connectionManager.markdownDirEnsured && !webdav.exists(mdUrl)) {
                Logger.d(TAG, "   ⚠️ notes-md/ directory not found - skipping")
                return MdImportResult(0)
            }

            // 🆕 v2.14.0: Einmal pro Server-Config statt bei jedem Import — spart ein PROPFIND
            // auf das komplette WebDAV-Root. Siehe [ConnectionManager.staleRootCleaned].
            if (!readOnlyServer && !connectionManager.staleRootCleaned) {
                cleanupStaleRoot(webdav, serverUrl)
                connectionManager.staleRootCleaned = true
            }

            val collected = collectMdItemsWithStatus(webdav, serverUrl)
            val mdItems = collected.items
            val mdResources = mdItems.map { it.resource } // für bestehende Logs/Counts
            val seenMdNoteIds = mutableSetOf<String>()
            val knownIdByMdUrl: Map<String, String> = prefs.all.entries
                .mapNotNull { (key, value) ->
                    if (key.startsWith("etag_md_path_") && value is String) {
                        value to key.removePrefix("etag_md_path_")
                    } else {
                        null
                    }
                }
                .toMap()
            if (collected.discoveredFolders.isNotEmpty()) {
                folderStore.addFolders(collected.discoveredFolders)
            }

            var importedCount = 0
            var skippedCount = 0
            var softDeletedCount = 0

            Logger.d(TAG, "   📂 Found ${mdResources.size} markdown files (listingComplete=${collected.listingComplete})")

            // V2.0-HeyNote: 彻底移除基于本地手机时钟的 `serverModifiedTime <= lastSyncTime` 整批/单文件 Fast-Path 拦截，
            // 改以服务端 ETag 与文件大小 (Content-Length) 组合签名判断变更，消除手机与 NAS 时钟偏移导致的漏拉更新。
            val lastSyncTime = timestampManager.getLast()
            Logger.d(TAG, "   📅 Last sync: ${Date(lastSyncTime)} (change detection via server ETag + Content-Length)")

            var processedCount = 0
            var importPhaseStarted = false
            for (mdItem in mdItems) {
                val resource = mdItem.resource
                processedCount++
                try {
                    val serverModifiedTime = resource.modified?.time ?: 0L
                    val metaKey = mdUrlMetaKey(mdItem.fileUrl)
                    val hasServerMeta = !resource.etag.isNullOrBlank() || resource.contentLength >= 0L
                    val serverMetaSig = buildServerMetaSignature(resource.etag, resource.contentLength)
                    val cachedMetaSig = prefs.getString(metaKey, null)
                    val knownNoteId = knownIdByMdUrl[mdItem.fileUrl]

                    // V2.1-HeyNote: 仅当已建立 URL→noteId 映射且 ETag + Content-Length 与缓存一致时快速跳过，
                    // 同时把已知 noteId 计入 seenMdNoteIds，确保远端删除检测与全量集合 100% 准确。
                    if (!newOnly && !forceOverwriteLocal && knownNoteId != null && hasServerMeta && cachedMetaSig == serverMetaSig) {
                        seenMdNoteIds.add(knownNoteId)
                        skippedCount++
                        Logger.d(TAG, "   ⏭️ Skipping ${resource.path}: ETag + Content-Length unchanged")
                        continue
                    }

                    // 🆕 v2.14.0: In diesem Zyklus selbst exportiert → gar nicht erst laden.
                    if (mdItem.fileUrl in exportedThisCycle) {
                        if (knownNoteId != null) seenMdNoteIds.add(knownNoteId)
                        if (hasServerMeta) prefs.edit { putString(metaKey, serverMetaSig) }
                        skippedCount++
                        Logger.d(TAG, "   ⏭️ Skipping ${resource.path}: just exported in this sync cycle")
                        continue
                    }

                    Logger.d(TAG, "   🔍 Processing: ${resource.path}, modified=${resource.modified}")

                    // Build full URL
                    val mdFileUrl = mdItem.fileUrl

                    // Download MD content
                    val mdContent = webdav.get(mdFileUrl).use { it.bufferedReader().readText() }
                    Logger.d(TAG, "      Downloaded ${mdContent.length} chars")

                    // 🔧 v1.7.2 (IMPL_014): Server mtime übergeben für korrekte Timestamp-Sync
                    val mdNote = Note.fromMarkdown(mdContent, serverModifiedTime)
                    if (mdNote == null) {
                        Logger.w(TAG, "      ⚠️ Failed to parse ${resource.path} - fromMarkdown returned null")
                        continue
                    }

                    // V2.3.0-heynote: 远端 .md 含 deleted: true 软删除标记 → 移入本地回收站并标 SYNCED，
                    // 不计入存活集合 seenMdNoteIds，防止作为有效笔记反向重传回服务器。
                    if (isFrontmatterDeleted(mdContent)) {
                        val remoteDeleteTs = frontmatterDeletedAt(mdContent) ?: mdNote.updatedAt
                        val localForDelete = storage.loadNote(mdNote.id, decryptPrivate = false)
                        if (localForDelete != null &&
                            (remoteDeleteTs >= localForDelete.updatedAt || !localForDelete.syncStatus.holdsLocalEdit)
                        ) {
                            if (localForDelete.trashedAt == null) {
                                storage.saveNote(
                                    localForDelete.copy(
                                        trashedAt = remoteDeleteTs,
                                        updatedAt = maxOf(localForDelete.updatedAt, remoteDeleteTs),
                                        syncStatus = SyncStatus.SYNCED
                                    )
                                )
                                softDeletedCount++
                                Logger.d(TAG, "   🗑️ Remote soft-delete applied (deleted: true): ${localForDelete.title} (${mdNote.id})")
                                ActivityLog.log(
                                    ActivityLog.Op.TRASH,
                                    ActivityLog.Src.REMOTE,
                                    id = mdNote.id,
                                    title = localForDelete.title,
                                    folder = localForDelete.folderName,
                                    why = "remote_md_soft_deleted"
                                )
                            } else if (localForDelete.syncStatus != SyncStatus.SYNCED) {
                                storage.saveNote(localForDelete.copy(syncStatus = SyncStatus.SYNCED))
                            }
                            eTagCache.clearMdPath(mdNote.id)
                            if (hasServerMeta) prefs.edit { putString(metaKey, serverMetaSig) }
                        } else if (localForDelete == null) {
                            if (hasServerMeta) prefs.edit { putString(metaKey, serverMetaSig) }
                        } else {
                            Logger.d(
                                TAG,
                                "   ⏭️ Remote soft-delete older than local pending edit for ${mdNote.id}; keeping local"
                            )
                        }
                        skippedCount++
                        continue
                    }

                    seenMdNoteIds.add(mdNote.id)

                    // FIX-05 (v2.2.0): Checklist-Import-Logging + Korruptions-Warnung
                    if (mdNote.noteType == NoteType.CHECKLIST) {
                        Logger.d(TAG, "      📋 Checklist import: title='${mdNote.title}', items=${mdNote.checklistItems?.size ?: 0}")
                        if (mdNote.title.contains("[ ]") || mdNote.title.contains("[x]") || mdNote.title.contains("[X]")) {
                            @Suppress("MagicNumber")
                            val previewLength = 200
                            Logger.e(TAG, "🚨 CORRUPTION WARNING: Checklist pattern in title after parse: '${mdNote.title}'")
                            Logger.e(TAG, "🚨 Source: ${resource.path}, first $previewLength chars: ${mdContent.take(previewLength)}")
                        }
                    }

                    // 🆕 v1.11.0: Skip Markdown files whose note ID was just exported in this sync cycle.
                    if (mdNote.id in excludeNoteIds) {
                        if (hasServerMeta) prefs.edit { putString(metaKey, serverMetaSig) }
                        skippedCount++
                        Logger.d(
                            TAG,
                            "   ⏭️ Skipping ${resource.path}: excluded this cycle (just exported or JSON taken from server, " +
                                "ID=${mdNote.id})"
                        )
                        continue
                    }

                    // 🆕 v2.19.0: Unser eigener, seit dem Export unveränderter Spiegel trägt keine
                    // externe Änderung. Der mtime-Filter oben vergleicht Server- mit Geräte-Uhr und
                    // lässt ihn bei Uhrenversatz durch; ohne diese Prüfung überschrieb er eine
                    // neuere Server-JSON (Force-Zweig + Re-Upload).
                    if (!forceOverwriteLocal && etagsMatch(resource.etag, eTagCache.getMdETag(mdNote.id))) {
                        if (hasServerMeta) prefs.edit { putString(metaKey, serverMetaSig) }
                        skippedCount++
                        Logger.d(TAG, "   ⏭️ Skipping ${resource.path}: own mirror, unchanged since export (E-Tag match)")
                        continue
                    }

                    // v1.4.0 FIX: Validierung - leere TEXT-Notizen nicht importieren wenn lokal Content existiert
                    // 同步层对比使用磁盘原始密文形态，避免与服务端加密 .md 误判内容差异
                    val localNote = storage.loadNote(mdNote.id, decryptPrivate = false)
                    // Unterpunkte: flache Datei übernimmt die Struktur der lokalen JSON (ChecklistNesting.withLevelsFrom)
                    val mdChecklist = ChecklistNesting.withLevelsFrom(mdNote.checklistItems, localNote?.checklistItems)
                    // 🆕 v2.7.0 (Folders): Verzeichnis ist autoritativ für folderName.
                    val mdNoteFoldered = mdNote.copy(folderName = mdItem.folder, checklistItems = mdChecklist)
                    if (mdNote.noteType == NoteType.TEXT &&
                        mdNote.content.isBlank() &&
                        localNote != null &&
                        localNote.content.isNotBlank()
                    ) {
                        Logger.w(
                            TAG,
                            "      ⚠️ Skipping ${resource.path}: " +
                                "MD content empty but local has content - likely parse error!"
                        )
                        continue
                    }

                    Logger.d(
                        TAG,
                        "      Parsed: id=${mdNote.id}, title=${mdNote.title}, " +
                            "updatedAt=${Date(mdNote.updatedAt)}, " +
                            "content=${mdNote.content.take(CONTENT_PREVIEW_LENGTH)}..."
                    )

                    Logger.d(
                        TAG,
                        "      Local note: " + if (localNote == null) {
                            "NOT FOUND"
                        } else {
                            "exists, updatedAt=${Date(localNote.updatedAt)}, " +
                                "syncStatus=${localNote.syncStatus}"
                        }
                    )

                    Logger.d(
                        TAG,
                        "      Comparison: mdUpdatedAt=${mdNote.updatedAt}, " +
                            "localUpdated=${localNote?.updatedAt ?: 0L}"
                    )

                    // 🔧 v1.8.2 (IMPL_025): Semantischer Content-Vergleich
                    // Unterpunkte: die Ebene zählt mit, beide Seiten normalisiert (Keep-Ebenen, Invariante)
                    val mdItems = mdChecklist.orEmpty()
                    val localItems = ChecklistNesting.normalize(localNote?.checklistItems.orEmpty().sortedBy { it.order })
                    val checklistContentEqual = when {
                        mdItems.size != localItems.size -> false
                        mdItems.isEmpty() && localItems.isEmpty() -> true
                        else -> mdItems.zip(localItems).all { (md, local) ->
                            md.text == local.text &&
                                md.isChecked == local.isChecked &&
                                md.order == local.order &&
                                md.indentationLevel == local.indentationLevel
                        }
                    }

                    val labelsChanged = localNote != null &&
                        mdNote.labels.orEmpty() != localNote.labels.orEmpty()
                    val metadataChanged = localNote != null && (
                        labelsChanged ||
                            mdNoteFoldered.folderName != localNote.folderName ||
                            (mdNote.isPinned != null && mdNote.isPinned != localNote.isPinned) ||
                            (mdNote.color != null && mdNote.color != localNote.color) ||
                            (mdNote.archivedAt != null && mdNote.archivedAt != localNote.archivedAt) ||
                            (hasFrontmatterKey(mdContent, "favorite", "isFavorite") && mdNote.isFavorite != localNote.isFavorite) ||
                            (hasFrontmatterKey(mdContent, "private", "isPrivate") && mdNote.isPrivate != localNote.isPrivate)
                        )

                    // 🔧 v1.8.2 (IMPL_025 Edit 25.8): Für Checklisten NUR checklistItems vergleichen!
                    val contentChanged = localNote != null &&
                        (
                            metadataChanged ||
                                when (mdNote.noteType) {
                                    NoteType.CHECKLIST -> {
                                        mdNote.title != localNote.title || !checklistContentEqual
                                    }
                                    else -> {
                                        mdNote.content.trim() != localNote.content.trim() ||
                                            mdNote.title != localNote.title
                                    }
                                }
                            )

                    if (contentChanged) {
                        Logger.d(TAG, "      📝 Content differs from local!")
                    }

                    importPhaseStarted = true
                    SyncStateManager.updateProgress(
                        phase = SyncPhase.IMPORTING_MARKDOWN,
                        current = processedCount,
                        total = mdResources.size,
                        currentFileName = resource.name
                    )

                    // V2.1-HeyNote: notes-md/*.md 为唯一主读写源，拉取落库直接标为 SYNCED（不再回写冗余 .json）
                    val importedStatus = SyncStatus.SYNCED

                    // 🆕 v2.19.0: Neue und per LWW übernommene MD-Fassungen als PENDING speichern, nur
                    // dann bringt der Re-Upload (Step 6) die JSON auf den Server. Mit SYNCED trashte der
                    // nächste Sync eine neue Notiz bzw. die Editor-Änderung erreichte die JSON nie.
                    when {
                        newOnly && localNote != null -> {
                            skippedCount++
                            Logger.d(TAG, "   ⏭️ MD download-only (new only): skipping existing local ${mdNote.id}")
                        }
                        localNote == null -> {
                            // 完整保留 YAML Frontmatter 解析出的 created/modified 历史时间戳与 labels 数组
                            storage.saveNote(mdNoteFoldered.copy(syncStatus = importedStatus))
                            eTagCache.setMdPath(mdNote.id, mdItem.fileUrl)
                            val updatedEtag = if (!readOnlyServer) {
                                writeBackId(webdav, mdItem.fileUrl, mdContent, mdNote.id) ?: resource.etag
                            } else {
                                resource.etag
                            }
                            prefs.edit {
                                updatedEtag?.let { etag -> putString("etag_md_${mdNote.id}", etag) }
                                if (hasServerMeta || updatedEtag != null) {
                                    putString(metaKey, buildServerMetaSignature(updatedEtag, resource.contentLength))
                                }
                            }
                            importedCount++
                            Logger.d(TAG, "   ✅ Imported new from Markdown: ${mdNote.title}")
                            ActivityLog.log(
                                ActivityLog.Op.CREATE,
                                ActivityLog.Src.REMOTE,
                                id = mdNoteFoldered.id,
                                title = mdNote.title,
                                folder = mdNoteFoldered.folderName,
                                why = "markdown_import"
                            )
                        }
                        forceOverwriteLocal -> {
                            // 仅下载强制覆盖模式：完全以远端 .md 的内容、标签及 YAML 历史时间戳为准
                            storage.saveNote(mdNoteFoldered.copy(syncStatus = importedStatus))
                            eTagCache.setMdPath(mdNote.id, mdItem.fileUrl)
                            prefs.edit {
                                resource.etag?.let { etag -> putString("etag_md_${mdNote.id}", etag) }
                                if (hasServerMeta) putString(metaKey, serverMetaSig)
                            }
                            importedCount++
                            Logger.d(TAG, "   ♻️ Overwritten local from Markdown: ${mdNote.title}")
                        }
                        localNote.syncStatus == SyncStatus.SYNCED &&
                            !contentChanged &&
                            localNote.updatedAt >= mdNote.updatedAt -> {
                            eTagCache.setMdPath(mdNote.id, mdItem.fileUrl)
                            if (hasServerMeta) prefs.edit { putString(metaKey, serverMetaSig) }
                            skippedCount++
                            Logger.d(
                                TAG,
                                "   ⏭️ Skipped ${mdNote.title}: content identical " +
                                    "(local=${localNote.updatedAt}, md=${mdNote.updatedAt})"
                            )
                        }
                        // 🆕 v2.9.0 (Trash): trashedAt == null guarden — sonst würde eine veraltete
                        // MD-Datei eine getrashte Notiz über diesen Force-Import-Pfad wiederbeleben.
                        // V2.0-HeyNote: 移除对 lastSyncTime > 0 的依赖；只要本地处于 SYNCED（无未上传改动）
                        // 且远端 .md 内容确实变化（且未被 JSON 采用排除、ETag 未匹配旧镜像），即直接采纳远端版本。
                        // V2.4.1-heynote: 增加 mdNote.updatedAt >= localNote.updatedAt 时间戳保护，
                        // 严禁用时间戳更旧的远端残留副本反向覆盖本地更新版本（杜绝双胞胎旧明文文件倒灌覆盖私密笔记）。
                        contentChanged &&
                            localNote.syncStatus == SyncStatus.SYNCED &&
                            localNote.trashedAt == null &&
                            mdNote.updatedAt >= localNote.updatedAt -> {
                            // 保留 YAML 头部解析的真实历史 modified 时间作为 contentUpdatedAt，禁止用当前系统时间覆盖历史修改时间
                            val historicalModified = mdNote.editedAt
                            val merged = mdNoteFoldered.copy(
                                syncStatus = importedStatus,
                                createdAt = mdNote.createdAt,
                                updatedAt = mdNote.updatedAt,
                                contentUpdatedAt = historicalModified,
                                isPinned = mdNote.isPinned ?: localNote.isPinned,
                                color = mdNote.color ?: localNote.color,
                                archivedAt = mdNote.archivedAt ?: localNote.archivedAt, // 🆕 v2.11.0 (Archive)
                                isFavorite = if (hasFrontmatterKey(mdContent, "favorite", "isFavorite")) {
                                    mdNote.isFavorite
                                } else {
                                    localNote.isFavorite
                                },
                                isPrivate = if (hasFrontmatterKey(mdContent, "private", "isPrivate")) {
                                    mdNote.isPrivate
                                } else {
                                    localNote.isPrivate
                                }
                            )
                            storage.saveNote(merged)
                            eTagCache.setMdPath(mdNote.id, mdItem.fileUrl)
                            prefs.edit {
                                resource.etag?.let { etag -> putString("etag_md_${mdNote.id}", etag) }
                                if (hasServerMeta) putString(metaKey, serverMetaSig)
                            }
                            importedCount++
                            Logger.d(
                                TAG,
                                "   ✅ Imported changed content (status=$importedStatus): ${mdNote.title}"
                            )
                        }
                        mdNote.updatedAt > localNote.updatedAt -> {
                            Logger.d(TAG, "      Decision: Markdown has newer timestamp!")
                            // V2.3.0-heynote: 60 秒跨设备并发冲突窗口 — 仅当跨设备且时间差 <= 60s 才标 CONFLICT，
                            // 否则一律以最新时间戳（此处远端更新）自动覆盖本地。
                            val isConcurrentConflict = !readOnlyServer &&
                                localNote.syncStatus.holdsLocalEdit &&
                                isCrossDeviceConcurrentConflict(
                                    localDeviceId = localNote.deviceId,
                                    remoteDeviceId = mdNote.deviceId,
                                    localUpdatedAtMs = localNote.updatedAt,
                                    remoteUpdatedAtMs = mdNote.updatedAt
                                )
                            if (isConcurrentConflict) {
                                storage.saveNote(localNote.copy(syncStatus = SyncStatus.CONFLICT))
                                Logger.w(
                                    TAG,
                                    "   ⚠️ Conflict (cross-device <=60s): Markdown(${mdNote.deviceId}) vs local(${localNote.deviceId}) for ${mdNote.id}"
                                )
                            } else {
                                val contentUpdatedAt = if (contentChanged) mdNote.editedAt else localNote.editedAt
                                storage.saveNote(
                                    mdNoteFoldered.copy(
                                        syncStatus = importedStatus,
                                        createdAt = mdNote.createdAt,
                                        contentUpdatedAt = contentUpdatedAt,
                                        isFavorite = if (hasFrontmatterKey(mdContent, "favorite", "isFavorite")) {
                                            mdNote.isFavorite
                                        } else {
                                            localNote.isFavorite
                                        },
                                        isPrivate = if (hasFrontmatterKey(mdContent, "private", "isPrivate")) {
                                            mdNote.isPrivate
                                        } else {
                                            localNote.isPrivate
                                        }
                                    )
                                )
                                eTagCache.setMdPath(mdNote.id, mdItem.fileUrl)
                                prefs.edit {
                                    resource.etag?.let { etag -> putString("etag_md_${mdNote.id}", etag) }
                                    if (hasServerMeta) putString(metaKey, serverMetaSig)
                                }
                                importedCount++
                                Logger.d(TAG, "   ✅ Updated from Markdown (LWW newer timestamp): ${mdNote.title}")
                            }
                        }
                        else -> {
                            eTagCache.setMdPath(mdNote.id, mdItem.fileUrl)
                            if (hasServerMeta && !contentChanged) prefs.edit { putString(metaKey, serverMetaSig) }
                            skippedCount++
                            Logger.d(
                                TAG,
                                "   ⏭️ Skipped ${mdNote.title}: local is newer or pending " +
                                    "(local=${localNote.updatedAt}, md=${mdNote.updatedAt})"
                            )
                        }
                    }
                } catch (e: Exception) {
                    Logger.e(TAG, "   ⚠️ Failed to import ${resource.path}", e)
                    // Continue with other files
                }
            }

            Logger.d(TAG, "   📊 Markdown import complete: $importedCount imported, $skippedCount skipped (unchanged)")
            MdImportResult(
                importedCount = importedCount,
                serverNoteIds = seenMdNoteIds,
                listingComplete = collected.listingComplete,
                discoveredFolders = collected.discoveredFolders,
                softDeletedCount = softDeletedCount
            )
        } catch (e: Exception) {
            Logger.e(TAG, "❌ Markdown import failed", e)
            MdImportResult(importedCount = 0, listingComplete = false)
        }
    }

    private data class MdItem(
        val resource: WebDavResource,
        val fileUrl: String,
        val folder: String?
    )

    private data class CollectedMdItems(
        val items: List<MdItem>,
        val listingComplete: Boolean,
        val discoveredFolders: Set<String>
    )

    /**
     * 🆕 v2.7.0 (Folders): Root-md + alle Subdirs einsammeln, Local-only-Ordner ausgenommen.
     * 🆕 v2.14.0: Deep-PROPFIND statt 1+N (siehe [listTreeOrNull]); `null` → klassisch pro Ordner.
     */
    // Abbau: TECH_DEBT_ROADMAP.md §4 (Bestand aus importAll, v2.19.0 nur herausgelöst)
    @Suppress("CyclomaticComplexMethod", "LoopWithTooManyJumpStatements")
    private fun collectMdItems(webdav: WebDavClient, serverUrl: String): List<MdItem> =
        collectMdItemsWithStatus(webdav, serverUrl).items

    @Suppress("CyclomaticComplexMethod", "LoopWithTooManyJumpStatements")
    private fun collectMdItemsWithStatus(webdav: WebDavClient, serverUrl: String): CollectedMdItems {
        val mdUrl = urlBuilder.getMarkdownUrl(serverUrl)
        val mdItems = mutableListOf<MdItem>()
        val discoveredFolders = mutableSetOf<String>()
        var listingComplete = true
        val deepTree = if (connectionManager.deepPropfindRefused) {
            null
        } else {
            webdav.listTreeOrNull(mdUrl) { connectionManager.deepPropfindRefused = true }
        }
        val rootList = deepTree?.get(null) ?: webdav.list(mdUrl)
        rootList.filter { !it.isDirectory && it.name.endsWith(".md") }.forEach {
            mdItems.add(MdItem(it, mdUrl.trimEnd('/') + "/" + it.name, null))
        }
        val mdSubDirs = rootList.filter { res ->
            res.isDirectory &&
                res.name.isNotBlank() &&
                res.name != "/" &&
                !mdUrl.trimEnd('/').endsWith("/" + res.name)
        }
        val localOnlyFolders = folderStore.getLocalOnlyFolderNames().map { it.lowercase() }.toSet()
        for (dir in mdSubDirs) {
            val folder = dev.dettmer.simplenotes.utils.FolderNameValidator.sanitize(dir.name)
            if (folder == null) {
                listingComplete = false
                continue
            }
            if (folder.lowercase() in localOnlyFolders) {
                Logger.d(TAG, "   ⏭️ Skipping local-only folder (MD): $folder")
                continue
            }
            discoveredFolders.add(folder)
            val folderUrl = urlBuilder.getMarkdownFolderUrl(serverUrl, folder)
            val sub = deepTree?.get(dir.name) ?: try {
                webdav.list(folderUrl)
            } catch (e: Exception) {
                Logger.w(TAG, "   ⚠️ list($folderUrl) failed: ${e.message}")
                listingComplete = false
                continue
            }
            sub.filter { !it.isDirectory && it.name.endsWith(".md") }.forEach {
                mdItems.add(MdItem(it, folderUrl.trimEnd('/') + "/" + it.name, folder))
            }
        }
        return CollectedMdItems(mdItems, listingComplete, discoveredFolders)
    }

    // ─────────────────────────────────────────────────────────────
    // Einmaliger Aufräumlauf (v2.19.0)
    // ─────────────────────────────────────────────────────────────

    /**
     * 🆕 v2.19.0: Räumt MD-Kopien weg, die ältere Versionen beim Umbenennen oder Löschen haben
     * liegen lassen. Läuft einmal pro Server-Config ([ConnectionManager.mdMirrorsHealed]),
     * danach 0 Requests.
     *
     * Gelöscht wird nur eindeutig:
     * - ein älterer Zwilling einer lokalen Notiz, deren erwartete Datei nachweislich ihr gehört
     *   und nicht älter ist (`modified`). Ein Gerät mit alter App kann nach einer Umbenennung,
     *   die hier noch nicht angekommen ist, die neuere Datei schreiben, die bleibt deshalb stehen.
     * - die Kopie einer lokal unbekannten Notiz, die im Deletion-Tracker steht.
     *
     * Alles andere bleibt. Liegt die einzige Kopie einer Notiz unter einem alten Namen, wird sie
     * als Pfad gemerkt, der nächste Export zieht sie dann über [replacePreviousCopy] um.
     */
    // ponytail: ein GET je nicht erwarteter Datei, einmal pro Config. Bei sehr vielen Editor-Dateien
    // teuer, dann nur Dateien mit `modified` vor dem Upgrade prüfen.
    @Suppress("CyclomaticComplexMethod", "LongMethod", "NestedBlockDepth")
    suspend fun healStaleMirrors(webdav: WebDavClient, serverUrl: String) {
        if (connectionManager.mdMirrorsHealed) return
        val items = try {
            collectMdItems(webdav, serverUrl)
        } catch (e: Exception) {
            Logger.w(TAG, "⚠️ MD mirror heal: listing failed, retrying next sync: ${e.message}")
            return
        }
        val byUrl = items.associateBy { it.fileUrl }
        val allNotes = storage.loadAllNotes()
        val knownIds = allNotes.mapTo(mutableSetOf()) { it.id }
        val active = allNotes.filter { it.trashedAt == null }
        val activeIds = active.mapTo(mutableSetOf()) { it.id }

        // Erwartete Datei je Notiz: gemerkter Pfad, sonst `<titel>_<kurz-id>.md` (eindeutig), sonst
        // Titelpfad. Beanspruchen zwei Notizen dieselbe Datei, gilt sie für keine als erwartet.
        val claimed = active.mapNotNull { note ->
            val folderUrl = urlBuilder.getMarkdownFolderUrl(serverUrl, note.folderName).trimEnd('/')
            val title = sanitizeFilename(note.title)
            listOfNotNull(
                rememberedMdPath(note.id, serverUrl),
                "$folderUrl/${schemeAFilename(note.title, note.id)}.md",
                "$folderUrl/${title}_${note.id.take(SHORT_ID_LENGTH)}.md",
                "$folderUrl/$title.md"
            ).firstOrNull { it in byUrl }?.let { note.id to it }
        }
        val claimCount = claimed.groupingBy { it.second }.eachCount()
        val expected = claimed.filter { claimCount[it.second] == 1 }.toMap()
        expected.forEach { (id, url) ->
            if (eTagCache.getMdPath(id) != url) eTagCache.setMdPath(id, url)
        }

        val expectedUrls = expected.values.toSet()
        val candidatesById = items.filter { it.fileUrl !in expectedUrls }
            .mapNotNull { item -> readFrontmatterId(webdav, item.fileUrl)?.let { it to item } }
            .groupBy({ it.first }, { it.second })

        val tracker = storage.loadDeletionTracker()
        var removed = 0
        for ((id, candidates) in candidatesById) {
            val expectedItem = expected[id]?.let { byUrl[it] }
            val stale = when {
                expectedItem != null -> {
                    val expectedModified = expectedItem.resource.modified?.time
                    val older = candidates.filter { c ->
                        val m = c.resource.modified?.time
                        expectedModified != null && m != null && m <= expectedModified
                    }
                    // Erst jetzt die erwartete Datei prüfen: nur sie belegt, dass die Notiz woanders liegt.
                    if (older.isNotEmpty() && readFrontmatterId(webdav, expectedItem.fileUrl) == id) older else emptyList()
                }
                id !in knownIds && tracker.isDeleted(id) -> candidates
                else -> {
                    if (id in activeIds && candidates.size == 1) {
                        eTagCache.setMdPath(id, candidates.single().fileUrl)
                        Logger.d(TAG, "   📌 Only MD copy under an old name, remembered: ${candidates.single().fileUrl}")
                    }
                    emptyList()
                }
            }
            for (item in stale) {
                try {
                    if (deleteIfPresent(webdav, item.fileUrl)) {
                        removed++
                        Logger.d(TAG, "   🗑️ Removed stale MD copy: ${item.fileUrl}")
                    }
                } catch (e: Exception) {
                    Logger.w(TAG, "   ⚠️ Could not remove stale MD copy ${item.fileUrl}: ${e.message}")
                }
            }
        }
        connectionManager.mdMirrorsHealed = true
        Logger.i(TAG, "🧹 MD mirror heal: ${items.size} files, ${candidatesById.values.sumOf { it.size }} checked, $removed removed")
    }

    /**
     * 🆕 v2.19.0: Eine Editor-Datei ohne `id` bekäme bei jedem Einlesen eine neue Zufalls-ID. Jede
     * Bearbeitung, jeder Restore und jedes weitere Gerät legte dann eine Dublette an. Deshalb wird
     * die ID beim Erstimport zurückgeschrieben (+1 PUT, nur für solche Dateien). Danach erkennt
     * [replacePreviousCopy] die Datei als eigene Kopie. Ein Fehler lässt den Import stehen.
     */
    private fun writeBackId(webdav: WebDavClient, url: String, content: String, id: String): String? {
        val withId = withFrontmatterId(content, id) ?: return null
        return try {
            val etag = webdav.put(url, withId.toByteArray(), "text/markdown")
            Logger.d(TAG, "   🆔 Wrote id back to $url")
            etag
        } catch (e: Exception) {
            Logger.w(TAG, "   ⚠️ Could not write id back to $url: ${e.message}")
            null
        }
    }

    /**
     * Setzt `id: <id>` als erste Frontmatter-Zeile, Zeilenende wie in der Datei. `null`, wenn das
     * Frontmatter schon einen `id`-Schlüssel hat (gleiche Schlüssellogik wie [Note.fromMarkdown]).
     */
    internal fun withFrontmatterId(content: String, id: String): String? {
        val open = FRONTMATTER_OPEN.find(content) ?: return null
        val yaml = content.substring(open.range.last + 1).substringBefore("\n---")
        if (yaml.lineSequence().any { it.substringBefore(":", "").trim() == "id" }) return null
        return content.substring(0, open.range.last + 1) + "id: $id" + open.groupValues[1] +
            content.substring(open.range.last + 1)
    }

    /**
     * V2.6.8-heynote: 优先读取 YAML frontmatter 中的完整 `id`；
     * 若缺失则回退尝试从文件名末尾 `__<id前8位>.md` 提取短 ID 映射。
     */
    private fun readFrontmatterId(webdav: WebDavClient, url: String): String? = try {
        val content = webdav.get(url).use { it.bufferedReader().readText() }
        frontmatterId(content) ?: extractShortIdFromFilename(url.substringAfterLast('/'))
    } catch (e: Exception) {
        Logger.w(TAG, "   ⚠️ Could not read $url: ${e.message}")
        extractShortIdFromFilename(url.substringAfterLast('/'))
    }

    /** V2.6.8-heynote: 从 `标题__<id前8位>.md` 提取末尾短 ID（兼容 `miui_12` 等历史短 ID）。 */
    internal fun extractShortIdFromFilename(fileName: String): String? {
        val decoded = try {
            java.net.URLDecoder.decode(fileName, "UTF-8")
        } catch (_: Exception) {
            fileName
        }
        val stem = decoded.removeSuffix(".md")
        val sepIndex = stem.lastIndexOf("__")
        if (sepIndex < 0) return null
        return stem.substring(sepIndex + 2).trim().takeIf { it.length >= 4 }
    }

    // ─────────────────────────────────────────────────────────────
    // Utilities
    // ─────────────────────────────────────────────────────────────

    /**
     * 🆕 Bild-Attachments: Der MD-Mirror liegt in `<syncFolder>-md/[<folder>/]<note>.md`, der
     * Asset-Ordner als Geschwister von `<syncFolder>/` — also `../<syncFolder>-assets/<name>`
     * von einer Root-Notiz aus, `../../<syncFolder>-assets/<name>` aus einem Notiz-Ordner heraus.
     * Reines String-Replace: Content-Referenzen bleiben im JSON `.assets/<name>`, nur der
     * exportierte MD-Spiegel bekommt den relativen Pfad, den externe Viewer auflösen können.
     */
    private fun rewriteAssetLinksForMdMirror(content: String, folderName: String?): String {
        val syncFolderName = prefs.getString(Constants.KEY_SYNC_FOLDER_NAME, Constants.DEFAULT_SYNC_FOLDER_NAME)
            ?: Constants.DEFAULT_SYNC_FOLDER_NAME
        val depthPrefix = if (folderName != null) "../../" else "../"
        return content.replace("](.assets/", "]($depthPrefix$syncFolderName${SyncUrlBuilder.ASSETS_SUFFIX}/")
    }

    /** `id:` aus dem YAML-Frontmatter; `id` darf die erste Zeile sein（兼容带引号及 `miui_*` ID）。 */
    internal fun frontmatterId(content: String): String? =
        FRONTMATTER_ID.find(content)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }

    /** Prüft, ob im YAML-Frontmatter einer MD-Datei einer der angegebenen Schlüssel vorkommt. */
    private fun hasFrontmatterKey(content: String, vararg keys: String): Boolean {
        val open = FRONTMATTER_OPEN.find(content) ?: return false
        val yaml = content.substring(open.range.last + 1).substringBefore("\n---")
        return yaml.lineSequence().any { line ->
            line.substringBefore(":", "").trim() in keys
        }
    }

    /**
     * Sanitize Filename für sichere Dateinamen.
     * Entfernt Windows/Linux-verbotene Zeichen, begrenzt Länge.
     */
    fun sanitizeFilename(title: String): String {
        return title
            .replace(Regex("[<>:\"/\\\\|?*]"), "_")
            .replace(Regex("\\s+"), " ")
            .take(MAX_FILENAME_LENGTH)
            .trim('_', ' ')
    }

    /** V2.6.8-heynote: 方案 A 文件名（不含 `.md`）：`标题__<id前8位>`。 */
    internal fun schemeAFilename(title: String, noteId: String): String =
        "${sanitizeFilename(title)}__${noteId.take(SHORT_ID_LENGTH)}"

    /**
     * V2.6.8-heynote: 统一返回方案 A 命名 `标题__<id前8位>`；极端撞车时追加完整 ID。
     */
    fun getUniqueFilename(note: Note, usedFilenames: MutableSet<String>): String {
        val baseFilename = sanitizeFilename(note.title)
        val candidate = schemeAFilename(note.title, note.id)
        return if (usedFilenames.contains(candidate)) {
            val fullIdCandidate = "${baseFilename}__${note.id}"
            usedFilenames.add(fullIdCandidate)
            fullIdCandidate
        } else {
            usedFilenames.add(candidate)
            candidate
        }
    }

    /**
     * Finds all Markdown files in [mdUrl] whose YAML frontmatter carries [noteId].
     * Used when local note is deleted and title is unavailable.
     *
     * 🆕 v2.19.0: alle Treffer statt nur des ersten, ältere Versionen hinterließen Zwillinge.
     */
    suspend fun findAllByNoteId(webdav: WebDavClient, mdUrl: String, noteId: String): List<String> = withContext(ioDispatcher) {
        return@withContext try {
            Logger.d(TAG, "🔍 Scanning MD files for ID: $noteId")
            webdav.list(mdUrl)
                .filter { !it.isDirectory && it.name.endsWith(".md") }
                .filter { readFrontmatterId(webdav, mdUrl.trimEnd('/') + "/" + it.name) == noteId }
                .map { it.name }
                .also { Logger.d(TAG, "   Found ${it.size} MD file(s) for ID: $noteId") }
        } catch (e: Exception) {
            Logger.e(TAG, "Failed to scan MD files: ${e.message}")
            emptyList()
        }
    }

    /**
     * 🔧 v1.8.2: One-time cleanup of stale "/" directory at WebDAV root.
     */
    fun cleanupStaleRoot(webdav: WebDavClient, serverUrl: String) {
        try {
            val rootUrl = serverUrl.trimEnd('/')
            Logger.d(TAG, "   🔍 Scanning root for stale '/' directory")
            val rootResources = webdav.list(rootUrl)
            // 🔒 v2.14.0: Nur zählen, nicht auflisten. Das Elternverzeichnis der Sync-Ordner
            // gehört dem Nutzer und enthält Fremddateien, die der LogAnonymizer prinzipiell
            // nicht kennt — sie gingen beim Log-Export ungefiltert raus (Datenminimierung).
            Logger.d(
                TAG,
                "   🔍 Found ${rootResources.size} resources at root " +
                    "(${rootResources.count { it.isDirectory }} directories)"
            )
            val staleSlashDir = rootResources.find { res -> res.isDirectory && res.name == "/" }
            if (staleSlashDir != null) {
                Logger.w(
                    TAG,
                    "   🗑️ Found stale '/' directory at root (double-slash bug artifact): " +
                        staleSlashDir.href
                )
                try {
                    webdav.delete(rootUrl + staleSlashDir.path)
                    Logger.d(TAG, "   ✅ Deleted stale '/' directory at root")
                } catch (e: Exception) {
                    Logger.w(TAG, "   ⚠️ Could not delete stale '/' directory: ${e.message}")
                }
            } else {
                Logger.d(TAG, "   ℹ️ No stale '/' directory found at root (checked name field)")
            }
        } catch (e: Exception) {
            Logger.w(TAG, "   ⚠️ Root cleanup check failed: ${e.message}")
        }
    }

    // ─────────────────────────────────────────────────────────────
    // Private helpers
    // ─────────────────────────────────────────────────────────────

    /** V2.0-HeyNote: 基于 URL 哈希生成 MD 元数据缓存键（带 etag_md_ 前缀，自动随模式切换与换服清理）。 */
    private fun mdUrlMetaKey(fileUrl: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(fileUrl.toByteArray())
            .take(8)
            .joinToString("") { "%02x".format(it) }
        return "etag_md_meta_$digest"
    }

    /** V2.0-HeyNote: 组合规范化 ETag 与 Content-Length 作为服务端变更检测指纹。 */
    private fun buildServerMetaSignature(etag: String?, contentLength: Long): String {
        val normEtag = etag?.trim()?.removePrefix("W/")?.removePrefix("w/")?.trim('"').orEmpty()
        return "$normEtag|$contentLength"
    }

    private fun ensureMarkdownDirExists(webdav: WebDavClient, serverUrl: String) {
        if (connectionManager.markdownDirEnsured) return

        try {
            val mdUrl = urlBuilder.getMarkdownUrl(serverUrl)

            // 🔧 v2.2.1 (Issue #50): exists() may return HTTP 405 on bewCloud/some servers,
            // which WebDavClient throws as an IOException. Fallback: try list() — if it succeeds,
            // the directory exists. Identical pattern to WebDavSyncService.ensureMarkdownDirectoryExists().
            val dirExists = try {
                webdav.exists(mdUrl)
            } catch (e: java.io.IOException) {
                Logger.w(TAG, "⚠️ notes-md/ exists() check failed: ${e.message}, trying list()")
                try {
                    webdav.list(mdUrl)
                    true
                } catch (_: java.io.IOException) {
                    false
                }
            }

            if (!dirExists) {
                webdav.createDirectory(mdUrl)
                Logger.d(TAG, "📁 Created notes-md/ directory")
            }
            connectionManager.markdownDirEnsured = true
        } catch (e: Exception) {
            Logger.e(TAG, "Failed to create notes-md/: ${e.message}")
        }
    }
}
// Version: V2.6.8-heynote
