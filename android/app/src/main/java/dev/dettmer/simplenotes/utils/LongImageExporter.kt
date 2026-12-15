// Version: V2.0-HeyNote
package dev.dettmer.simplenotes.utils

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Html
import android.text.Layout
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import androidx.core.graphics.withSave
import androidx.core.graphics.withTranslation
import dev.dettmer.simplenotes.images.applyExifOrientation
import dev.dettmer.simplenotes.images.readExifOrientation
import dev.dettmer.simplenotes.markdown.HtmlToMarkdown
import dev.dettmer.simplenotes.markdown.MarkdownEngine
import dev.dettmer.simplenotes.markdown.MarkdownEngine.MarkdownBlock
import dev.dettmer.simplenotes.markdown.markdownInlineToHtml
import dev.dettmer.simplenotes.models.NoteType
import dev.dettmer.simplenotes.storage.AssetStore
import dev.dettmer.simplenotes.ui.editor.ChecklistItemState
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Step 3: 高清长图离屏渲染导出器。
 *
 * 规格：
 * - 固定宽度 1080px，左右安全留白 64px（正文排版宽 952px）。
 * - 高对比度排版（纯白纸面 #FFFFFF、深炭标题 #0F172A、高对比正文 #1E293B、深炭标签胶囊 #141C24 配纯白字）。
 * - 完整绘制标题、日期、标签胶囊、Markdown 渲染正文（标题/段落/行内样式/列表/任务清单/代码块/表格/分割线/内嵌图片）与清单条目。
 * - 输出无损 PNG 至 `cacheDir/shared_images/`，供 FileProvider + ACTION_SEND 分享。
 */
@Suppress("TooManyFunctions", "LargeClass", "MagicNumber")
object LongImageExporter {
    private const val TAG = "LongImageExporter"

    private const val IMAGE_WIDTH = 1080
    private const val PADDING_HORIZONTAL = 64f
    private const val PADDING_TOP = 72f
    private const val PADDING_BOTTOM = 72f
    private const val CONTENT_WIDTH = (IMAGE_WIDTH - PADDING_HORIZONTAL * 2).toInt() // 952px
    private const val MAX_BITMAP_HEIGHT = 24_000
    private const val MAX_CACHED_IMAGES = 10
    private const val FILENAME_MAX_LENGTH = 48

    // 高对比度色板（严禁淡紫底）
    private val COLOR_BG = Color.WHITE
    private val COLOR_TITLE = Color.parseColor("#0F172A")
    private val COLOR_META = Color.parseColor("#475569")
    private val COLOR_BODY = Color.parseColor("#1E293B")
    private val COLOR_MUTED = Color.parseColor("#64748B")
    private val COLOR_DIVIDER = Color.parseColor("#CBD5E1")
    private val COLOR_TAG_BG = Color.parseColor("#141C24")
    private val COLOR_TAG_TEXT = Color.WHITE
    private val COLOR_CODE_BG = Color.parseColor("#F1F5F9")
    private val COLOR_CODE_BORDER = Color.parseColor("#CBD5E1")
    private val COLOR_TABLE_HEADER_BG = Color.parseColor("#E2E8F0")
    private val COLOR_CHECKED = Color.parseColor("#0F766E")
    private val COLOR_UNCHECKED = Color.parseColor("#334155")
    private val COLOR_HIGHLIGHT_BG = Color.parseColor("#FFF176")
    private val COLOR_HIGHLIGHT_TEXT = Color.parseColor("#111827")

    private class HighlightMarkMarker

    private val highlightTagHandler = Html.TagHandler { opening, tag, output, _ ->
        if (!tag.equals("mark", ignoreCase = true)) return@TagHandler
        if (opening) {
            val pos = output.length
            output.setSpan(HighlightMarkMarker(), pos, pos, Spannable.SPAN_MARK_MARK)
        } else {
            val marker = output.getSpans(0, output.length, HighlightMarkMarker::class.java).lastOrNull()
                ?: return@TagHandler
            val start = output.getSpanStart(marker)
            output.removeSpan(marker)
            val end = output.length
            if (start in 0 until end) {
                output.setSpan(BackgroundColorSpan(COLOR_HIGHLIGHT_BG), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                output.setSpan(ForegroundColorSpan(COLOR_HIGHLIGHT_TEXT), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
    }

    private fun titlePaint() = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 54f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        color = COLOR_TITLE
    }

    private fun metaPaint() = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 28f
        typeface = Typeface.DEFAULT
        color = COLOR_META
    }

    private fun tagTextPaint() = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 26f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        color = COLOR_TAG_TEXT
    }

    private fun headingPaint(level: Int) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = when (level) {
            1 -> 46f
            2 -> 40f
            else -> 36f
        }
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        color = COLOR_TITLE
    }

