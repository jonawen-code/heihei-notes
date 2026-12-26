// Version: V2.6.8-heynote
package dev.dettmer.simplenotes.ui.settings

import android.content.Context
import android.os.PowerManager
import androidx.core.content.edit
import dev.dettmer.simplenotes.R
import dev.dettmer.simplenotes.backup.RestoreMode
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.storage.NotesStorage
import dev.dettmer.simplenotes.sync.SyncMode
import dev.dettmer.simplenotes.sync.SyncUrlBuilder
import dev.dettmer.simplenotes.sync.VaultSignature
import dev.dettmer.simplenotes.sync.WebDavSyncService
import dev.dettmer.simplenotes.utils.ActivityLog
import dev.dettmer.simplenotes.ui.settings.SettingsViewModel.FolderChangePrompt
import dev.dettmer.simplenotes.ui.settings.SettingsViewModel.RemoteChangeKind
import dev.dettmer.simplenotes.ui.settings.SettingsViewModel.RemoteChangeMode
import dev.dettmer.simplenotes.utils.Constants
import dev.dettmer.simplenotes.utils.CredentialStore
import dev.dettmer.simplenotes.utils.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Server-Screen: Adresse, Zugangsdaten, Sync-Ordner, Offline-Modus, Verbindungstest und das
 * Bestätigen eines Wechsels des Remote-Ziels (Server und/oder Ordner).
 *
 * Eingaben gehen sofort in die Prefs ([WebDavSyncService] liest sie dort), das Remote-Ziel gilt aber
 * erst nach [requestRemoteChangeDecision] und einer Entscheidung im Dialog als bestätigt.
 * Verbindungstest und Status liegen in [ServerConnection].
 */
