// Version: V2.4.0-heynote
package dev.dettmer.simplenotes.models

import androidx.compose.runtime.Immutable
import dev.dettmer.simplenotes.utils.AssetReferences

/**
 * 🆕 v1.9.0 (F06): Filter-Optionen für die Notizliste.
 *
 * Ermöglicht das Filtern nach Notiz-Typ (Text, Checkliste, Alle) oder Favoriten.
 *
 * @property prefsValue Der Wert, der in SharedPreferences gespeichert wird.
 */
enum class NoteFilter(val prefsValue: String) {
    ALL("all"),
    TEXT_ONLY("text"),
    CHECKLIST_ONLY("checklist"),
    FAVORITES_ONLY("favorites"),
    WITH_IMAGES("images");

    companion object {
        fun fromPrefsValue(value: String): NoteFilter {
            return entries.find { it.prefsValue == value } ?: ALL
        }
    }
}

/**
 * 组合筛选条件：支持按基础过滤类型（含 [NoteFilter.FAVORITES_ONLY]）及指定标签 ([label]) 过滤笔记。
 *
 * @property filter 基础筛选枚举（全部 / 仅文本 / 仅清单 / 仅收藏）。
 * @property label 指定标签名；为 `null` 或空白字符串时表示不按标签过滤。
 */
@Immutable
data class NoteFilterCriteria(
    val filter: NoteFilter = NoteFilter.ALL,
    val label: String? = null
) {
    /** 归一化后的有效标签名；无标签筛选时返回 `null`。 */
    val activeLabel: String?
        get() = label?.trim()?.takeIf { it.isNotEmpty() }

    /** 判断给定笔记是否满足当前的组合筛选条件。 */
    fun matches(note: Note): Boolean {
        val matchesBase = when (filter) {
            NoteFilter.ALL -> true
            NoteFilter.TEXT_ONLY -> note.noteType == NoteType.TEXT
            // V2.0-HeyNote: 只要是清单笔记，或正文任意行包含 Markdown 复选框语法 (- [ ] / - [x]) 均匹配待办过滤
            NoteFilter.CHECKLIST_ONLY -> note.noteType == NoteType.CHECKLIST ||
                MARKDOWN_TODO_LINE_REGEX.containsMatchIn(note.content)
            NoteFilter.FAVORITES_ONLY -> note.isFavorite
            // V2.4.0-heynote: 筛选所有包含图片/照片附件的笔记
            NoteFilter.WITH_IMAGES -> AssetReferences.extractAssetNames(note.content).isNotEmpty()
        }
        if (!matchesBase) return false

        val targetLabel = activeLabel ?: return true
        if (targetLabel == UNLABELED_SENTINEL) {
            return note.labels.isNullOrEmpty() || note.labels.all { it.isBlank() }
        }
        return note.labels.orEmpty().any { it.equals(targetLabel, ignoreCase = true) }
    }

    companion object {
        /** V2.0-HeyNote: 顶部标签下拉菜单中“无标签笔记”的专用筛选标识。 */
        const val UNLABELED_SENTINEL = "__heynote_unlabeled__"

        /** 匹配 Markdown 正文中任意行的待办复选框语法（支持 - / * / + 及 [ ] / [x] / [X]）。 */
        private val MARKDOWN_TODO_LINE_REGEX = Regex("""^\s*[-*+]\s+\[[ xX]\]""", RegexOption.MULTILINE)
    }
}
// Version: V2.4.0-heynote