    private fun bodyPaint() = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 34f
        typeface = Typeface.DEFAULT
        color = COLOR_BODY
    }

    private fun codePaint() = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 28f
        typeface = Typeface.MONOSPACE
        color = COLOR_TITLE
    }

    private fun footerPaint() = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 24f
        typeface = Typeface.DEFAULT
        color = COLOR_MUTED
    }

    private sealed interface DrawElement {
        val height: Float

        data class Spacer(override val height: Float) : DrawElement

        data class Divider(override val height: Float = 2f) : DrawElement

        data class TextBlock(
            val layout: StaticLayout,
            val offsetX: Float = 0f,
            val prefix: String? = null,
            val prefixPaint: TextPaint? = null
        ) : DrawElement {
            override val height: Float get() = layout.height.toFloat()
        }

        data class TagFlow(
            val tags: List<String>,
            val tagPaint: TextPaint,
            override val height: Float
        ) : DrawElement

        data class CodePanel(
            val layout: StaticLayout,
            val padding: Float = 24f
        ) : DrawElement {
            override val height: Float get() = layout.height + padding * 2f
        }

        data class ImageElement(
            val bitmap: Bitmap,
            val drawWidth: Int,
            val drawHeight: Int,
            val captionLayout: StaticLayout?
        ) : DrawElement {
            override val height: Float
                get() = drawHeight + (captionLayout?.let { it.height + 12f } ?: 0f)
        }

        data class TableElement(
            val headerLayouts: List<StaticLayout>,
            val rowLayouts: List<List<StaticLayout>>,
            val colWidth: Float,
            val cellPadding: Float = 14f
        ) : DrawElement {
            val headerHeight: Float
                get() = (headerLayouts.maxOfOrNull { it.height } ?: 0) + cellPadding * 2f
            val rowHeights: List<Float>
                get() = rowLayouts.map { row -> (row.maxOfOrNull { it.height } ?: 0) + cellPadding * 2f }
            override val height: Float
                get() = headerHeight + rowHeights.sum()
        }
    }

    /**
     * 离屏生成高清长图并写入 `cacheDir/shared_images/`，失败返回 `null`。
     */
    fun generateLongImage(
        context: Context,
        title: String,
        timestampMs: Long,
        labels: List<String>,
        noteType: NoteType,
        textContent: String,
        checklistItems: List<ChecklistItemState>
    ): File? {
        val loadedBitmaps = mutableListOf<Bitmap>()
        return try {
            val assetStore = AssetStore(context)
            val elements = buildElements(
                title = title,
                timestampMs = timestampMs,
                labels = labels,
                noteType = noteType,
                textContent = textContent,
                checklistItems = checklistItems,
                assetStore = assetStore,
                loadedBitmaps = loadedBitmaps
            )

            val contentHeight = elements.sumOf { it.height.toDouble() }.toFloat()
            val totalHeight = min(
                MAX_BITMAP_HEIGHT,
                max(360, ceil(PADDING_TOP + contentHeight + PADDING_BOTTOM).toInt())
            )

            val outBitmap = createBitmap(IMAGE_WIDTH, totalHeight, Bitmap.Config.ARGB_8888)
            try {
                val canvas = Canvas(outBitmap)
                canvas.drawColor(COLOR_BG)
                drawElements(canvas, elements, totalHeight - PADDING_BOTTOM)

                val outDir = File(context.cacheDir, "shared_images").apply { mkdirs() }
                cleanupOldFiles(outDir)
                val safeTitle = sanitizeFilename(title.ifBlank { "note" })
                val file = File(outDir, "${safeTitle}_${System.currentTimeMillis()}.png")
                FileOutputStream(file).use { stream ->
                    outBitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
                }
                file
            } finally {
                outBitmap.recycle()
            }
        } catch (e: OutOfMemoryError) {
            Logger.e(TAG, "Out of memory while generating long image", e)
            null
        } catch (e: Exception) {
            Logger.e(TAG, "Failed to generate long image", e)
            null
        } finally {
            loadedBitmaps.forEach { bmp -> if (!bmp.isRecycled) bmp.recycle() }
        }
    }

    private fun buildElements(
        title: String,
        timestampMs: Long,
        labels: List<String>,
        noteType: NoteType,
        textContent: String,
        checklistItems: List<ChecklistItemState>,
        assetStore: AssetStore,
        loadedBitmaps: MutableList<Bitmap>
    ): List<DrawElement> {
        val list = mutableListOf<DrawElement>()

        // 1. 标题
        val cleanTitle = title.trim()
        if (cleanTitle.isNotEmpty()) {
            list += DrawElement.TextBlock(staticLayout(cleanTitle, titlePaint(), CONTENT_WIDTH, 1.25f))
            list += DrawElement.Spacer(18f)
        }

        // 2. 日期时间（V2.0-HeyNote: 全局统一 yyyy.MM.dd HH:mm）
        val formattedDate = SimpleDateFormat("yyyy.MM.dd HH:mm", Locale.getDefault()).format(Date(timestampMs))
        list += DrawElement.TextBlock(staticLayout(formattedDate, metaPaint(), CONTENT_WIDTH, 1.2f))

        // 3. 高对比度标签胶囊
        val cleanLabels = labels.map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }
        if (cleanLabels.isNotEmpty()) {
            list += DrawElement.Spacer(22f)
            val tp = tagTextPaint()
            list += DrawElement.TagFlow(cleanLabels, tp, measureTagFlowHeight(cleanLabels, tp))
        }

        // 4. 顶部分割线
        list += DrawElement.Spacer(28f)
        list += DrawElement.Divider()
        list += DrawElement.Spacer(32f)

        // 5. 正文（Markdown 或待办清单）
        when (noteType) {
            NoteType.TEXT -> appendMarkdownBlocks(
                blocks = MarkdownEngine.parse(textContent),
                assetStore = assetStore,
                loadedBitmaps = loadedBitmaps,
                out = list
            )
            NoteType.CHECKLIST -> appendChecklistItems(checklistItems, list)
        }

        // 6. 底部水印落款
        list += DrawElement.Spacer(40f)
        list += DrawElement.Divider()
        list += DrawElement.Spacer(20f)
        list += DrawElement.TextBlock(staticLayout("黑笔记 · HeyNote", footerPaint(), CONTENT_WIDTH, 1.2f))

        return list
    }

    private fun appendChecklistItems(items: List<ChecklistItemState>, out: MutableList<DrawElement>) {
        val sorted = items.sortedBy { it.order }.filter { it.text.isNotBlank() }
        val basePaint = bodyPaint()
        sorted.forEachIndexed { idx, item ->
            val indentPx = item.indentationLevel * 44f
            val prefixWidth = 46f
            val availableWidth = max(200, (CONTENT_WIDTH - indentPx - prefixWidth).toInt())
            val symbol = if (item.isChecked) "☑" else "☐"
            val symbolPaint = TextPaint(basePaint).apply {
                color = if (item.isChecked) COLOR_CHECKED else COLOR_UNCHECKED
            }
            val itemPaint = TextPaint(basePaint).apply {
                color = if (item.isChecked) COLOR_MUTED else COLOR_BODY
                isStrikeThruText = item.isChecked
            }
            val spanned = renderInlineMarkdown(item.text)
            out += DrawElement.TextBlock(
                layout = staticLayout(spanned, itemPaint, availableWidth, 1.4f),
                offsetX = indentPx + prefixWidth,
                prefix = symbol,
                prefixPaint = symbolPaint
            )
            if (idx < sorted.lastIndex) out += DrawElement.Spacer(16f)
        }
    }

    @Suppress("CyclomaticComplexMethod")
    private fun appendMarkdownBlocks(
        blocks: List<MarkdownBlock>,
        assetStore: AssetStore,
        loadedBitmaps: MutableList<Bitmap>,
        out: MutableList<DrawElement>
    ) {
        val body = bodyPaint()
        val code = codePaint()
        blocks.forEachIndexed { idx, block ->
            when (block) {
                is MarkdownBlock.Heading -> {
                    if (idx > 0) out += DrawElement.Spacer(16f)
                    val spanned = renderInlineMarkdown(block.text)
                    out += DrawElement.TextBlock(staticLayout(spanned, headingPaint(block.level), CONTENT_WIDTH, 1.3f))
                    out += DrawElement.Spacer(18f)
                }

                is MarkdownBlock.Paragraph -> {
                    val spanned = renderInlineMarkdown(block.text)
                    out += DrawElement.TextBlock(staticLayout(spanned, body, CONTENT_WIDTH, 1.48f))
                    out += DrawElement.Spacer(22f)
                }

                is MarkdownBlock.UnorderedList -> {
                    val bulletWidth = 36f
                    val itemWidth = (CONTENT_WIDTH - bulletWidth).toInt()
                    block.items.forEachIndexed { i, item ->
                        val spanned = renderInlineMarkdown(item)
                        out += DrawElement.TextBlock(
                            layout = staticLayout(spanned, body, itemWidth, 1.45f),
                            offsetX = bulletWidth,
                            prefix = "•",
                            prefixPaint = body
                        )
                        if (i < block.items.lastIndex) out += DrawElement.Spacer(12f)
                    }
                    out += DrawElement.Spacer(22f)
                }

                is MarkdownBlock.OrderedList -> {
                    val prefixWidth = 54f
                    block.items.forEachIndexed { i, item ->
                        val indentPx = item.level * 44f
                        val itemWidth = max(200, (CONTENT_WIDTH - indentPx - prefixWidth).toInt())
                        val spanned = renderInlineMarkdown(item.text)
                        out += DrawElement.TextBlock(
                            layout = staticLayout(spanned, body, itemWidth, 1.45f),
                            offsetX = indentPx + prefixWidth,
                            prefix = "${item.number}.",
                            prefixPaint = body
                        )
                        if (i < block.items.lastIndex) out += DrawElement.Spacer(12f)
                    }
                    out += DrawElement.Spacer(22f)
                }

                is MarkdownBlock.TaskList -> {
                    val prefixWidth = 46f
                    block.items.forEachIndexed { i, item ->
                        val indentPx = item.level * 44f
                        val availableWidth = max(200, (CONTENT_WIDTH - indentPx - prefixWidth).toInt())
                        val symbolPaint = TextPaint(body).apply {
                            color = if (item.isChecked) COLOR_CHECKED else COLOR_UNCHECKED
                        }
                        val itemPaint = TextPaint(body).apply {
                            color = if (item.isChecked) COLOR_MUTED else COLOR_BODY
                            isStrikeThruText = item.isChecked
                        }
                        out += DrawElement.TextBlock(
                            layout = staticLayout(renderInlineMarkdown(item.text), itemPaint, availableWidth, 1.45f),
                            offsetX = indentPx + prefixWidth,
                            prefix = if (item.isChecked) "☑" else "☐",
                            prefixPaint = symbolPaint
                        )
                        if (i < block.items.lastIndex) out += DrawElement.Spacer(12f)
                    }
                    out += DrawElement.Spacer(22f)
                }

                is MarkdownBlock.CodeBlock -> {
                    val innerWidth = CONTENT_WIDTH - 48
                    out += DrawElement.CodePanel(staticLayout(block.code, code, innerWidth, 1.38f))
                    out += DrawElement.Spacer(24f)
                }

                is MarkdownBlock.HorizontalRule -> {
                    out += DrawElement.Spacer(12f)
                    out += DrawElement.Divider()
                    out += DrawElement.Spacer(24f)
                }

                is MarkdownBlock.BlankLines -> {
                    out += DrawElement.Spacer(block.count * 22f)
                }

                is MarkdownBlock.HtmlBlock -> {
                    val summary = HtmlToMarkdown.extractPlainSummary(block.html)
                    if (summary.isNotBlank()) {
                        out += DrawElement.TextBlock(staticLayout(summary, body, CONTENT_WIDTH, 1.45f))
                        out += DrawElement.Spacer(22f)
                    }
                }

                is MarkdownBlock.Table -> {
                    val colCount = max(1, block.header.size)
                    val colWidth = CONTENT_WIDTH.toFloat() / colCount
                    val innerW = max(60, (colWidth - 28f).toInt())
                    val headerPaint = TextPaint(body).apply {
                        textSize = 28f
                        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    }
                    val cellPaint = TextPaint(body).apply { textSize = 28f }
                    val headerLayouts = block.header.map { staticLayout(renderInlineMarkdown(it), headerPaint, innerW, 1.3f) }
                    val rowLayouts = block.rows.map { row ->
                        row.map { cell -> staticLayout(renderInlineMarkdown(cell), cellPaint, innerW, 1.3f) }
                    }
                    out += DrawElement.TableElement(headerLayouts, rowLayouts, colWidth)
                    out += DrawElement.Spacer(24f)
                }

                is MarkdownBlock.Image -> {
                    val bmp = loadScaledImage(assetStore.getAssetFile(block.assetName))
                    if (bmp != null) {
                        loadedBitmaps += bmp
                        val caption = block.altText.takeIf { it.isNotBlank() }?.let {
                            staticLayout(it, metaPaint(), CONTENT_WIDTH, 1.25f)
                        }
                        out += DrawElement.ImageElement(bmp, bmp.width, bmp.height, caption)
                        out += DrawElement.Spacer(24f)
                    } else if (block.altText.isNotBlank()) {
                        out += DrawElement.TextBlock(staticLayout("[${block.altText}]", metaPaint(), CONTENT_WIDTH, 1.3f))
                        out += DrawElement.Spacer(18f)
                    }
                }
            }
        }
    }

    private fun drawElements(canvas: Canvas, elements: List<DrawElement>, maxY: Float) {
        val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_DIVIDER
            strokeWidth = 2f
        }
        val tagBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_TAG_BG }
        val codeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_CODE_BG }
        val codeBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_CODE_BORDER
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        val tableHeaderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_TABLE_HEADER_BG }
        val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        var y = PADDING_TOP
        for (el in elements) {
            if (y > maxY) break
            when (el) {
                is DrawElement.Spacer -> Unit
                is DrawElement.Divider -> {
                    canvas.drawLine(PADDING_HORIZONTAL, y, IMAGE_WIDTH - PADDING_HORIZONTAL, y, dividerPaint)
                }
                is DrawElement.TextBlock -> {
                    if (el.prefix != null && el.prefixPaint != null) {
                        val baselineY = y + el.layout.getLineBaseline(0)
                        val prefixX = PADDING_HORIZONTAL + max(0f, el.offsetX - 42f)
                        canvas.drawText(el.prefix, prefixX, baselineY, el.prefixPaint)
                    }
                    canvas.withTranslation(PADDING_HORIZONTAL + el.offsetX, y) {
                        el.layout.draw(this)
                    }
                }
                is DrawElement.TagFlow -> {
                    drawTagFlow(canvas, el.tags, el.tagPaint, tagBgPaint, y)
                }
                is DrawElement.CodePanel -> {
                    val rect = RectF(
                        PADDING_HORIZONTAL,
                        y,
                        IMAGE_WIDTH - PADDING_HORIZONTAL,
                        y + el.height
                    )
                    canvas.drawRoundRect(rect, 16f, 16f, codeBgPaint)
                    canvas.drawRoundRect(rect, 16f, 16f, codeBorderPaint)
                    canvas.withTranslation(PADDING_HORIZONTAL + el.padding, y + el.padding) {
                        el.layout.draw(this)
                    }
                }
                is DrawElement.ImageElement -> {
                    val left = PADDING_HORIZONTAL + (CONTENT_WIDTH - el.drawWidth) / 2f
                    val rect = RectF(left, y, left + el.drawWidth, y + el.drawHeight)
                    val clipPath = Path().apply { addRoundRect(rect, 16f, 16f, Path.Direction.CW) }
                    canvas.withSave {
                        clipPath(clipPath)
                        drawBitmap(el.bitmap, left, y, imagePaint)
                    }
                    el.captionLayout?.let { cap ->
                        canvas.withTranslation(PADDING_HORIZONTAL, y + el.drawHeight + 12f) {
                            cap.draw(this)
                        }
                    }
                }
                is DrawElement.TableElement -> {
                    var tableY = y
                    val headerRect = RectF(PADDING_HORIZONTAL, tableY, IMAGE_WIDTH - PADDING_HORIZONTAL, tableY + el.headerHeight)
                    canvas.drawRect(headerRect, tableHeaderPaint)
                    canvas.drawRect(headerRect, codeBorderPaint)
                    el.headerLayouts.forEachIndexed { col, layout ->
                        canvas.withTranslation(PADDING_HORIZONTAL + col * el.colWidth + el.cellPadding, tableY + el.cellPadding) {
                            layout.draw(this)
                        }
                    }
                    tableY += el.headerHeight
                    el.rowLayouts.forEachIndexed { rowIdx, row ->
                        val rh = el.rowHeights[rowIdx]
                        val rowRect = RectF(PADDING_HORIZONTAL, tableY, IMAGE_WIDTH - PADDING_HORIZONTAL, tableY + rh)
                        canvas.drawRect(rowRect, codeBorderPaint)
                        row.forEachIndexed { col, layout ->
                            canvas.withTranslation(PADDING_HORIZONTAL + col * el.colWidth + el.cellPadding, tableY + el.cellPadding) {
                                layout.draw(this)
                            }
                        }
                        tableY += rh
                    }
                }
            }
            y += el.height
        }
    }

    private fun measureTagFlowHeight(tags: List<String>, paint: TextPaint): Float {
        val padH = 22f
        val chipHeight = 48f
        val gapH = 14f
        val gapV = 14f
        var x = 0f
        var rows = 1
        for (tag in tags) {
            val w = paint.measureText("#$tag") + padH * 2f
            if (x > 0f && x + w > CONTENT_WIDTH) {
                rows++
                x = 0f
            }
            x += w + gapH
        }
        return rows * chipHeight + (rows - 1) * gapV
    }

    private fun drawTagFlow(
        canvas: Canvas,
        tags: List<String>,
        textPaint: TextPaint,
        bgPaint: Paint,
        startY: Float
    ) {
        val padH = 22f
        val chipHeight = 48f
        val gapH = 14f
        val gapV = 14f
        val fm = textPaint.fontMetrics
        val textBaselineOffset = (chipHeight - (fm.descent - fm.ascent)) / 2f - fm.ascent
        var x = 0f
        var y = startY
        for (tag in tags) {
            val label = "#$tag"
            val w = min(CONTENT_WIDTH.toFloat(), textPaint.measureText(label) + padH * 2f)
            if (x > 0f && x + w > CONTENT_WIDTH) {
                x = 0f
                y += chipHeight + gapV
            }
            val left = PADDING_HORIZONTAL + x
            val rect = RectF(left, y, left + w, y + chipHeight)
            canvas.drawRoundRect(rect, 24f, 24f, bgPaint)
            canvas.drawText(label, left + padH, y + textBaselineOffset, textPaint)
            x += w + gapH
        }
    }

    private fun staticLayout(
        text: CharSequence,
        paint: TextPaint,
        width: Int,
        lineSpacingMult: Float
    ): StaticLayout = StaticLayout.Builder
        .obtain(text, 0, text.length, paint, max(1, width))
        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
        .setLineSpacing(0f, lineSpacingMult)
        .setIncludePad(false)
        .build()

    private fun renderInlineMarkdown(raw: String): CharSequence {
        val html = markdownInlineToHtml(raw)
        val spanned = Html.fromHtml(html, Html.FROM_HTML_MODE_LEGACY, null, highlightTagHandler)
        val trimmed = SpannableStringBuilder(spanned)
        while (trimmed.isNotEmpty() && trimmed.last() == '\n') {
            trimmed.delete(trimmed.length - 1, trimmed.length)
        }
        return trimmed
    }

    private fun loadScaledImage(file: File): Bitmap? {
        if (!file.exists()) return null
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, opts)
            if (opts.outWidth <= 0 || opts.outHeight <= 0) return null

            var sampleSize = 1
            while (opts.outWidth / sampleSize > CONTENT_WIDTH * 2) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val raw = BitmapFactory.decodeFile(file.absolutePath, decodeOpts) ?: return null
            val oriented = applyExifOrientation(raw, readExifOrientation(file))
            if (oriented !== raw) raw.recycle()

            if (oriented.width <= CONTENT_WIDTH) {
                oriented
            } else {
                val targetHeight = max(1, (oriented.height.toFloat() * CONTENT_WIDTH / oriented.width).toInt())
                val scaled = oriented.scale(CONTENT_WIDTH, targetHeight)
                if (scaled !== oriented) oriented.recycle()
                scaled
            }
        } catch (e: Exception) {
            Logger.w(TAG, "Failed to load embedded image ${file.name}: ${e.message}")
            null
        }
    }

    private fun cleanupOldFiles(dir: File) {
        val files = dir.listFiles()?.sortedByDescending { it.lastModified() } ?: return
        files.drop(MAX_CACHED_IMAGES).forEach { it.delete() }
    }

    private fun sanitizeFilename(name: String): String =
        name.replace(Regex("[<>:\"/\\\\|?*\\s]+"), "_")
            .trim('_')
            .take(FILENAME_MAX_LENGTH)
            .ifBlank { "note" }
}
// Version: V2.0-HeyNote