class ServerSettings(
    private val ctx: SettingsContext,
    private val onOfflineModeChanged: () -> Unit
) {
    private val prefs = ctx.prefs
    private val ioDispatcher = Dispatchers.IO
    private val notesStorage = NotesStorage(ctx.app)

    // 🔧 v1.7.0 / 🆕 v2.12.0: Zuletzt bestätigtes Remote-Ziel. Verhindert falsche "Server
    // geändert"-Meldungen während des Tippens; remoteTargetChangePending beobachtet es.
    private val confirmedServerUrl = MutableStateFlow(prefs.getString(Constants.KEY_SERVER_URL, "").orEmpty())
    private val confirmedSyncFolderName = MutableStateFlow(readSyncFolderName())

    private val storedUrl = prefs.getString(Constants.KEY_SERVER_URL, "").orEmpty()

    // 🌟 v1.6.0: Protokoll und Host getrennt; editierbar ist nur der Host.
    private val _isHttps = MutableStateFlow(storedUrl.startsWith("https://"))
    val isHttps: StateFlow<Boolean> = _isHttps.asStateFlow()

    private val _serverHost = MutableStateFlow(extractHostFromUrl(storedUrl))
    val serverHost: StateFlow<String> = _serverHost.asStateFlow()

    val serverUrl: StateFlow<String> = combine(_isHttps, _serverHost) { https, host ->
        fullUrl(https, host)
    }.stateIn(ctx.scope, SharingStarted.Eagerly, storedUrl)

    private val _username = MutableStateFlow(CredentialStore.getUsername(ctx.app).orEmpty())
    val username: StateFlow<String> = _username.asStateFlow()

    private val _password = MutableStateFlow(CredentialStore.getPassword(ctx.app).orEmpty())
    val password: StateFlow<String> = _password.asStateFlow()

    // V2.5.0-heynote: AI 问笔记服务地址（heynote-web-editor）与可选 Web 访问密码
    private val _aiServerUrl = MutableStateFlow(prefs.getString(Constants.KEY_AI_SERVER_URL, "").orEmpty())
    val aiServerUrl: StateFlow<String> = _aiServerUrl.asStateFlow()

    private val _aiWebPassword = MutableStateFlow(prefs.getString(Constants.KEY_AI_WEB_PASSWORD, "").orEmpty())
    val aiWebPassword: StateFlow<String> = _aiWebPassword.asStateFlow()

    fun updateAiServerUrl(url: String) {
        val cleaned = url.trim()
        _aiServerUrl.value = cleaned
        prefs.edit { putString(Constants.KEY_AI_SERVER_URL, cleaned) }
        dev.dettmer.simplenotes.rag.RagApiClient.clearSessionCookie()
    }

    fun updateAiWebPassword(password: String) {
        _aiWebPassword.value = password
        prefs.edit { putString(Constants.KEY_AI_WEB_PASSWORD, password) }
        dev.dettmer.simplenotes.rag.RagApiClient.clearSessionCookie()
    }

    /**
     * 🆕 v2.17.0: Der KeyStore konnte die Zugangsdaten nicht verschlüsseln, sie liegen im Klartext
     * in einer (backup-ausgeschlossenen) Datei. Treibt die dauerhafte Warnzeile im Server-Screen.
     */
    private val _credentialsUnencrypted = MutableStateFlow(CredentialStore.isStoredUnencrypted(ctx.app))
    val credentialsUnencrypted: StateFlow<Boolean> = _credentialsUnencrypted.asStateFlow()

    // 🌟 v1.6.0: Default an für neue Nutzer (kein Server), aus für bestehende (Server konfiguriert)
    private val _offlineMode = MutableStateFlow(
        if (prefs.contains(Constants.KEY_OFFLINE_MODE)) {
            prefs.getBoolean(Constants.KEY_OFFLINE_MODE, Constants.DEFAULT_OFFLINE_MODE)
        } else {
            !hasExistingServerConfig()
        }
    )
    val offlineMode: StateFlow<Boolean> = _offlineMode.asStateFlow()

    val isServerConfigured: StateFlow<Boolean> = combine(offlineMode, serverUrl) { offline, url ->
        !offline && url.isNotEmpty()
    }.stateIn(ctx.scope, SharingStarted.Eagerly, initialValue = !_offlineMode.value && serverUrl.value.isNotEmpty())

    // 🆕 v1.9.0: Configurable WebDAV Sync Folder
    private val _syncFolderName = MutableStateFlow(readSyncFolderName())
    val syncFolderName: StateFlow<String> = _syncFolderName.asStateFlow()

    /**
     * Markdown-Ordner für die Anzeige, mit derselben Logik wie der Sync. Vorher selbst
     * zusammengesetzt: `dav//notes-md` bei Slash am Ende, `notes/notes-md` bei URL auf den Ordner.
     * Der Ordnername kommt aus den Prefs, `_syncFolderName` löst nur die Neuberechnung aus.
     */
    val markdownFolderUrl: StateFlow<String> = combine(serverUrl, _syncFolderName) { url, _ ->
        SyncUrlBuilder(prefs).getMarkdownUrl(url)
    }.stateIn(ctx.scope, SharingStarted.Eagerly, SyncUrlBuilder(prefs).getMarkdownUrl(storedUrl))

    private val _showBatteryOptimizationDialog = MutableStateFlow(false)
    val showBatteryOptimizationDialog: StateFlow<Boolean> = _showBatteryOptimizationDialog.asStateFlow()

    // 🆕 v2.12.0: Remote-Ziel (Ordner + Server) geändert? Bestätigungsdialog per Zurück-Intercept.
    // serverChanged nur „echt" bei bestehender Verbindung (siehe isServerReallyChanged).
    val remoteTargetChangePending: StateFlow<Boolean> = combine(
        _syncFolderName,
        confirmedSyncFolderName,
        _serverHost,
        _isHttps,
        confirmedServerUrl
    ) { folder, confirmedFolder, host, https, confirmedServer ->
        // Ohne je bestätigte Verbindung gibt es kein Remote-Notizset, von dem man wechseln könnte.
        val folderChanged = confirmedServer.isNotEmpty() &&
            folder.ifEmpty { Constants.DEFAULT_SYNC_FOLDER_NAME } != confirmedFolder
        folderChanged || isServerReallyChanged(confirmedServer, fullUrl(https, host))
    }.stateIn(ctx.scope, SharingStarted.Eagerly, false)

    private val _folderChangePrompt = MutableStateFlow<FolderChangePrompt?>(null)
    val folderChangePrompt: StateFlow<FolderChangePrompt?> = _folderChangePrompt.asStateFlow()

    // 🆕 v2.11.0: Ordnerwechsel läuft noch: Dialog bleibt offen, Navigation wartet auf Completion
    private val _folderChangeInProgress = MutableStateFlow(false)
    val folderChangeInProgress: StateFlow<Boolean> = _folderChangeInProgress.asStateFlow()

    // V2.4.0-heynote: 全新安装/清数据后首次同步强引导对话框状态
    private val _showFirstSyncGuide = MutableStateFlow(false)
    val showFirstSyncGuide: StateFlow<Boolean> = _showFirstSyncGuide.asStateFlow()

    fun isFirstTimeServerSetup(): Boolean {
        val lastSync = prefs.getLong("last_sync_timestamp", 0L)
        return !_offlineMode.value && lastSync == 0L && isServerConfigured.value
    }

    fun promptFirstSyncGuideIfNeeded(): Boolean {
        if (!isFirstTimeServerSetup()) return false
        _showFirstSyncGuide.value = true
        return true
    }

    fun dismissFirstSyncGuide() {
        _showFirstSyncGuide.value = false
    }

    /**
     * V2.4.0-heynote: 首次同步强引导主操作——临时切换为 DOWNLOAD_ONLY + 覆盖本地，
     * 立即执行首次全量拉取，拉取完成后自动切回 TWO_WAY 双向同步。
     */
    fun runFirstSyncDownloadOverwriteLocal(onComplete: () -> Unit = {}) {
        val newFolder = _syncFolderName.value.ifEmpty { Constants.DEFAULT_SYNC_FOLDER_NAME }
        val newServerUrl = currentFullServerUrl()
        _folderChangeInProgress.value = true
        ctx.scope.launch {
            try {
                prefs.edit {
                    putString(Constants.KEY_SYNC_MODE, SyncMode.DOWNLOAD_ONLY.prefValue)
                    putBoolean(Constants.KEY_SYNC_DOWNLOAD_OVERWRITE_LOCAL, true)
                }
                val syncService = WebDavSyncService(ctx.app)
                val result = withContext(ioDispatcher) {
                    syncService.syncNotes(ActivityLog.Trigger.SETTINGS)
                }
                if (result.isSuccess) {
                    confirmedSyncFolderName.value = newFolder
                    confirmedServerUrl.value = newServerUrl
                    _showFirstSyncGuide.value = false
                    ctx.toast(ctx.string(R.string.first_sync_guide_download_done, result.downloadedCount))
                    onComplete()
                } else {
                    ctx.toast(ctx.string(R.string.toast_error, result.errorMessage.orEmpty()))
                }
            } finally {
                // V2.6.8-heynote: 无论成功或异常，必须同时复位同步模式与一次性覆盖开关，杜绝残留导致后续误删本地笔记
                prefs.edit {
                    putString(Constants.KEY_SYNC_MODE, SyncMode.TWO_WAY.prefValue)
                    putBoolean(Constants.KEY_SYNC_DOWNLOAD_OVERWRITE_LOCAL, false)
                }
                _folderChangeInProgress.value = false
            }
        }
    }

    /** V2.4.0-heynote: 首次同步强引导次要操作——保持双向同步并执行同步。 */
    fun runFirstSyncKeepTwoWay(onComplete: () -> Unit = {}) {
        val newFolder = _syncFolderName.value.ifEmpty { Constants.DEFAULT_SYNC_FOLDER_NAME }
        val newServerUrl = currentFullServerUrl()
        prefs.edit {
            putString(Constants.KEY_SYNC_MODE, SyncMode.TWO_WAY.prefValue)
        }
        confirmedSyncFolderName.value = newFolder
        confirmedServerUrl.value = newServerUrl
        _showFirstSyncGuide.value = false
        onComplete()
    }

    private val _folderChangeCompleted = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val folderChangeCompleted: SharedFlow<Unit> = _folderChangeCompleted.asSharedFlow()

    /** v1.6.0: Offline-Modus schaltet alle Netzwerkfunktionen ab. */
    fun setOfflineMode(enabled: Boolean) {
        prefs.edit { putBoolean(Constants.KEY_OFFLINE_MODE, enabled) }
        _offlineMode.value = enabled
        onOfflineModeChanged()
        // 🆕 v2.3.0: Beim Verlassen des Offline-Modus nach der Akku-Optimierung fragen.
        if (!enabled) checkAndPromptBatteryOptimization()
    }

    fun dismissBatteryOptimizationDialog() {
        _showBatteryOptimizationDialog.value = false
    }

    private fun checkAndPromptBatteryOptimization() {
        val powerManager = ctx.app.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        if (!powerManager.isIgnoringBatteryOptimizations(ctx.app.packageName)) {
            _showBatteryOptimizationDialog.value = true
        }
    }

    // 🔧 v1.7.0: Sofort in die Prefs (für WebDavSyncService), Wechsel-Erkennung erst beim Verlassen.
    fun updateServerHost(host: String) {
        _serverHost.value = host
        prefs.edit { putString(Constants.KEY_SERVER_URL, currentFullServerUrl()) }
    }

    fun updateProtocol(useHttps: Boolean) {
        _isHttps.value = useHttps
        prefs.edit { putString(Constants.KEY_SERVER_URL, currentFullServerUrl()) }
    }

    fun updateUsername(value: String) {
        _username.value = value
        reportCredentialStorage(CredentialStore.setCredentials(ctx.app, value, _password.value))
    }

    fun updatePassword(value: String) {
        _password.value = value
        reportCredentialStorage(CredentialStore.setCredentials(ctx.app, _username.value, value))
    }

    /**
     * 🆕 v2.17.0: Klartext-Downgrade sichtbar machen. Der Nutzer tippt in diesem Moment gerade im
     * Server-Screen: die Snackbar erreicht ihn dort, die Warnzeile bleibt danach stehen.
     */
    private fun reportCredentialStorage(encrypted: Boolean) {
        if (_credentialsUnencrypted.value == !encrypted) return
        _credentialsUnencrypted.value = !encrypted
        if (!encrypted) ctx.showSnackbar(ctx.string(R.string.server_credentials_unencrypted_snackbar))
    }

    fun updateSyncFolderName(name: String) {
        val sanitized = name.replace(Regex("[^a-zA-Z0-9_-]"), "").take(Constants.MAX_SYNC_FOLDER_NAME_LENGTH)
        _syncFolderName.value = sanitized
        prefs.edit { putString(Constants.KEY_SYNC_FOLDER_NAME, sanitized.ifEmpty { Constants.DEFAULT_SYNC_FOLDER_NAME }) }
    }

    /**
     * Zurück-Intercept auf `ServerSettingsScreen`: ermittelt, was sich geändert hat (Ordner,
     * Server oder beides), zählt unwiederbringliche Notizen (PENDING/LOCAL_ONLY: nur die können
     * bei "Nicht mitnehmen" verloren gehen) und öffnet den Bestätigungsdialog.
     *
     * V2.6.8-heynote: 仅修改服务器地址且非离线时，先探测远端根目录 `.heynote_vault.json` 签名：
     * - Match：静默更新 confirmedServerUrl，保留缓存/ETag，直接完成返回，不弹窗、不重传；
     * - MissingEmpty：提示初始化新库并写入签名；
     * - MissingWithNotes：提示确认为旧库并补写签名（保留缓存）；
     * - Mismatch：拦截告警，提供 取消 / 切换覆盖 / 合并上传 三项安全选项；
     * - Error：提示并回退到现有手动确认流程，不写入签名、不误清缓存。
     */
    fun requestRemoteChangeDecision() {
        val newFolder = _syncFolderName.value.ifEmpty { Constants.DEFAULT_SYNC_FOLDER_NAME }
        val newServerUrl = currentFullServerUrl()
        val folderChanged = newFolder != confirmedSyncFolderName.value
        val serverChanged = isServerReallyChanged(confirmedServerUrl.value, newServerUrl)
        val kind = when {
            folderChanged && serverChanged -> RemoteChangeKind.BOTH
            serverChanged -> RemoteChangeKind.SERVER
            else -> RemoteChangeKind.FOLDER
        }
        val (oldLabel, newLabel) = when (kind) {
            RemoteChangeKind.FOLDER -> confirmedSyncFolderName.value to newFolder
            RemoteChangeKind.SERVER -> extractHostFromUrl(confirmedServerUrl.value) to _serverHost.value
            RemoteChangeKind.BOTH -> "" to ""
        }
        ctx.scope.launch {
            if (kind == RemoteChangeKind.SERVER && !_offlineMode.value && newServerUrl.isNotEmpty()) {
                val probe = withContext(ioDispatcher) {
                    val webdav = WebDavSyncService(ctx.app).getOrCreateWebDavClient()
                        ?: return@withContext VaultSignature.ProbeResult.Error(
                            ctx.string(R.string.error_credentials_not_configured)
                        )
                    val localVaultId = VaultSignature.readLocalVaultId(prefs)
                    VaultSignature.probe(webdav, SyncUrlBuilder(prefs), newServerUrl, localVaultId)
                }
                when (probe) {
                    is VaultSignature.ProbeResult.Match -> {
                        confirmedServerUrl.value = newServerUrl
                        ctx.toast(ctx.string(R.string.vault_same_switched_toast))
                        _folderChangeCompleted.tryEmit(Unit)
                        return@launch
                    }
                    VaultSignature.ProbeResult.MissingEmpty -> {
                        val notes = withContext(ioDispatcher) { notesStorage.loadAllNotes(forceReload = true) }
                        val unsyncedCount = notes.count {
                            it.syncStatus == SyncStatus.PENDING || it.syncStatus == SyncStatus.LOCAL_ONLY
                        }
                        val localOnlyCount = notes.count { it.syncStatus == SyncStatus.LOCAL_ONLY }
                        _folderChangePrompt.value = FolderChangePrompt(
                            kind = kind,
                            oldLabel = oldLabel,
                            newLabel = newLabel,
                            unsyncedCount = unsyncedCount,
                            localOnlyCount = localOnlyCount,
                            mode = RemoteChangeMode.VAULT_MISSING_EMPTY
                        )
                        return@launch
                    }
                    VaultSignature.ProbeResult.MissingWithNotes -> {
                        val notes = withContext(ioDispatcher) { notesStorage.loadAllNotes(forceReload = true) }
                        val unsyncedCount = notes.count {
                            it.syncStatus == SyncStatus.PENDING || it.syncStatus == SyncStatus.LOCAL_ONLY
                        }
                        val localOnlyCount = notes.count { it.syncStatus == SyncStatus.LOCAL_ONLY }
                        _folderChangePrompt.value = FolderChangePrompt(
                            kind = kind,
                            oldLabel = oldLabel,
                            newLabel = newLabel,
                            unsyncedCount = unsyncedCount,
                            localOnlyCount = localOnlyCount,
                            mode = RemoteChangeMode.VAULT_MISSING_WITH_NOTES
                        )
                        return@launch
                    }
                    is VaultSignature.ProbeResult.Mismatch -> {
                        val notes = withContext(ioDispatcher) { notesStorage.loadAllNotes(forceReload = true) }
                        val unsyncedCount = notes.count {
                            it.syncStatus == SyncStatus.PENDING || it.syncStatus == SyncStatus.LOCAL_ONLY
                        }
                        val localOnlyCount = notes.count { it.syncStatus == SyncStatus.LOCAL_ONLY }
                        _folderChangePrompt.value = FolderChangePrompt(
                            kind = kind,
                            oldLabel = oldLabel,
                            newLabel = newLabel,
                            unsyncedCount = unsyncedCount,
                            localOnlyCount = localOnlyCount,
                            mode = RemoteChangeMode.VAULT_MISMATCH,
                            remoteVaultId = probe.remoteVaultId
                        )
                        return@launch
                    }
                    is VaultSignature.ProbeResult.Error -> {
                        _folderChangePrompt.value = FolderChangePrompt(
                            kind = kind,
                            oldLabel = oldLabel,
                            newLabel = newLabel,
                            unsyncedCount = 0,
                            localOnlyCount = 0,
                            mode = RemoteChangeMode.VAULT_PROBE_ERROR,
                            probeErrorMessage = probe.message,
                            probeSignatureUrl = probe.signatureUrl.ifBlank {
                                SyncUrlBuilder(prefs).getVaultSignatureUrl(newServerUrl)
                            }
                        )
                        return@launch
                    }
                }
            }
            val notes = withContext(ioDispatcher) { notesStorage.loadAllNotes(forceReload = true) }
            val unsyncedCount = notes.count { it.syncStatus == SyncStatus.PENDING || it.syncStatus == SyncStatus.LOCAL_ONLY }
            val localOnlyCount = notes.count { it.syncStatus == SyncStatus.LOCAL_ONLY }
            _folderChangePrompt.value = FolderChangePrompt(kind, oldLabel, newLabel, unsyncedCount, localOnlyCount)
        }
    }

    /** V2.6.8-heynote: 探测失败时由弹窗点击「重试」，重新执行 4 态签名探测。 */
    fun onVaultProbeRetry() {
        _folderChangePrompt.value = null
        requestRemoteChangeDecision()
    }

    /** V2.6.8-heynote: 远端无签名且为空目录——写入新签名文件并排队上传本地笔记。 */
    fun onVaultInitConfirmed() {
        val newFolder = _syncFolderName.value.ifEmpty { Constants.DEFAULT_SYNC_FOLDER_NAME }
        val newServerUrl = currentFullServerUrl()
        _folderChangeInProgress.value = true
        ctx.scope.launch {
            try {
                val result = withContext(ioDispatcher) {
                    val webdav = WebDavSyncService(ctx.app).getOrCreateWebDavClient()
                        ?: throw IllegalStateException(ctx.string(R.string.error_credentials_not_configured))
                    val vaultId = VaultSignature.generateVaultId()
                    val signatureUrl = SyncUrlBuilder(prefs).getVaultSignatureUrl(newServerUrl)
                    VaultSignature.writeRemote(webdav, signatureUrl, vaultId)
                    VaultSignature.saveLocalVaultId(prefs, vaultId)
                    WebDavSyncService.clearServerCaches(prefs, notesStorage)
                    notesStorage.resetAllSyncStatusToPending()
                }
                confirmedSyncFolderName.value = newFolder
                confirmedServerUrl.value = newServerUrl
                ctx.toast(ctx.string(R.string.vault_init_done_toast, result))
                finishFolderChange()
            } catch (e: Exception) {
                revertRemoteTargetToConfirmed()
                ctx.toast(ctx.string(R.string.toast_error, e.message.orEmpty()))
                _folderChangeInProgress.value = false
                _folderChangePrompt.value = null
            }
        }
    }

    /** V2.6.8-heynote: 远端无签名但已有笔记——补写签名文件并保留同步缓存（避免全量重传）。 */
    fun onVaultBindLegacyConfirmed() {
        val newFolder = _syncFolderName.value.ifEmpty { Constants.DEFAULT_SYNC_FOLDER_NAME }
        val newServerUrl = currentFullServerUrl()
        _folderChangeInProgress.value = true
        ctx.scope.launch {
            try {
                withContext(ioDispatcher) {
                    val webdav = WebDavSyncService(ctx.app).getOrCreateWebDavClient()
                        ?: throw IllegalStateException(ctx.string(R.string.error_credentials_not_configured))
                    val vaultId = VaultSignature.readLocalVaultId(prefs) ?: VaultSignature.generateVaultId()
                    val signatureUrl = SyncUrlBuilder(prefs).getVaultSignatureUrl(newServerUrl)
                    VaultSignature.writeRemote(webdav, signatureUrl, vaultId)
                    VaultSignature.saveLocalVaultId(prefs, vaultId)
                }
                confirmedSyncFolderName.value = newFolder
                confirmedServerUrl.value = newServerUrl
                ctx.toast(ctx.string(R.string.vault_legacy_done_toast))
                finishFolderChange()
            } catch (e: Exception) {
                revertRemoteTargetToConfirmed()
                ctx.toast(ctx.string(R.string.toast_error, e.message.orEmpty()))
                _folderChangeInProgress.value = false
                _folderChangePrompt.value = null
            }
        }
    }

    /** "Notizen mitnehmen": Merge über resetAllSyncStatusToPending(). */
    fun onFolderChangeConfirmedMigrate() {
        val newFolder = _syncFolderName.value.ifEmpty { Constants.DEFAULT_SYNC_FOLDER_NAME }
        val newServerUrl = currentFullServerUrl()
        val prompt = _folderChangePrompt.value
        val kind = prompt?.kind ?: RemoteChangeKind.FOLDER
        val targetVaultId = prompt?.remoteVaultId
        _folderChangeInProgress.value = true
        ctx.scope.launch {
            try {
                WebDavSyncService.clearServerCaches(prefs, notesStorage)
                val count = notesStorage.resetAllSyncStatusToPending()
                if (!targetVaultId.isNullOrBlank()) {
                    VaultSignature.saveLocalVaultId(prefs, targetVaultId)
                }
                confirmedSyncFolderName.value = newFolder
                confirmedServerUrl.value = newServerUrl
                val messageRes = when (kind) {
                    RemoteChangeKind.FOLDER -> R.string.toast_folder_migrated
                    else -> R.string.toast_server_changed_sync_reset
                }
                ctx.toast(ctx.string(messageRes, count))
            } finally {
                finishFolderChange()
            }
        }
    }

    /**
     * "Nicht mitnehmen": die lokale Ansicht wird durch den neuen Ordner/Server ersetzt. Offline-
     * Modus und Erreichbarkeit werden VOR dem destruktiven `restoreFromServer(REPLACE)` geprüft
     * (das ruft `deleteAllNotes()` vor dem Download).
     *
     * 🔧 v2.11.0: Navigiert wird ausschließlich über [folderChangeCompleted], das erst nach dem
     * Restore feuert: sonst sah man kurz eine leere Liste.
     */
    fun onFolderChangeConfirmedSwitch() {
        val newFolder = _syncFolderName.value.ifEmpty { Constants.DEFAULT_SYNC_FOLDER_NAME }
        val newServerUrl = currentFullServerUrl()
        val prompt = _folderChangePrompt.value
        val kind = prompt?.kind ?: RemoteChangeKind.FOLDER
        val targetVaultId = prompt?.remoteVaultId

        if (_offlineMode.value) {
            _folderChangePrompt.value = null
            revertRemoteTargetToConfirmed()
            ctx.showSnackbar(ctx.string(R.string.toast_folder_switch_offline))
            _folderChangeCompleted.tryEmit(Unit)
            return
        }

        _folderChangeInProgress.value = true
        ctx.scope.launch {
            try {
                val syncService = WebDavSyncService(ctx.app)
                val reachable = withContext(ioDispatcher) { syncService.isServerReachable(userAction = true) }
                if (!reachable) {
                    revertRemoteTargetToConfirmed()
                    ctx.toast(ctx.string(R.string.snackbar_server_unreachable))
                    return@launch
                }
                val result = withContext(ioDispatcher) { syncService.restoreFromServer(RestoreMode.REPLACE, emptyIsSuccess = true) }
                if (result.isSuccess) {
                    if (!targetVaultId.isNullOrBlank()) {
                        VaultSignature.saveLocalVaultId(prefs, targetVaultId)
                    }
                    confirmedSyncFolderName.value = newFolder
                    confirmedServerUrl.value = newServerUrl
                    val messageRes = if (kind == RemoteChangeKind.FOLDER) R.string.toast_folder_switched else R.string.toast_server_switched
                    ctx.toast(ctx.string(messageRes, result.restoredCount))
                } else {
                    revertRemoteTargetToConfirmed()
                    ctx.toast(ctx.string(R.string.toast_error, result.errorMessage.orEmpty()))
                }
            } finally {
                finishFolderChange()
            }
        }
    }

    /** Abbrechen: Ordner + Server auf bestätigte Werte zurücksetzen, auf dem Screen bleiben. */
    fun onFolderChangeCancelled() {
        _folderChangePrompt.value = null
        revertRemoteTargetToConfirmed()
    }

    private fun finishFolderChange() {
        _folderChangeInProgress.value = false
        _folderChangePrompt.value = null
        _folderChangeCompleted.tryEmit(Unit)
    }

    private fun revertRemoteTargetToConfirmed() {
        // updateSyncFolderName/updateServerHost persistieren bei jedem Tastendruck: zurück auch dort.
        val confirmedFolder = confirmedSyncFolderName.value
        _syncFolderName.value = confirmedFolder
        prefs.edit { putString(Constants.KEY_SYNC_FOLDER_NAME, confirmedFolder) }

        val confirmedUrl = confirmedServerUrl.value
        _isHttps.value = confirmedUrl.startsWith("https://")
        _serverHost.value = extractHostFromUrl(confirmedUrl)
        prefs.edit { putString(Constants.KEY_SERVER_URL, confirmedUrl) }
    }

    /** v1.9.0: Nach einem Restore mit App-Einstellungen alles aus den Prefs neu lesen. */
    fun reloadFromPrefs() {
        val url = prefs.getString(Constants.KEY_SERVER_URL, "").orEmpty()
        _isHttps.value = url.startsWith("https://")
        _serverHost.value = extractHostFromUrl(url)
        _username.value = CredentialStore.getUsername(ctx.app).orEmpty()
        _password.value = CredentialStore.getPassword(ctx.app).orEmpty()
        // 🆕 v2.17.0: Auch beim Restore kann der KeyStore scheitern: Warnzeile + Snackbar.
        reportCredentialStorage(!CredentialStore.isStoredUnencrypted(ctx.app))
        confirmedServerUrl.value = url
        confirmedSyncFolderName.value = readSyncFolderName()
        _syncFolderName.value = confirmedSyncFolderName.value
        _offlineMode.value = prefs.getBoolean(Constants.KEY_OFFLINE_MODE, Constants.DEFAULT_OFFLINE_MODE)
        _aiServerUrl.value = prefs.getString(Constants.KEY_AI_SERVER_URL, "").orEmpty()
        _aiWebPassword.value = prefs.getString(Constants.KEY_AI_WEB_PASSWORD, "").orEmpty()
    }

    /** Adresse aus dem aktuellen (noch unbestätigten) Protokoll und Host, ohne Umweg über [serverUrl]. */
    fun currentFullServerUrl(): String = fullUrl(_isHttps.value, _serverHost.value)

    private fun hasExistingServerConfig(): Boolean {
        val url = prefs.getString(Constants.KEY_SERVER_URL, null)
        return !url.isNullOrEmpty() && url != "http://" && url != "https://"
    }

    private fun readSyncFolderName(): String =
        prefs.getString(Constants.KEY_SYNC_FOLDER_NAME, Constants.DEFAULT_SYNC_FOLDER_NAME) ?: Constants.DEFAULT_SYNC_FOLDER_NAME

    companion object {
        private const val TAG = "ServerSettings"

        private fun fullUrl(https: Boolean, host: String): String =
            if (host.isEmpty()) "" else (if (https) "https://" else "http://") + host

        internal fun extractHostFromUrl(url: String): String = when {
            url.startsWith("https://") -> url.removePrefix("https://")
            else -> url.removePrefix("http://")
        }

        /**
         * 🔧 v1.7.0: Nur eine echte Änderung zählt. Erstes Einrichten (leer → gefüllt), Entfernen
         * (gefüllt → leer), reiner Protokollwechsel, Groß-/Kleinschreibung und abschließender
         * Slash sind KEIN Wechsel; anderer Host, Port oder Pfad schon.
         */
        internal fun isServerReallyChanged(confirmedUrl: String, newUrl: String): Boolean {
            if (confirmedUrl.isEmpty() || newUrl.isEmpty() || confirmedUrl == newUrl) return false
            val normalize = { url: String -> url.trim().removePrefix("http://").removePrefix("https://").removeSuffix("/").lowercase() }
            val changed = normalize(confirmedUrl) != normalize(newUrl)
            if (changed) Logger.d(TAG, "Server URL changed: '${normalize(confirmedUrl)}' → '${normalize(newUrl)}'")
            return changed
        }
    }
}
// Version: V2.6.8-heynote
