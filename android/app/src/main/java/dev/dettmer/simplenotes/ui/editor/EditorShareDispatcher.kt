package dev.dettmer.simplenotes.ui.editor

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.provider.CalendarContract
import androidx.core.content.FileProvider
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import dev.dettmer.simplenotes.R
import dev.dettmer.simplenotes.utils.Logger
import dev.dettmer.simplenotes.utils.LongImageExporter
import dev.dettmer.simplenotes.utils.NoteShareHelper
import dev.dettmer.simplenotes.utils.PdfExporter
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 复用型编辑器宿主事件分发器（日历、纯文本、Markdown .md、高清长图、PDF），
 * 供手机全屏 [ComposeNoteEditorActivity] 与平板右侧分栏 [dev.dettmer.simplenotes.ui.main.TabletNoteDetailPane] 共享。
 */
internal object EditorShareDispatcher {
    private const val TAG = "EditorShareDispatcher"

    fun handleShareOrExportEvent(
        activity: FragmentActivity,
        viewModel: NoteEditorViewModel,
        event: NoteEditorEvent
    ): Boolean = when (event) {
        is NoteEditorEvent.OpenCalendar -> {
            handleCalendarExport(activity, viewModel, event)
            true
        }
        is NoteEditorEvent.ShareAsText -> {
            handleShareAsText(activity, viewModel, event)
            true
        }
        is NoteEditorEvent.ShareAsMarkdown -> {
            handleShareAsMarkdown(activity, viewModel, event)
            true
        }
        is NoteEditorEvent.ShareAsLongImage -> {
            handleShareAsLongImage(activity, viewModel, event)
            true
        }
        is NoteEditorEvent.ShareAsPdf -> {
            handleShareAsPdf(activity, viewModel, event)
            true
        }
        else -> false
    }

