// Version: V2.2.0-heynote
package dev.dettmer.simplenotes.ui.settings

import android.app.Application
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.noteimport.NotesImportWizard
import dev.dettmer.simplenotes.noteimport.keep.conflict.ConflictStrategy
import dev.dettmer.simplenotes.security.AppLock
import dev.dettmer.simplenotes.security.PrivateMasterPasswordStore
import dev.dettmer.simplenotes.security.PrivateNoteCipher
import dev.dettmer.simplenotes.security.PrivateSpaceLock
import dev.dettmer.simplenotes.storage.AssetStore
import dev.dettmer.simplenotes.storage.NotesStorage
import dev.dettmer.simplenotes.sync.CertificateInfo
import dev.dettmer.simplenotes.sync.WebDavSyncService
import dev.dettmer.simplenotes.utils.AssetReferences
import dev.dettmer.simplenotes.utils.Constants
import dev.dettmer.simplenotes.utils.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * ViewModel des Einstellungs-Graphen und Kompositionspunkt der Domänen (Refactoring-Slice 1):
 * [server], [connection], [sync], [markdown], [backup], [debug], [appearance], [editor]. Jeder Screen greift
 * auf seine Domäne zu; hier bleiben nur die gemeinsamen Kanäle (Snackbar, Events), App-Sperre und
 * der Import-Assistent.
 */
class SettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = application.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
    private val notesStorage = NotesStorage(application)
    private val assetStore = AssetStore(application)

    // V2.0-HeyNote: 需求 15——本地笔记与附件存储实时统计数据
    data class LocalStorageStats(
        val totalNotes: Int = 0,
        val regularNotes: Int = 0,
        val privateNotes: Int = 0,
        val notesWithImages: Int = 0,
        val imageAttachmentCount: Int = 0,
        val totalSizeBytes: Long = 0L,
        val isLoading: Boolean = true
    ) {
        val totalSizeMbFormatted: String
            get() = String.format(java.util.Locale.US, "%.2f MB", totalSizeBytes / (1024.0 * 1024.0))
    }

    private val _storageStats = MutableStateFlow(LocalStorageStats())
    val storageStats: StateFlow<LocalStorageStats> = _storageStats.asStateFlow()

    fun refreshStorageStats() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val allNotes = notesStorage.loadAllNotes(forceReload = true)
                val nonTrashed = allNotes.filter { it.trashedAt == null }
                val regularCount = nonTrashed.count { !it.isPrivate }
                val privateCount = nonTrashed.count { it.isPrivate }
                val unlocked = PrivateSpaceLock.isUnlocked.value
                val notesWithImagesCount = nonTrashed.count { note ->
                    val inspectContent = if (note.isPrivate && unlocked) {
                        PrivateNoteCipher.decryptNoteForDisplay(note, isUnlocked = true).note.content
                    } else {
                        note.content
                    }
                    AssetReferences.extractAssetNames(inspectContent).isNotEmpty()
                }
                val assetFiles = assetStore.listAssets().filter { it.isFile }
                val notesFiles = notesStorage.getNotesDir().listFiles()?.filter { it.isFile }.orEmpty()
                val totalBytes = notesFiles.sumOf { it.length() } + assetFiles.sumOf { it.length() }
                _storageStats.value = LocalStorageStats(
                    totalNotes = nonTrashed.size,
                    regularNotes = regularCount,
                    privateNotes = privateCount,
                    notesWithImages = notesWithImagesCount,
                    imageAttachmentCount = assetFiles.size,
                    totalSizeBytes = totalBytes,
                    isLoading = false
                )
            } catch (e: Exception) {
                Logger.w(TAG, "Failed to calculate local storage stats: ${e.message}")
                _storageStats.value = _storageStats.value.copy(isLoading = false)
            }
        }
    }

    private val _events = MutableSharedFlow<SettingsEvent>()
    val events: SharedFlow<SettingsEvent> = _events.asSharedFlow()

    private val _showSnackbar = MutableSharedFlow<String>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val showSnackbar: SharedFlow<String> = _showSnackbar.asSharedFlow()

    private val ctx = SettingsContext(application, viewModelScope, prefs, _showSnackbar, _events)

    val server: ServerSettings = ServerSettings(ctx) { connection.checkServerStatus() }
    val connection: ServerConnection = ServerConnection(ctx, server::currentFullServerUrl) { server.offlineMode.value }
    val sync = SyncSettings(ctx)
    val markdown = MarkdownSettings(ctx) { server.offlineMode.value }
    val backup = BackupSettings(ctx, onSettingsRestored = ::reloadFromPrefs)
    val debug = DebugSettings(ctx)
    val appearance = AppearanceSettings(ctx)
    val editor = EditorSettings(ctx)

    // v2.10.0: App lock
    private val _appLockEnabled = MutableStateFlow(AppLock.isEnabled(application))
    val appLockEnabled: StateFlow<Boolean> = _appLockEnabled.asStateFlow()

    private val _appLockGraceMs = MutableStateFlow(AppLock.graceMillis(application))
    val appLockGraceMs: StateFlow<Long> = _appLockGraceMs.asStateFlow()

    fun setAppLockEnabled(on: Boolean) {
        AppLock.setEnabled(getApplication(), on)
        _appLockEnabled.value = on
    }

    fun setAppLockGraceMs(ms: Long) {
        AppLock.setGraceMillis(getApplication(), ms)
        _appLockGraceMs.value = ms
    }

    // ─── V2.2.0-heynote: 跨端私密主密码与 ENC_V1 → ENC_V2 一键升级 ─────────────

    data class PrivateEncryptionState(
        val isConfigured: Boolean = false,
        val totalPrivateCount: Int = 0,
        val legacyV1Count: Int = 0,
        val isBusy: Boolean = false
    )

    private val _privateEncryptionState = MutableStateFlow(
        PrivateEncryptionState(isConfigured = PrivateMasterPasswordStore.isConfigured(application))
    )
    val privateEncryptionState: StateFlow<PrivateEncryptionState> = _privateEncryptionState.asStateFlow()

    fun refreshPrivateEncryptionState() {
        viewModelScope.launch(Dispatchers.IO) {
            val allNotes = notesStorage.loadAllNotes(forceReload = true)
            val privateNotes = allNotes.filter { it.isPrivate && it.trashedAt == null }
            val v1Count = privateNotes.count { PrivateNoteCipher.noteHasV1Ciphertext(it) }
            _privateEncryptionState.value = _privateEncryptionState.value.copy(
                isConfigured = PrivateMasterPasswordStore.isConfigured(getApplication()),
                totalPrivateCount = privateNotes.size,
                legacyV1Count = v1Count
            )
        }
    }

    /**
     * 设置或修改跨端私密主密码（V2.2.0-heynote）。
     * - 修改时必须先校验旧密码，校验失败立即返回错误，绝不静默使用错误密钥。
     * - 修改成功后将所有已有 ENC_V2 私密笔记以新密码原子重加密并标记 PENDING 等待同步。
     */
    fun saveCrossDeviceMasterPassword(
        oldPassword: String?,
        newPassword: String,
        onComplete: (success: Boolean, message: String) -> Unit
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>()
            val alreadyConfigured = PrivateMasterPasswordStore.isConfigured(app)
            if (alreadyConfigured) {
                if (oldPassword.isNullOrEmpty() || !PrivateMasterPasswordStore.verifyPassword(oldPassword, app)) {
                    withContext(Dispatchers.Main) {
                        onComplete(false, "原跨端主密码不正确，请重试")
                    }
                    return@launch
                }
            }

            _privateEncryptionState.value = _privateEncryptionState.value.copy(isBusy = true)
            try {
                val notesToReencrypt = if (alreadyConfigured && !oldPassword.isNullOrEmpty()) {
                    PrivateMasterPasswordStore.unlockWithPassword(oldPassword, app)
                    val rawNotes = notesStorage.loadAllNotes(forceReload = true)
                        .filter { it.isPrivate && it.trashedAt == null }
                    rawNotes.mapNotNull { raw ->
                        val hasV2 = PrivateNoteCipher.isV2EncryptedPayload(raw.content) ||
                            raw.checklistItems?.any { PrivateNoteCipher.isV2EncryptedPayload(it.text) } == true
                        if (!hasV2) return@mapNotNull null
                        val decrypted = PrivateNoteCipher.decryptNoteForDisplay(raw, isUnlocked = true)
                        if (decrypted.decryptionError != null) {
                            throw IllegalStateException(decrypted.decryptionError.message)
                        }
                        decrypted.note
                    }
                } else {
                    emptyList()
                }

                if (!PrivateMasterPasswordStore.saveMasterPassword(newPassword, app)) {
                    throw IllegalStateException("保存跨端主密码失败")
                }
                PrivateSpaceLock.unlock()

                val newPwdBytes = newPassword.toByteArray(Charsets.UTF_8)
                try {
                    val now = System.currentTimeMillis()
                    for (plainNote in notesToReencrypt) {
                        val reencrypted = PrivateNoteCipher.encryptNoteWithV2Password(plainNote, newPwdBytes)
                            .copy(updatedAt = now, syncStatus = SyncStatus.PENDING)
                        notesStorage.saveNote(reencrypted)
                    }
                } finally {
                    java.util.Arrays.fill(newPwdBytes, 0)
                }

                refreshPrivateEncryptionState()
                val msg = if (alreadyConfigured) {
                    "跨端主密码已更新（已重加密 ${notesToReencrypt.size} 条私密笔记）"
                } else {
                    "跨端私密主密码已设置，新保存的私密笔记将使用 ENC_V2 加密"
                }
                showSnackbar(msg)
                withContext(Dispatchers.Main) { onComplete(true, msg) }
            } catch (e: Exception) {
                Logger.e(TAG, "Failed to save cross-device master password", e)
                val err = e.message ?: "设置主密码失败"
                withContext(Dispatchers.Main) { onComplete(false, err) }
            } finally {
                _privateEncryptionState.value = _privateEncryptionState.value.copy(isBusy = false)
            }
        }
    }

    /**
     * 一键将全部旧版 ENC_V1 私密笔记升级为跨端 ENC_V2 并标记 PENDING 同步至 NAS。
     */
    fun migrateLegacyV1NotesToV2(onComplete: (migrated: Int, failed: Int) -> Unit = { _, _ -> }) {
        viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>()
            if (!PrivateMasterPasswordStore.isConfigured(app)) {
                showSnackbar("请先设置跨端私密主密码")
                withContext(Dispatchers.Main) { onComplete(0, 0) }
                return@launch
            }
            val pwdBytes = PrivateMasterPasswordStore.getSessionPasswordBytes()
            if (pwdBytes == null) {
                showSnackbar("请先解锁私密空间后再执行升级")
                withContext(Dispatchers.Main) { onComplete(0, 0) }
                return@launch
            }

            _privateEncryptionState.value = _privateEncryptionState.value.copy(isBusy = true)
            var migrated = 0
            var failed = 0
            try {
                val rawPrivate = notesStorage.loadAllNotes(forceReload = true)
                    .filter { it.isPrivate && it.trashedAt == null && PrivateNoteCipher.noteHasV1Ciphertext(it) }
                val now = System.currentTimeMillis()
                for (raw in rawPrivate) {
                    val decrypted = PrivateNoteCipher.decryptNoteForDisplay(raw, isUnlocked = true)
                    if (decrypted.decryptionError != null) {
                        Logger.w(TAG, "Skipping V1→V2 migration for ${raw.id}: ${decrypted.decryptionError.message}")
                        failed++
                        continue
                    }
                    try {
                        val upgraded = PrivateNoteCipher.encryptNoteWithV2Password(decrypted.note, pwdBytes)
                            .copy(updatedAt = now, syncStatus = SyncStatus.PENDING)
                        notesStorage.saveNote(upgraded)
                        migrated++
                    } catch (e: Exception) {
                        Logger.e(TAG, "Failed to re-encrypt note ${raw.id} to ENC_V2", e)
                        failed++
                    }
                }
                refreshPrivateEncryptionState()
                val summary = if (failed == 0) {
                    "已将 $migrated 条旧版私密笔记升级为跨端 ENC_V2，下次同步生效"
                } else {
                    "已升级 $migrated 条，$failed 条解密失败已原样保留"
                }
                showSnackbar(summary)
                withContext(Dispatchers.Main) { onComplete(migrated, failed) }
            } finally {
                java.util.Arrays.fill(pwdBytes, 0)
                _privateEncryptionState.value = _privateEncryptionState.value.copy(isBusy = false)
            }
        }
    }

    /** Zeigt eine Snackbar über den SettingsNavHost-Collector an, auch aus Click-Handlern. */
    fun showSnackbar(message: String) = ctx.showSnackbar(message)

    /** v1.9.0: Nach einem Restore mit App-Einstellungen alle Domänen aus den Prefs neu lesen. */
    private fun reloadFromPrefs() {
        server.reloadFromPrefs()
        connection.reloadFromPrefs()
        sync.reloadFromPrefs()
        markdown.reloadFromPrefs()
        appearance.reloadFromPrefs()
        editor.reloadFromPrefs()
        Logger.d(TAG, "🔄 App settings reloaded from prefs after backup restore")
    }

    // ─── 🆕 Issue #21: Notes Import Wizard ─────────────────────────────────

    /** Scannt den Basis-Ordner des Servers (NICHT /notes/) nach importierbaren Dateien. */
    suspend fun scanWebDavForImport(): List<NotesImportWizard.ImportCandidate> = withContext(Dispatchers.IO) {
        try {
            val syncService = WebDavSyncService(getApplication())
            val webdav = syncService.getOrCreateWebDavClient() ?: return@withContext emptyList()
            val serverUrl = syncService.getServerUrl() ?: return@withContext emptyList()
            NotesImportWizard(notesStorage, getApplication()).scanWebDavFolder(webdav, serverUrl)
        } catch (e: Exception) {
            Logger.e(TAG, "Import scan failed: ${e.message}")
            emptyList()
        }
    }

    suspend fun importCandidates(
        candidates: List<NotesImportWizard.ImportCandidate>,
        strategy: ConflictStrategy = ConflictStrategy.SKIP
    ): NotesImportWizard.ImportSummary = withContext(Dispatchers.IO) {
        NotesImportWizard(notesStorage, getApplication()).importFiles(candidates, strategy)
    }

    /** Importiert lokale Dateien via Android Content-URI. */
    suspend fun importLocalFiles(
        uris: List<Uri>,
        strategy: ConflictStrategy = ConflictStrategy.SKIP
    ): NotesImportWizard.ImportSummary = withContext(Dispatchers.IO) {
        val wizard = NotesImportWizard(notesStorage, getApplication())
        val candidates = uris.mapNotNull { uri ->
            try {
                val name = queryColumn(uri, OpenableColumns.DISPLAY_NAME) { getString(it) } ?: "unknown.txt"
                NotesImportWizard.ImportCandidate(
                    name = name,
                    source = NotesImportWizard.ImportSource.LocalFile(uri),
                    size = queryColumn(uri, OpenableColumns.SIZE) { getLong(it) } ?: 0L,
                    modified = System.currentTimeMillis(),
                    fileType = wizard.detectFileType(name)
                )
            } catch (e: Exception) {
                Logger.w(TAG, "Cannot process URI $uri: ${e.message}")
                null
            }
        }
        wizard.importFiles(candidates, strategy)
    }

    private fun <T> queryColumn(uri: Uri, column: String, read: android.database.Cursor.(Int) -> T): T? =
        getApplication<Application>().contentResolver.query(uri, null, null, null, null)?.use {
            val index = it.getColumnIndex(column)
            if (it.moveToFirst() && index >= 0) it.read(index) else null
        }

    // ─── Typen der Screens ───────────────────────────────────────────────────

    /** Ergebnis einer Backup-/Restore-Aktion für die persistente Ergebniskarte. */
    data class BackupOutcome(val isSuccess: Boolean, val title: String, val detail: String?)

    sealed class ServerStatus {
        data object Unknown : ServerStatus()

        data object OfflineMode : ServerStatus() // 🌟 v1.6.0

        data object NotConfigured : ServerStatus()

        data object Checking : ServerStatus()

        data object Reachable : ServerStatus()

        data class Unreachable(val error: String?) : ServerStatus()

        data object CertificateProblem : ServerStatus() // 🆕 v2.21.0: antwortet, Zertifikat scheitert
    }

    /** Aktionen, die die Activity ausführen muss. */
    sealed class SettingsEvent {
        data object RestartNetworkMonitor : SettingsEvent()
    }

    /** v1.5.0: Fortschritt des Markdown-Erst-Exports. */
    data class MarkdownExportProgress(
        val current: Int,
        val total: Int,
        val isComplete: Boolean = false,
        val isChecking: Boolean = false // 🆕 v1.10.0: Server-Check-Phase (indeterminate)
    )

    enum class RemoteChangeKind { FOLDER, SERVER, BOTH }

    data class FolderChangePrompt(
        val kind: RemoteChangeKind,
        val oldLabel: String,
        val newLabel: String,
        val unsyncedCount: Int,
        val localOnlyCount: Int
    )

    /** 🆕 v2.21.0: Zertifikat aus dem Verbindungstest. [replacesTrusted] = dieser Host hatte schon einen Pin. */
    data class CertificatePrompt(val certificate: CertificateInfo, val replacesTrusted: Boolean)

    private companion object {
        const val TAG = "SettingsViewModel"
    }
}
// Version: V2.2.0-heynote
