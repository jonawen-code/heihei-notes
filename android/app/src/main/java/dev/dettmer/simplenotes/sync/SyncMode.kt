// Version: V2.6.8-heynote
package dev.dettmer.simplenotes.sync

import android.content.SharedPreferences
import dev.dettmer.simplenotes.utils.Constants

/**
 * WebDAV 服务器同步模式（防误删 / 防反向冲刷）。
 *
 * - [TWO_WAY]: 正常的本地与服务器双向增量合并同步（默认）。
 * - [UPLOAD_ONLY]: 仅上传本地笔记与附件，绝不拉取或删除本地笔记。
 * - [DOWNLOAD_ONLY]: 仅下载服务器笔记与附件，绝不上传或删除远端文件。
 */
enum class SyncMode(val prefValue: String) {
    TWO_WAY("two_way"),
    UPLOAD_ONLY("upload_only"),
    DOWNLOAD_ONLY("download_only");

    companion object {
        fun fromPref(value: String?): SyncMode =
            entries.firstOrNull { it.prefValue == value } ?: TWO_WAY
    }
}

/** 当前生效的同步模式与单向覆盖策略配置。 */
data class SyncPolicyConfig(
    val mode: SyncMode = SyncMode.TWO_WAY,
    val uploadOverwriteServer: Boolean = false,
    val uploadSaveCopyOnConflict: Boolean = false,
    val downloadOverwriteLocal: Boolean = false
) {
    companion object {
        fun fromPrefs(prefs: SharedPreferences): SyncPolicyConfig = SyncPolicyConfig(
            mode = SyncMode.fromPref(prefs.getString(Constants.KEY_SYNC_MODE, SyncMode.TWO_WAY.prefValue)),
            uploadOverwriteServer = prefs.getBoolean(Constants.KEY_SYNC_UPLOAD_OVERWRITE_SERVER, false),
            uploadSaveCopyOnConflict = prefs.getBoolean(Constants.KEY_SYNC_UPLOAD_SAVE_COPY_ON_CONFLICT, false),
            downloadOverwriteLocal = prefs.getBoolean(Constants.KEY_SYNC_DOWNLOAD_OVERWRITE_LOCAL, false)
        )
    }
}

/** NoteUploader 的上传策略。 */
internal enum class UploadPolicy {
    /** 默认双向同步：仅上传 LOCAL_ONLY / PENDING，且保留 ETag 冲突检测。 */
    TWO_WAY,
    /** 仅上传（不覆盖）：只上传服务器上尚不存在的新笔记，跳过服务器同名/同 ID 文件。 */
    UPLOAD_ONLY_NEW_ONLY,
    /** 仅上传（冲突时另存副本）：遇到远端同名/同 ID 冲突时生成新 UUID + 标题追加 (1)/(2) 上传。 */
    UPLOAD_ONLY_SAVE_COPY_ON_CONFLICT,
    /** 仅上传（强制覆盖）：推送全部本地活跃笔记，强制以本地版本覆盖服务器版本。 */
    UPLOAD_ONLY_OVERWRITE_SERVER
}

/** NoteDownloader 的下载策略。 */
internal enum class DownloadPolicy {
    /** 默认双向同步：增量拉取、冲突检测与服务端删除检测。 */
    TWO_WAY,
    /** 仅下载（不覆盖）：仅拉取本地不存在的新笔记，绝不覆盖本地已有笔记，不清理本地多余笔记。 */
    DOWNLOAD_ONLY_NEW_ONLY,
    /** 仅下载（强制覆盖）：以服务器为准覆盖本地同名笔记，并清理本地多余笔记（排除仅本地文件夹）。 */
    DOWNLOAD_ONLY_OVERWRITE_LOCAL
}
// Version: V2.6.8-heynote