    private fun handleCalendarExport(
        activity: FragmentActivity,
        viewModel: NoteEditorViewModel,
        event: NoteEditorEvent.OpenCalendar
    ) {
        val beginTime = System.currentTimeMillis()
        val endTime = beginTime + 60 * 60 * 1000L
        val intent = Intent(Intent.ACTION_INSERT).apply {
            data = CalendarContract.Events.CONTENT_URI
            putExtra(CalendarContract.Events.TITLE, event.title)
            putExtra(CalendarContract.Events.DESCRIPTION, event.description)
            putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, beginTime)
            putExtra(CalendarContract.EXTRA_EVENT_END_TIME, endTime)
            putExtra(CalendarContract.Events.AVAILABILITY, CalendarContract.Events.AVAILABILITY_BUSY)
            if (event.location.isNotBlank()) putExtra(CalendarContract.Events.EVENT_LOCATION, event.location)
            if (event.attendees.isNotBlank()) {
                val emails = event.attendees.split(",", ";").map { it.trim() }.filter { it.isNotBlank() }
                if (emails.isNotEmpty()) putExtra(Intent.EXTRA_EMAIL, ArrayList(emails))
            }
        }
        try {
            activity.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Logger.w(TAG, "No calendar app found: ${e.message}")
            viewModel.emitSnackbar(activity.getString(R.string.share_no_calendar_app))
        }
    }

    private fun handleShareAsText(
        activity: FragmentActivity,
        viewModel: NoteEditorViewModel,
        event: NoteEditorEvent.ShareAsText
    ) {
        val imageUris = NoteShareHelper.resolveShareableImageUris(activity, event.text)
        val shareText = if (imageUris.isEmpty()) {
            event.text
        } else {
            NoteShareHelper.formatTextForShare(event.text) { alt ->
                if (alt.isBlank()) {
                    activity.getString(R.string.share_image_placeholder)
                } else {
                    activity.getString(R.string.share_image_placeholder_alt, alt)
                }
            }
        }
        val shareIntent = when (imageUris.size) {
            0 -> Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, event.title)
                putExtra(Intent.EXTRA_TEXT, shareText)
            }
            1 -> Intent(Intent.ACTION_SEND).apply {
                type = "image/*"
                putExtra(Intent.EXTRA_SUBJECT, event.title)
                putExtra(Intent.EXTRA_TEXT, shareText)
                putExtra(Intent.EXTRA_STREAM, imageUris.first())
                clipData = ClipData.newUri(activity.contentResolver, "", imageUris.first())
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            else -> Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "image/*"
                putExtra(Intent.EXTRA_SUBJECT, event.title)
                putExtra(Intent.EXTRA_TEXT, shareText)
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(imageUris))
                clipData = ClipData.newUri(activity.contentResolver, "", imageUris.first()).apply {
                    imageUris.drop(1).forEach { addItem(ClipData.Item(it)) }
                }
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        try {
            activity.startActivity(Intent.createChooser(shareIntent, activity.getString(R.string.share_chooser_title)))
        } catch (e: ActivityNotFoundException) {
            Logger.w(TAG, "No share target found: ${e.message}")
            viewModel.emitSnackbar(activity.getString(R.string.share_error))
        }
    }

    private fun handleShareAsPdf(
        activity: FragmentActivity,
        viewModel: NoteEditorViewModel,
        event: NoteEditorEvent.ShareAsPdf
    ) {
        val state = viewModel.uiState.value
        val checklistItems = viewModel.checklistItems.value
        val pdfFile = PdfExporter.generatePdf(
            context = activity,
            title = event.title,
            noteType = state.noteType,
            textContent = state.content,
            checklistItems = checklistItems
        )
        if (pdfFile == null || !pdfFile.exists()) {
            viewModel.emitSnackbar(activity.getString(R.string.share_pdf_error))
            return
        }
        val uri = FileProvider.getUriForFile(activity, "${activity.applicationInfo.packageName}.fileprovider", pdfFile)
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_SUBJECT, event.title)
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            activity.startActivity(Intent.createChooser(shareIntent, activity.getString(R.string.share_chooser_title)))
        } catch (e: ActivityNotFoundException) {
            Logger.w(TAG, "No PDF share target found: ${e.message}")
            viewModel.emitSnackbar(activity.getString(R.string.share_error))
        }
    }

    private fun handleShareAsMarkdown(
        activity: FragmentActivity,
        viewModel: NoteEditorViewModel,
        event: NoteEditorEvent.ShareAsMarkdown
    ) {
        activity.lifecycleScope.launch {
            val mdFile = withContext(Dispatchers.IO) {
                try {
                    val outDir = File(activity.cacheDir, "shared_markdown").apply { mkdirs() }
                    outDir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(10)?.forEach { it.delete() }
                    val safeName = event.title
                        .replace(Regex("[<>:\"/\\\\|?*\\s]+"), "_")
                        .trim('_')
                        .take(48)
                        .ifBlank { "note" }
                    File(outDir, "$safeName.md").apply { writeText(event.markdown, Charsets.UTF_8) }
                } catch (e: Exception) {
                    Logger.e(TAG, "Failed to write markdown export file", e)
                    null
                }
            }
            if (mdFile == null || !mdFile.exists()) {
                viewModel.emitSnackbar(activity.getString(R.string.share_markdown_error))
                return@launch
            }
            val uri = FileProvider.getUriForFile(activity, "${activity.applicationInfo.packageName}.fileprovider", mdFile)
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/markdown"
                putExtra(Intent.EXTRA_SUBJECT, event.title)
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newUri(activity.contentResolver, event.title, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            try {
                activity.startActivity(Intent.createChooser(shareIntent, activity.getString(R.string.share_chooser_title)))
            } catch (e: ActivityNotFoundException) {
                Logger.w(TAG, "No Markdown share target found: ${e.message}")
                viewModel.emitSnackbar(activity.getString(R.string.share_error))
            }
        }
    }

    private fun handleShareAsLongImage(
        activity: FragmentActivity,
        viewModel: NoteEditorViewModel,
        event: NoteEditorEvent.ShareAsLongImage
    ) {
        val state = viewModel.uiState.value
        val checklistItems = viewModel.checklistItems.value
        val editedAt = viewModel.lastEditedAt.value ?: System.currentTimeMillis()
        activity.lifecycleScope.launch {
            val imageFile = withContext(Dispatchers.IO) {
                LongImageExporter.generateLongImage(
                    context = activity,
                    title = state.title.trim().ifBlank { event.title },
                    timestampMs = editedAt,
                    labels = state.labels,
                    noteType = state.noteType,
                    textContent = state.content,
                    checklistItems = checklistItems
                )
            }
            if (imageFile == null || !imageFile.exists()) {
                viewModel.emitSnackbar(activity.getString(R.string.share_long_image_error))
                return@launch
            }
            val uri = FileProvider.getUriForFile(activity, "${activity.applicationInfo.packageName}.fileprovider", imageFile)
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_SUBJECT, event.title)
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newUri(activity.contentResolver, event.title, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            try {
                activity.startActivity(Intent.createChooser(shareIntent, activity.getString(R.string.share_chooser_title)))
            } catch (e: ActivityNotFoundException) {
                Logger.w(TAG, "No image share target found: ${e.message}")
                viewModel.emitSnackbar(activity.getString(R.string.share_error))
            }
        }
    }
}
