// Version: V2.6.8-heynote
package dev.dettmer.simplenotes.sync

import android.content.SharedPreferences
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.security.PrivateNoteCipher
import dev.dettmer.simplenotes.storage.FolderStore
import dev.dettmer.simplenotes.storage.NotesStorage
import dev.dettmer.simplenotes.sync.parallel.UploadTaskResult
import dev.dettmer.simplenotes.sync.webdav.WebDavClient
import dev.dettmer.simplenotes.sync.webdav.WebDavException
import dev.dettmer.simplenotes.sync.webdav.etagsMatch
import dev.dettmer.simplenotes.utils.ActivityLog
import dev.dettmer.simplenotes.utils.Constants
import dev.dettmer.simplenotes.utils.Logger
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

/**
 * 🆕 v2.0.0: Extrahiert Upload-Logik aus WebDavSyncService.
 * Verantwortlich für Batch- und Einzel-Uploads von Notizen auf den WebDAV-Server.
 */
// Abbau: TECH_DEBT_ROADMAP.md §4 — LargeClass seit v2.19.0 (MD-Retry teilt syncMarkdownMirror mit dem Upload)
@Suppress("LongParameterList", "LargeClass") // Parameter spiegeln NoteDownloader — beide benötigen folderStore für Local-Only-Filter
internal class NoteUploader(
    private val prefs: SharedPreferences,
    private val storage: NotesStorage,
    private val eTagCache: ETagCache,
    private val urlBuilder: SyncUrlBuilder,
    private val ioDispatcher: CoroutineDispatcher,
    private val folderStore: FolderStore, // 🆕 v2.8.0 (Local-Only Folders)
    private val markdownExporter: ((WebDavClient, String, Note, Boolean, Boolean, Boolean, Boolean) -> Unit)? = null,
    // 🆕 v2.9.0 (Trash): löscht den Server-MD-Spiegel getrashter Notizen statt sie zu exportieren.
    private val markdownDeleter: ((WebDavClient, String, Note) -> Unit)? = null,
    // 🆕 v2.14.0 Self-Heal: 404/409 beim PUT heißt, das persistierte "notes/ existiert"-Flag ist stale.
    private val onMissingServerDir: () -> Unit = {},
    // 🆕 v2.14.0: Quelle der persistierten Dir-Flags. null in Tests, die den Flag-Pfad nicht brauchen.
    private val connectionManager: ConnectionManager? = null
) {
    companion object {
        private const val TAG = "NoteUploader"
        private const val ETAG_PREVIEW_LENGTH = 8
        private const val LOG_PREVIEW_IDS_MAX = 3

        /** 404 = Parent fehlt, 409 = Conflict (Parent-Collection existiert nicht). */
        private val MISSING_DIR_STATUS_CODES = setOf(404, 409)
    }

    /**
     * Upload aller lokalen Notizen mit Status LOCAL_ONLY oder PENDING.
     *
     * Optimierungen:
     * - Opt 1: Einmalige notes-md/ Exists-Prüfung statt N × exists()
     * - Opt 3: Parallelisierung mit Semaphore über alle Notizen
     * - Opt 4: Batch-E-Tag-Fetch per list(depth=1) nach allen Uploads
     * - Opt 5: Upload-Skip per Content-Hash
     */
    // Abbau: TECH_DEBT_ROADMAP.md §4 (Bestand, keinem Refactoring-Slice zugeordnet)
    @Suppress("NestedBlockDepth", "CyclomaticComplexMethod", "LongMethod")
    suspend fun uploadAll(
        webdav: WebDavClient,
        serverUrl: String,
        onProgress: (current: Int, total: Int, noteTitle: String) -> Unit = { _, _, _ -> },
        policy: UploadPolicy = UploadPolicy.TWO_WAY
    ): UploadBatchResult {
        val localNotes = storage.loadAllNotes()
        Logger.d(TAG, "📋 Primary Markdown upload channel active, uploadPolicy=$policy")

        // 🆕 v2.8.0 (Local-Only Folders): Notizen in "nur lokal"-Ordnern nie hochladen.
        // Case-insensitiver Vergleich — Ordnernamen sind im FolderStore case-insensitiv eindeutig.
        val localOnlyFolders = folderStore.getLocalOnlyFolderNames().map { it.lowercase() }.toSet()
        val pendingNotes = when (policy) {
            UploadPolicy.TWO_WAY -> localNotes.filter {
                (it.syncStatus == SyncStatus.LOCAL_ONLY || it.syncStatus == SyncStatus.PENDING) &&
                    it.folderName?.lowercase() !in localOnlyFolders
            }
            // 单向仅上传：检查全部本地非回收站、非“仅本地文件夹”笔记，确保新服务器或强制覆盖场景不会漏传
            UploadPolicy.UPLOAD_ONLY_NEW_ONLY,
            UploadPolicy.UPLOAD_ONLY_SAVE_COPY_ON_CONFLICT,
            UploadPolicy.UPLOAD_ONLY_OVERWRITE_SERVER -> localNotes.filter {
                it.trashedAt == null &&
                    it.folderName?.lowercase() !in localOnlyFolders
            }
        }
        val totalToUpload = pendingNotes.size

        if (totalToUpload == 0) {
            Logger.d(TAG, "⏭️ No notes to upload")
            return UploadBatchResult(uploadedCount = 0, markdownExportedNoteIds = emptySet())
        }

        // V2.1-HeyNote: 仅确保 notes-md/ 目录及必要子目录存在，不再创建/写入冗余 .json 通道
        val markdownDirExists: Boolean = if (connectionManager?.markdownDirEnsured != true) {
            try {
                val mdUrl = urlBuilder.getMarkdownUrl(serverUrl)
                val exists = webdav.exists(mdUrl)
                if (!exists) {
                    webdav.createDirectory(mdUrl)
                    Logger.d(TAG, "📁 Created notes-md/ directory (primary channel)")
                }
                connectionManager?.markdownDirEnsured = true
                true
            } catch (e: Exception) {
                Logger.w(TAG, "⚠️ notes-md/ check failed, falling back to per-note check: ${e.message}")
                false
            }
        } else {
            true
        }

        // V2.1-HeyNote: 仅在双向同步下抓取 notes-md/ 远端 ETag 快照用于上传前冲突保护
        val serverSnapshot = if (policy == UploadPolicy.TWO_WAY) {
            fetchMdServerSnapshot(
                webdav = webdav,
                serverUrl = serverUrl,
                pendingNotes = pendingNotes
            )
        } else {
            MdServerSnapshot()
        }

        Logger.d(TAG, "🚀 Starting parallel Markdown upload: $totalToUpload notes")

        val maxParallelSetting = prefs.getInt(
            Constants.KEY_MAX_PARALLEL_CONNECTIONS,
            Constants.DEFAULT_MAX_PARALLEL_CONNECTIONS
        )
        val maxParallel = maxParallelSetting.coerceAtMost(Constants.MAX_PARALLEL_UPLOADS_CAP)
        val semaphore = Semaphore(maxParallel)
        val completedCount = AtomicInteger(0)

        // 🔒 串行保护同名 .md 文件解析与上传，防止并发重名覆盖
        val mdExportMutex = Mutex()
        val mdFailed = ConcurrentHashMap<String, Exception>()

        val results: List<UploadTaskResult> = coroutineScope {
            val jobs = pendingNotes.map { note ->
                async(ioDispatcher) {
                    semaphore.withPermit {
                        val result = uploadSingle(
                            webdav = webdav,
                            serverUrl = serverUrl,
                            note = note,
                            markdownDirExists = markdownDirExists,
                            mdExportMutex = mdExportMutex,
                            mdFailed = mdFailed,
                            serverSnapshot = serverSnapshot,
                            policy = policy
                        )

                        val completed = completedCount.incrementAndGet()
                        onProgress(completed, totalToUpload, note.title)

                        result
                    }
                }
            }

            jobs.awaitAll()
        }

        val successCount = results.count { it is UploadTaskResult.Success }
        val failureCount = results.count { it is UploadTaskResult.Failure }
        val skippedCount = results.count { it is UploadTaskResult.Skipped }
        val conflictCount = results.count { it is UploadTaskResult.Conflict }
        Logger.d(
            TAG,
            "📊 Markdown upload complete: $successCount success, $failureCount failed, " +
                "$skippedCount skipped, $conflictCount conflicts"
        )

        val successes = results.filterIsInstance<UploadTaskResult.Success>()
        val successfulNoteIds = successes.map { it.noteId }.toSet()

        if (successfulNoteIds.isNotEmpty()) {
            val hashUpdates = mutableMapOf<String, String?>()
            for (noteId in successfulNoteIds) {
                val note = pendingNotes.find { it.id == noteId }
                if (note != null) {
                    hashUpdates["content_hash_$noteId"] = computeContentHash(note)
                }
            }
            if (hashUpdates.isNotEmpty()) {
                eTagCache.batchUpdate(hashUpdates)
            }
        }

        val mdExportedIds = results
            .filterIsInstance<UploadTaskResult.Success>()
            .filter { it.markdownExported }
            .map { it.noteId }
            .toSet()

        if (mdExportedIds.isNotEmpty()) {
            Logger.d(
                TAG,
                "📝 Markdown uploaded for ${mdExportedIds.size} notes: ${mdExportedIds.take(LOG_PREVIEW_IDS_MAX)}"
            )
        }

        return UploadBatchResult(
            uploadedCount = successCount,
            markdownExportedNoteIds = mdExportedIds,
            conflictCount = conflictCount,
            markdownFailed = mdFailed.toMap(),
            failedCount = failureCount
        )
    }

    /**
     * 🆕 v2.19.0: MD-Kopien nachziehen, deren Export in einem früheren Sync scheiterte.
     *
     * Ohne das exportierte erst die nächste Änderung an der Notiz wieder — bis dahin fehlte die
     * Kopie auf dem Server. Kein Request für IDs, die dieser Zyklus ohnehin anders erledigt:
     * - Notiz weg, in einem Local-only-Ordner oder serverseitig gelöscht → fällt raus.
     * - Lokale Fassung noch nicht oben (PENDING/CONFLICT/LOCAL_ONLY) → bleibt stehen. Der nächste
     *   Upload exportiert sie; ein Export jetzt gäbe eine MD-Kopie, die der Server-JSON vorausläuft.
     */
    suspend fun retryMarkdownMirrors(webdav: WebDavClient, serverUrl: String, ids: Set<String>): MarkdownRetryResult {
        if (ids.isEmpty()) return MarkdownRetryResult()
        val notes = storage.loadAllNotes().associateBy { it.id }
        val localOnlyFolders = folderStore.getLocalOnlyFolderNames().map { it.lowercase() }.toSet()
        val markdownDirExists = connectionManager?.markdownDirEnsured == true
        val mutex = Mutex()
        val exported = mutableSetOf<String>()
        val failed = mutableMapOf<String, Exception>()
        val carriedOver = mutableSetOf<String>()

        for (id in ids) {
            val note = notes[id]?.takeIf { it.folderName?.lowercase() !in localOnlyFolders } ?: continue
            when (note.syncStatus) {
                SyncStatus.DELETED_ON_SERVER -> Unit
                SyncStatus.PENDING, SyncStatus.CONFLICT, SyncStatus.LOCAL_ONLY -> carriedOver += id
                SyncStatus.SYNCED -> if (syncMarkdownMirror(webdav, serverUrl, note, markdownDirExists, mutex, failed)) {
                    exported += id
                }
            }
        }
        Logger.d(TAG, "🔁 MD retry: ${exported.size} exported, ${failed.size} failed, ${carriedOver.size} carried over")
        return MarkdownRetryResult(exported, failed, carriedOver)
    }

    /**
     * 🆕 v1.9.0: Upload einer einzelnen Notiz für parallele Ausführung.
     *
     * Optimierungen:
     * - Opt 3: Status-Rückschreiben über setStatusUnlessChangedLocally (serialisiert im Storage)
     * - Opt 3: Retry mit Exponential Backoff
     * - Opt 5: Upload-Skip per Content-Hash
     * - Opt 6: MD-Upload-Skip per Content-Hash (in exportToMarkdown)
     *
     * @return UploadTaskResult mit Erfolgs-/Fehler-Info
     */
    // Trash-Zustand wird schon lokal geloggt (TrashManager) — hier nur echte Content-Uploads.
    private fun logUpload(note: Note) {
        if (note.isTrashed) return
        ActivityLog.log(ActivityLog.Op.UPLOAD, ActivityLog.Src.LOCAL, id = note.id, title = note.title, folder = note.folderName)
    }

    private suspend fun uploadSingle(
        webdav: WebDavClient,
        serverUrl: String,
        note: Note,
        markdownDirExists: Boolean,
        mdExportMutex: Mutex,
        mdFailed: MutableMap<String, Exception>,
        serverSnapshot: MdServerSnapshot,
        policy: UploadPolicy = UploadPolicy.TWO_WAY
    ): UploadTaskResult {
        val maxRetries = 2
        val retryDelayMs = 500L
        var lastError: Throwable? = null
        var onDisk = note

        repeat(maxRetries + 1) { attempt ->
            try {
                val cachedMdETag = eTagCache.getMdETag(note.id)

                if (policy == UploadPolicy.TWO_WAY) {
                    preflightMd(webdav, note, cachedMdETag, serverSnapshot)?.let { return it }
                }

                val encryptedNote = if (note.isPrivate) PrivateNoteCipher.encryptNote(note) else note
                val noteToUpload = encryptedNote.copy(syncStatus = SyncStatus.SYNCED)

                Logger.d(TAG, "   📤 Uploading MD: ${note.title} (${note.id}) [attempt ${attempt + 1}]")
                var didExportMarkdown = false
                mdExportMutex.withLock {
                    if (noteToUpload.isTrashed) {
                        markdownDeleter?.invoke(webdav, serverUrl, noteToUpload)
                        Logger.d(TAG, "   🗑️ MD deleted (trashed): ${noteToUpload.title}")
                    } else {
                        val exporter = markdownExporter
                            ?: throw IOException("Markdown exporter not configured")
                        exporter.invoke(
                            webdav,
                            serverUrl,
                            noteToUpload,
                            markdownDirExists,
                            policy == UploadPolicy.UPLOAD_ONLY_OVERWRITE_SERVER,
                            policy == UploadPolicy.UPLOAD_ONLY_NEW_ONLY,
                            policy == UploadPolicy.UPLOAD_ONLY_SAVE_COPY_ON_CONFLICT
                        )
                        didExportMarkdown = true
                        Logger.d(TAG, "   ✅ MD upload successful: ${noteToUpload.title}")
                    }
                }

                mdFailed.remove(note.id)
                onDisk = setStatusUnlessChangedLocally(onDisk, SyncStatus.SYNCED)
                logUpload(noteToUpload)

                return UploadTaskResult.Success(
                    noteId = note.id,
                    etag = eTagCache.getMdETag(note.id),
                    markdownExported = didExportMarkdown
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                Logger.w(TAG, "⚠️ MD upload failed ${note.id} (attempt ${attempt + 1}): ${e.message}")

                if (attempt < maxRetries) {
                    delay(retryDelayMs * (attempt + 1))
                }
            }
        }

        Logger.e(TAG, "❌ MD upload failed after ${maxRetries + 1} attempts: ${note.id}")
        val failureEx = (lastError as? Exception) ?: Exception(lastError?.message ?: "Unknown upload error")
        mdFailed[note.id] = failureEx
        healServerDirFlagIfMissing(lastError)
        try {
            setStatusUnlessChangedLocally(onDisk, SyncStatus.PENDING)
        } catch (e: Exception) {
            Logger.w(TAG, "Failed to mark note as PENDING: ${e.message}")
        }
        return UploadTaskResult.Failure(note.id, failureEx)
    }

    /**
     * V2.1-HeyNote: 上传前预检（基于 notes-md/ 的内容哈希与 ETag 冲突检测）。
     */
    private suspend fun preflightMd(
        webdav: WebDavClient,
        note: Note,
        cachedMdETag: String?,
        serverSnapshot: MdServerSnapshot
    ): UploadTaskResult? {
        if (!note.isTrashed) {
            val currentHash = computeContentHash(note)
            val cachedHash = prefs.getString("content_hash_${note.id}", null)
            if (currentHash == cachedHash && cachedMdETag != null) {
                Logger.d(
                    TAG,
                    "   ⏭️ Skipping ${note.id} (content unchanged, hash=${currentHash.take(ETAG_PREVIEW_LENGTH)})"
                )
                if (note.syncStatus != SyncStatus.SYNCED) {
                    setStatusUnlessChangedLocally(note, SyncStatus.SYNCED)
                }
                return UploadTaskResult.Skipped(noteId = note.id, reason = "Content unchanged (hash match)")
            }
        }

        if (isMdStaleAgainstServer(note, cachedMdETag, serverSnapshot)) {
            // V2.3.0-heynote: 60 秒跨设备并发冲突窗口 — 读取远端 .md 的 device 与 updated 时间戳判定：
            // 仅当跨设备且时间差 <= 60s 才标记 CONFLICT；否则按最新时间戳（LWW）自动覆盖。
            val rememberedUrl = eTagCache.getMdPath(note.id)
            if (rememberedUrl != null) {
                try {
                    val remoteMd = webdav.get(rememberedUrl).use { it.bufferedReader().readText() }
                    val remoteNote = Note.fromMarkdown(remoteMd)
                    if (MarkdownSyncManager.isFrontmatterDeleted(remoteMd)) {
                        val remoteDeleteTs = MarkdownSyncManager.frontmatterDeletedAt(remoteMd)
                            ?: remoteNote?.updatedAt ?: 0L
                        if (remoteDeleteTs >= note.updatedAt) {
                            Logger.d(TAG, "   ⏭️ Deferring upload for ${note.id}: remote soft-deleted (deleted: true)")
                            return UploadTaskResult.Skipped(noteId = note.id, reason = "Remote soft-deleted")
                        }
                        return null
                    }
                    if (remoteNote != null) {
                        val isConcurrentConflict = MarkdownSyncManager.isCrossDeviceConcurrentConflict(
                            localDeviceId = note.deviceId,
                            remoteDeviceId = remoteNote.deviceId,
                            localUpdatedAtMs = note.updatedAt,
                            remoteUpdatedAtMs = remoteNote.updatedAt
                        )
                        if (isConcurrentConflict) {
                            return markConflict(note, why = "cross_device_60s_conflict")
                        }
                        if (remoteNote.updatedAt > note.updatedAt) {
                            Logger.d(
                                TAG,
                                "   ⏭️ Deferring upload for ${note.id}: remote is newer (LWW, " +
                                    "remote=${remoteNote.updatedAt} > local=${note.updatedAt})"
                            )
                            return UploadTaskResult.Skipped(noteId = note.id, reason = "Remote newer (LWW)")
                        }
                        Logger.d(
                            TAG,
                            "   ⬆️ Local is newer or same-device (LWW, local=${note.updatedAt} >= remote=${remoteNote.updatedAt}): " +
                                "proceeding to upload ${note.id}"
                        )
                        return null
                    }
                } catch (e: Exception) {
                    Logger.w(TAG, "   ⚠️ Could not inspect remote MD for 60s conflict check (${note.id}): ${e.message}")
                }
            }
            return markConflict(note, why = "server_etag_changed")
        }
        return null
    }

    private data class MdServerSnapshot(
        val etagsByUrl: Map<String, String?> = emptyMap(),
        val listedFolders: Set<String?> = emptySet()
    )

    private fun fetchMdServerSnapshot(
        webdav: WebDavClient,
        serverUrl: String,
        pendingNotes: List<Note>
    ): MdServerSnapshot {
        val foldersToCheck = pendingNotes
            .filter { !eTagCache.getMdETag(it.id).isNullOrBlank() && !eTagCache.getMdPath(it.id).isNullOrBlank() }
            .map { it.folderName }
            .toSet()
        if (foldersToCheck.isEmpty()) return MdServerSnapshot()

        val etagsByUrl = mutableMapOf<String, String?>()
        val listed = mutableSetOf<String?>()
        for (folder in foldersToCheck) {
            val folderUrl = urlBuilder.getMarkdownFolderUrl(serverUrl, folder).trimEnd('/') + "/"
            val resources = try {
                webdav.listOrNull(folderUrl).orEmpty()
            } catch (e: Exception) {
                Logger.w(TAG, "⚠️ Pre-upload MD listing failed for folder=$folder: ${e.message}")
                null
            } ?: continue
            listed.add(folder)
            for (resource in resources) {
                if (resource.isDirectory || !resource.name.endsWith(".md")) continue
                etagsByUrl["$folderUrl${resource.name}"] = resource.etag
            }
        }
        Logger.d(TAG, "🔍 Pre-upload MD snapshot: ${etagsByUrl.size} file(s) in ${listed.size} folder(s)")
        return MdServerSnapshot(etagsByUrl, listed)
    }

    private fun isMdStaleAgainstServer(
        note: Note,
        cachedMdETag: String?,
        snapshot: MdServerSnapshot
    ): Boolean {
        if (cachedMdETag.isNullOrBlank()) return false
        if (note.folderName !in snapshot.listedFolders) return false
        val rememberedUrl = eTagCache.getMdPath(note.id) ?: return false
        val serverETag = snapshot.etagsByUrl[rememberedUrl] ?: return false
        return !etagsMatch(serverETag, cachedMdETag)
    }

    /**
     * MD-Spiegel der Notiz nachziehen (optional, Opt 6: Skip via MD-Hash in exportToMarkdown).
     *
     * 🔒 v1.9.0 (Bug B): Der Mutex serialisiert den MD-Export gegen die Race Condition bei
     * gleichen Titeln — `exists` + `put` müssen atomar sein.
     *
     * @return `true`, wenn tatsächlich exportiert wurde (für die Import-Exclusion, v1.11.0).
     */
    private suspend fun syncMarkdownMirror(
        webdav: WebDavClient,
        serverUrl: String,
        note: Note,
        markdownDirExists: Boolean,
        mdExportMutex: Mutex,
        mdFailed: MutableMap<String, Exception>,
        forceExport: Boolean = false,
        skipIfExistsOnServer: Boolean = false
    ): Boolean = mdExportMutex.withLock {
        try {
            if (note.isTrashed) {
                // 🆕 v2.9.0 (Trash): MD-Export überspringen, Server-MD stattdessen löschen.
                markdownDeleter?.invoke(webdav, serverUrl, note)
                Logger.d(TAG, "   🗑️ MD deleted (trashed): ${note.title}")
                false
            } else {
                markdownExporter?.invoke(webdav, serverUrl, note, markdownDirExists, forceExport, skipIfExistsOnServer, false)
                Logger.d(TAG, "   📝 MD exported: ${note.title}")
                true
            }
        } catch (e: Exception) {
            Logger.e(TAG, "MD-Export/-Delete failed for ${note.id}: ${e.message}")
            mdFailed[note.id] = e
            false
        }
    }

    /**
     * 🆕 v2.16.0: Die Server-Fassung ist neuer als die, auf der diese Änderung aufsetzt.
     * Lokale Fassung behalten und markieren — der Nutzer entscheidet (siehe Konflikt-Dialog).
     */
    private suspend fun markConflict(note: Note, why: String = "if_match_412"): UploadTaskResult {
        Logger.w(TAG, "   ⚠️ Conflict on upload ($why): ${note.id} — server copy differs")
        if (note.syncStatus != SyncStatus.CONFLICT) {
            setStatusUnlessChangedLocally(note, SyncStatus.CONFLICT)
            ActivityLog.log(
                ActivityLog.Op.CONFLICT,
                ActivityLog.Src.LOCAL,
                id = note.id,
                title = note.title,
                folder = note.folderName,
                why = why
            )
        }
        return UploadTaskResult.Conflict(note.id)
    }

    /**
     * Setzt den Status nur, wenn auf der Platte noch die Fassung liegt, mit der dieser Upload
     * gestartet ist ([snapshot]). Zwischen Schnappschuss und Rückschreiben liegen Requests: hat der
     * Editor in der Zeit gespeichert, bliebe sonst der alte Schnappschuss stehen, die neuere Fassung
     * wäre lokal weg und ginge als SYNCED auch nie hoch. Sie behält ihren eigenen Status und geht
     * mit dem nächsten Sync hoch. Eine inzwischen gelöschte Notiz entsteht nicht wieder.
     *
     * @return die geschriebene Fassung, sonst unverändert [snapshot].
     */
    private suspend fun setStatusUnlessChangedLocally(snapshot: Note, status: SyncStatus): Note {
        val written = storage.updateNote(snapshot.id) { onDisk ->
            onDisk.copy(syncStatus = status).takeIf {
                onDisk.updatedAt == snapshot.updatedAt && onDisk.syncStatus == snapshot.syncStatus
            }
        }
        if (written == null) Logger.d(TAG, "   ⏭️ ${snapshot.id} changed locally meanwhile, keeping that version")
        return written ?: snapshot
    }

    /**
     * 🆕 v2.14.0 Self-Heal: 404/409 vom PUT heißt "Zielverzeichnis fehlt". Hier gezielt auf
     * [WebDavException] prüfen, nicht auf IOException — die erbt davon, und ein Timeout darf
     * das persistierte Flag nicht löschen.
     */
    private fun healServerDirFlagIfMissing(error: Throwable?) {
        if (error is WebDavException && error.statusCode in MISSING_DIR_STATUS_CODES) {
            Logger.d(TAG, "🔄 Server dir flag cleared (PUT → ${error.statusCode})")
            onMissingServerDir()
        }
    }

    /**
     * 🆕 v1.9.0 (Opt 5): Berechnet SHA-256-Hash des JSON-Inhalts einer Notiz.
     *
     * Verwendet den serialisierten JSON-String (nicht den Rohinhalt),
     * damit Strukturänderungen (z.B. neues Feld) erkannt werden.
     * SyncStatus wird auf SYNCED normalisiert, damit der Hash unabhängig
     * vom aktuellen syncStatus ist.
     *
     * Sichtbarkeit `internal` für Testbarkeit aus dem test-Source-Set.
     *
     * @param note Die Notiz
     * @return Hex-String des SHA-256-Hash (64 Zeichen)
     */
    internal fun computeContentHash(note: Note): String {
        val normalizedNote = note.copy(syncStatus = SyncStatus.SYNCED)
        val jsonBytes = normalizedNote.toJson().toByteArray()
        val digest = MessageDigest.getInstance("SHA-256").digest(jsonBytes)
        return digest.joinToString("") { "%02x".format(it) }
    }
}
// Version: V2.6.8-heynote
