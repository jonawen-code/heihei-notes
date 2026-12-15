// Version: V2.4.0-heynote
package dev.dettmer.simplenotes.ui.editor

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.content.TransferableContent
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.delete
import androidx.compose.foundation.text.input.insert
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.dettmer.simplenotes.R
import dev.dettmer.simplenotes.images.orientationSwapsAxes
import dev.dettmer.simplenotes.images.readExifOrientation
import dev.dettmer.simplenotes.markdown.HtmlToMarkdown
import dev.dettmer.simplenotes.markdown.ImageActionsMenu
import dev.dettmer.simplenotes.markdown.ImageAlign
import dev.dettmer.simplenotes.markdown.ImageInfoDialog
import dev.dettmer.simplenotes.markdown.ImageViewerDialog
import dev.dettmer.simplenotes.markdown.MarkdownEngine
import dev.dettmer.simplenotes.markdown.MarkdownOutputTransformation
import dev.dettmer.simplenotes.markdown.TapAnchor
import dev.dettmer.simplenotes.markdown.buildImageAlt
import dev.dettmer.simplenotes.markdown.computeImageRewrite
import dev.dettmer.simplenotes.markdown.parseImageAlt
import dev.dettmer.simplenotes.storage.AssetStore
import dev.dettmer.simplenotes.ui.editor.components.FramelessContentField
import dev.dettmer.simplenotes.ui.editor.components.applyTapAnchor
import dev.dettmer.simplenotes.ui.theme.Dimensions
import dev.dettmer.simplenotes.ui.theme.LocalNewDesign
import dev.dettmer.simplenotes.utils.Logger
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Text-Editor: Eingabefeld, Bild-Picker, Einfügen, Aufhaken von Markdown-Aufgaben. Aus NoteEditorScreen.kt ausgelagert.

// 🆕 v2.12.0: Obergrenze Multi-Bild-Picker (Beta-Feedback: mehrere Bilder auf einmal)
private const val MAX_PICKER_IMAGES = 10

private const val CHECKBOX_TAP_PREFIX_COLS = 8

/**
 * 🆕 Bild-Attachments: Photo-Picker-Launcher — ausgelagert, damit die Verzweigung
 * (uri null-check, attachImage-Ergebnis) nicht in NoteEditorScreens Cyclomatic Complexity zählt.
 */
@Composable
internal fun rememberImagePickerLauncher(
    viewModel: NoteEditorViewModel,
    getActiveTextFieldState: () -> TextFieldState,
    scope: CoroutineScope
) = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = MAX_PICKER_IMAGES)
) { uris ->
    if (uris.isNotEmpty()) {
        scope.launch { attachAndInsertImages(viewModel, getActiveTextFieldState(), uris) }
    }
}

/**
 * 🆕 v2.12.0: Hängt [uris] sequenziell als Assets an (Kompression + Store via
 * attachImage) und fügt je ein `![](.assets/…)` auf eigener Zeile ein.
 * Gemeinsamer Pfad für Multi-Picker und Clipboard-Bild-Paste.
 */
internal suspend fun attachAndInsertImages(
    viewModel: NoteEditorViewModel,
    textFieldState: TextFieldState,
    uris: List<Uri>
) {
    uris.forEach { uri ->
        viewModel.attachImage(uri)?.let { assetName ->
            insertImageMarkdownOnOwnLine(textFieldState, assetName, viewModel.defaultImageSizePercent)
        }
    }
}

/**
 * Fügt `![|sizePercent](.assets/…)` mit führendem Umbruch ein, wenn der Cursor nicht am
 * Zeilenanfang steht — bei mehreren Bildern landet so jeder Link auf einer eigenen Zeile
 * (Renderer erwartet Bild-Links als eigene Zeile).
 */
private fun insertImageMarkdownOnOwnLine(state: TextFieldState, assetName: String, sizePercent: Int) {
    state.edit {
        val start = selection.min
        val atLineStart = start == 0 || asCharSequence()[start - 1] == '\n'
        val alt = buildImageAlt("", sizePercent, ImageAlign.CENTER)
        val link = (if (atLineStart) "" else "\n") + "![$alt](.assets/$assetName)"
        insert(start, link)
        selection = TextRange(start + link.length)
    }
}

/**
 * 🆕 Bild-Attachments v2: Schreibt eine Größe/Ausrichtung-Auswahl aus dem Long-Press-Menü
 * zurück in die Markdown-Source. [computeImageRewrite] liefert `null` bei Asset-Mismatch/
 * Out-of-range-Ordinal (Text hat sich geändert) — dann ist es ein stiller No-op.
 */
internal fun applyImageTokenRewrite(
    textFieldState: TextFieldState,
    viewModel: NoteEditorViewModel,
    image: MarkdownEngine.MarkdownBlock.Image,
    sizePercent: Int,
    align: ImageAlign,
    altText: String
) {
    val rewrite = computeImageRewrite(
        textFieldState.text.toString(),
        image.ordinal,
        image.assetName,
        sizePercent,
        align,
        cleanAlt = altText
    ) ?: return
    val (range, replacement) = rewrite
    textFieldState.edit { replace(range.first, range.last + 1, replacement) }
    viewModel.updateContent(textFieldState.text.toString())
}

// ═══════════════════════════════════════════════════════════════════════════
// v1.1.1-heynote: 正文内嵌图片原地分段解析与无损重组（文字块 -> 原地内嵌图片 -> 文字块）
// ═══════════════════════════════════════════════════════════════════════════

private sealed interface InlineEditorSegment {
    data class TextSeg(val textIndex: Int, val initialText: String) : InlineEditorSegment
    data class ImageSeg(
        val ordinal: Int,
        val rawMarkdown: String,
        val assetName: String,
        val altText: String,
        val sizePercent: Int,
        val align: ImageAlign,
        val leadingSep: String,
        val trailingSep: String
    ) : InlineEditorSegment
}

/**
 * 按 Markdown 正文中图片标记的实际位置切分为交替的 [TextSeg] 与 [ImageSeg]，
 * 同时记录每张图片前后原有的换行分隔符，保证未修改时重组后的 Markdown 源码 100% 字节一致。
 */
private fun splitInlineEditorSegments(raw: String): List<InlineEditorSegment> {
    val matches = MarkdownEngine.IMAGE_REGEX.findAll(raw).toList()
    if (matches.isEmpty()) return listOf(InlineEditorSegment.TextSeg(0, raw))

    val segments = mutableListOf<InlineEditorSegment>()
    var cursor = 0
    var textIdx = 0

    matches.forEachIndexed { ordinal, match ->
        val rawBefore = raw.substring(cursor, match.range.first)
        // 提取紧贴图片前的换行作为 leadingSep，避免文字块末尾出现多余空行
        val leadingNewlines = rawBefore.takeLastWhile { it == '\n' }
        val textBefore = rawBefore.dropLast(leadingNewlines.length)
        segments += InlineEditorSegment.TextSeg(textIdx++, textBefore)

        val nextStart = if (ordinal + 1 < matches.size) matches[ordinal + 1].range.first else raw.length
        val afterSlice = raw.substring(match.range.last + 1, nextStart)
        val trailingNewlines = afterSlice.takeWhile { it == '\n' }

        val altInfo = parseImageAlt(match.groupValues[1])
        val assetName = match.groupValues[2]
        segments += InlineEditorSegment.ImageSeg(
            ordinal = ordinal,
            rawMarkdown = match.value,
            assetName = assetName,
            altText = altInfo.cleanAlt,
            sizePercent = altInfo.sizePercent,
            align = altInfo.align,
            leadingSep = leadingNewlines,
            trailingSep = trailingNewlines
        )
        cursor = match.range.last + 1 + trailingNewlines.length
    }

    val tailText = if (cursor <= raw.length) raw.substring(cursor) else ""
    segments += InlineEditorSegment.TextSeg(textIdx, tailText)
    return segments
}

/** 将各文字块的实时内容与原地图片段无损拼回标准 Markdown 源码。 */
private fun reassembleInlineEditorSegments(
    segments: List<InlineEditorSegment>,
    textValues: List<String>
): String = buildString {
    var prevTextNonEmpty = false
    for (i in segments.indices) {
        when (val seg = segments[i]) {
            is InlineEditorSegment.TextSeg -> {
                val value = textValues.getOrElse(seg.textIndex) { seg.initialText }
                append(value)
                prevTextNonEmpty = value.isNotEmpty()
            }
            is InlineEditorSegment.ImageSeg -> {
                val lead = if (seg.leadingSep.isEmpty() && prevTextNonEmpty) "\n" else seg.leadingSep
                append(lead)
                append(seg.rawMarkdown)
                val nextSeg = segments.getOrNull(i + 1) as? InlineEditorSegment.TextSeg
                val nextValue = nextSeg?.let { ns -> textValues.getOrElse(ns.textIndex) { ns.initialText } }.orEmpty()
                val trail = if (seg.trailingSep.isEmpty() && nextValue.isNotEmpty()) "\n" else seg.trailingSep
                append(trail)
                prevTextNonEmpty = false
            }
        }
    }
}

private fun decodeImageAspectRatio(file: File): Float? {
    if (!file.exists()) return null
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, options)
    if (options.outWidth <= 0 || options.outHeight <= 0) return null
    val (w, h) = if (orientationSwapsAxes(readExifOrientation(file))) {
        options.outHeight to options.outWidth
    } else {
        options.outWidth to options.outHeight
    }
    return w.toFloat() / h.toFloat()
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TextNoteContent(
    textFieldState: TextFieldState,
    onContentChange: (String) -> Unit,
    focusRequester: FocusRequester,
    outputTransformation: MarkdownOutputTransformation,
    onPasteImages: (List<Uri>) -> Unit, // 🆕 v2.12.0
    modifier: Modifier = Modifier,
    onFocusChanged: (Boolean) -> Unit = {},
    onBeforeCheckboxToggle: () -> Unit = {},
    onActiveTextFieldStateChange: (TextFieldState) -> Unit = {},
    onImageTokensChange: ((MarkdownEngine.MarkdownBlock.Image, Int, ImageAlign, String) -> Unit)? = null,
    tapAnchor: TapAnchor? = null, // UI-Beta (E10): Tippstelle aus dem Lesemodus
    onTapAnchorApplied: () -> Unit = {}
) {
    // 🆕 v1.8.2 (IMPL_07): Migration zu TextFieldState-API für scrollState-Unterstützung
    // v1.9.0 (F07): TextFieldState now provided from parent for toolbar access
    // UI-Beta (E2): im neuen Design ohne Rahmen, Text an derselben Stelle wie im Lesemodus
    val frameless = LocalNewDesign.current
    val scrollState = rememberScrollState()
    val scope = rememberCoroutineScope() // 🆕 v2.12.0: async HTML-Konvertierung
    val context = LocalContext.current

    // Text-Änderungen aus dem Master-TextFieldState an ViewModel propagieren
    LaunchedEffect(textFieldState) {
        snapshotFlow { textFieldState.text.toString() }
            .drop(1) // skip initial hydration
            .collect { newText ->
                onContentChange(newText)
            }
    }

    val rawMasterText = textFieldState.text.toString()
    val hasEmbeddedImages = remember(rawMasterText) {
        MarkdownEngine.IMAGE_REGEX.containsMatchIn(rawMasterText)
    }

    // 🆕 v1.1.1-heynote: 当正文包含本地图片时，按实际图文顺序原地分段渲染（文字块 -> 原地内嵌图片 -> 文字块）
    if (hasEmbeddedImages) {
        SegmentedInlineMarkdownEditor(
            masterState = textFieldState,
            onContentChange = onContentChange,
            focusRequester = focusRequester,
            outputTransformation = outputTransformation,
            onPasteImages = onPasteImages,
            onFocusChanged = onFocusChanged,
            onBeforeCheckboxToggle = onBeforeCheckboxToggle,
            onActiveTextFieldStateChange = onActiveTextFieldStateChange,
            onImageTokensChange = onImageTokensChange,
            scrollState = scrollState,
            modifier = modifier
        )
        return
    }

    // 无图片快速路径：单字段直接绑定 master textFieldState，并同步当前激活编辑字段给底部工具栏
    LaunchedEffect(textFieldState) {
        onActiveTextFieldStateChange(textFieldState)
    }

    // Focus-State tracken für Auto-Scroll bei Tastaturöffnung
    var isFocused by remember { mutableStateOf(false) }

    // Layout-Result für Tap-to-Toggle (Task-Checkboxes)
    val textLayoutRef = remember { mutableStateOf<TextLayoutResult?>(null) }

    // E10: Cursor und Scroll an die Stelle, die im Lesemodus angetippt wurde.
    var anchored by remember { mutableStateOf(false) }
    LaunchedEffect(tapAnchor) {
        val anchor = tapAnchor ?: return@LaunchedEffect
        applyTapAnchor(anchor, textFieldState, scrollState, outputTransformation) {
            snapshotFlow { textLayoutRef.value }.filterNotNull().first()
        }
        anchored = true
        onTapAnchorApplied()
    }

    // 🆕 v1.8.2 (IMPL_07): Auto-Scroll zum Ende wenn Fokus erhalten (Tastatur öffnet sich)
    LaunchedEffect(isFocused) {
        if (isFocused && !anchored && tapAnchor == null) {
            delay(LAYOUT_DELAY_MS)
            scrollState.animateScrollTo(scrollState.maxValue)
        }
    }

    val cursorInView = remember { BringIntoViewRequester() }
    var viewportHeight by remember { mutableIntStateOf(0) }
    val anchorPending by rememberUpdatedState(tapAnchor != null && !anchored)
    if (frameless) {
        KeepCursorInView(cursorInView, textFieldState, outputTransformation, { viewportHeight }, { textLayoutRef.value }) {
            isFocused && !anchorPending
        }
    }

    val fieldModifier = Modifier
        .focusRequester(focusRequester)
        .onFocusChanged { focusState ->
            isFocused = focusState.isFocused
            if (focusState.isFocused) onActiveTextFieldStateChange(textFieldState)
            onFocusChanged(focusState.isFocused)
        }
        .contentReceiver { transferable ->
            handlePastedContent(transferable, context, textFieldState, scope, onPasteImages)
        }
    val checkboxTapModifier = Modifier.pointerInput(textFieldState, outputTransformation) {
        awaitPointerEventScope {
            while (true) {
                toggleTaskCheckbox(
                    event = awaitPointerEvent(PointerEventPass.Initial),
                    layout = textLayoutRef.value,
                    textFieldState = textFieldState,
                    outputTransformation = outputTransformation,
                    onBeforeToggle = onBeforeCheckboxToggle
                )
            }
        }
    }
    val keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences)

    if (frameless) {
        FramelessContentField(
            textFieldState = textFieldState,
            modifier = modifier.onSizeChanged { viewportHeight = it.height },
            scrollState = scrollState,
            fieldModifier = fieldModifier
                .bringIntoViewRequester(cursorInView)
                .padding(horizontal = Dimensions.SpacingSmall)
                .then(checkboxTapModifier),
            keyboardOptions = keyboardOptions,
            inputTransformation = ListContinuationInputTransformation,
            outputTransformation = outputTransformation,
            onTextLayout = { textLayoutRef.value = it }
        )
        return
    }

    val compactEditStyle = MaterialTheme.typography.bodyLarge.let { base ->
        base.copy(
            color = MaterialTheme.colorScheme.onSurface,
            lineHeight = if (base.fontSize.isSp) base.fontSize * 1.28f else base.lineHeight,
            platformStyle = PlatformTextStyle(includeFontPadding = false),
            lineHeightStyle = LineHeightStyle(
                alignment = LineHeightStyle.Alignment.Center,
                trim = LineHeightStyle.Trim.Both
            )
        )
    }

    OutlinedTextField(
        state = textFieldState,
        modifier = modifier.then(fieldModifier).then(checkboxTapModifier),
        textStyle = compactEditStyle,
        label = { Text(stringResource(R.string.content)) },
        keyboardOptions = keyboardOptions,
        shape = RoundedCornerShape(16.dp),
        scrollState = scrollState,
        inputTransformation = ListContinuationInputTransformation,
        outputTransformation = outputTransformation,
        onTextLayout = { getResult -> textLayoutRef.value = getResult() }
    )
}

/**
 * v1.1.1-heynote: 真正所见即所得（WYSIWYG）图文原地分段编辑器：
 * 按照图片在 Markdown 正文中的实际位置交替渲染「富文本文字块 -> 原地内嵌图片 -> 富文本文字块」，
 * 彻底消除“图片错位到文末”与“🖼 图片 / 正文内嵌图片 (N)”冗余占位。
 */
@OptIn(ExperimentalFoundationApi::class)
@Suppress("LongMethod", "CyclomaticComplexMethod")
@Composable
private fun SegmentedInlineMarkdownEditor(
    masterState: TextFieldState,
    onContentChange: (String) -> Unit,
    focusRequester: FocusRequester,
    outputTransformation: MarkdownOutputTransformation,
    onPasteImages: (List<Uri>) -> Unit,
    onFocusChanged: (Boolean) -> Unit,
    onBeforeCheckboxToggle: () -> Unit,
    onActiveTextFieldStateChange: (TextFieldState) -> Unit,
    onImageTokensChange: ((MarkdownEngine.MarkdownBlock.Image, Int, ImageAlign, String) -> Unit)?,
    scrollState: androidx.compose.foundation.ScrollState,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences)

    // 用于区分「外部变更（Undo/Redo/图片操作）」与「分段内打字」，避免反馈循环与光标跳动
    val lastSyncedMasterText = remember { mutableStateOf(masterState.text.toString()) }
    var structureVersion by remember { mutableIntStateOf(0) }

    LaunchedEffect(masterState) {
        snapshotFlow { masterState.text.toString() }.collect { externalText ->
            if (externalText != lastSyncedMasterText.value) {
                lastSyncedMasterText.value = externalText
                structureVersion++
            }
        }
    }

    var viewerAssetName by remember { mutableStateOf<String?>(null) }
    var menuImage by remember { mutableStateOf<InlineEditorSegment.ImageSeg?>(null) }
    var infoAssetFile by remember { mutableStateOf<File?>(null) }

    viewerAssetName?.let { asset ->
        ImageViewerDialog(assetName = asset, onDismiss = { viewerAssetName = null })
    }
    infoAssetFile?.let { file ->
        ImageInfoDialog(assetFile = file, onDismiss = { infoAssetFile = null })
    }

    key(structureVersion) {
        val segments = remember(structureVersion) {
            splitInlineEditorSegments(lastSyncedMasterText.value)
        }
        val textSegments = remember(segments) {
            segments.filterIsInstance<InlineEditorSegment.TextSeg>()
        }
        val segmentStates = remember(textSegments) {
            textSegments.map { seg -> TextFieldState(initialText = seg.initialText) }
        }
        val segmentLayouts = remember(textSegments) {
            List(textSegments.size) { mutableStateOf<TextLayoutResult?>(null) }
        }
        var focusedIdx by remember(structureVersion) { mutableIntStateOf(-1) }

        // 默认将最后一个文字块（或第一个非空文字块）绑定给底部格式工具栏，确保未手动点击时也可直接使用工具栏
        LaunchedEffect(segmentStates) {
            val defaultTarget = segmentStates.lastOrNull() ?: masterState
            onActiveTextFieldStateChange(defaultTarget)
        }

        // 监听任一文字块的编辑变化，实时重组标准 Markdown 并写回 masterState
        LaunchedEffect(segmentStates) {
            snapshotFlow { segmentStates.map { it.text.toString() } }
                .drop(1)
                .collect { values ->
                    val reassembled = reassembleInlineEditorSegments(segments, values)
                    if (reassembled != lastSyncedMasterText.value) {
                        val containsNewImageSyntax = values.any { MarkdownEngine.IMAGE_REGEX.containsMatchIn(it) }
                        lastSyncedMasterText.value = reassembled
                        masterState.edit { replace(0, length, reassembled) }
                        onContentChange(reassembled)
                        if (containsNewImageSyntax) {
                            // 用户刚在文字块中插入或粘贴了新图片，立即重建分段在原地呈现真实图片
                            structureVersion++
                        }
                    }
                }
        }

        Column(
            modifier = modifier
                .verticalScroll(scrollState)
                .padding(horizontal = Dimensions.SpacingSmall),
            verticalArrangement = Arrangement.spacedBy(Dimensions.SpacingSmall)
        ) {
            segments.forEach { seg ->
                when (seg) {
                    is InlineEditorSegment.TextSeg -> {
                        val segState = segmentStates[seg.textIndex]
                        val layoutRef = segmentLayouts[seg.textIndex]
                        val isFirstText = seg.textIndex == 0
                        val segFieldModifier = Modifier
                            .fillMaxWidth()
                            .then(if (isFirstText) Modifier.focusRequester(focusRequester) else Modifier)
                            .onFocusChanged { fs ->
                                if (fs.isFocused) {
                                    focusedIdx = seg.textIndex
                                    onActiveTextFieldStateChange(segState)
                                    onFocusChanged(true)
                                } else if (focusedIdx == seg.textIndex) {
                                    focusedIdx = -1
                                    onFocusChanged(false)
                                }
                            }
                            .contentReceiver { transferable ->
                                handlePastedContent(transferable, context, segState, scope, onPasteImages)
                            }
                            .pointerInput(segState, outputTransformation) {
                                awaitPointerEventScope {
                                    while (true) {
                                        toggleTaskCheckbox(
                                            event = awaitPointerEvent(PointerEventPass.Initial),
                                            layout = layoutRef.value,
                                            textFieldState = segState,
                                            outputTransformation = outputTransformation,
                                            onBeforeToggle = onBeforeCheckboxToggle
                                        )
                                    }
                                }
                            }

                        val segCompactEditStyle = MaterialTheme.typography.bodyLarge.let { base ->
                            base.copy(
                                color = MaterialTheme.colorScheme.onSurface,
                                lineHeight = if (base.fontSize.isSp) base.fontSize * 1.28f else base.lineHeight,
                                platformStyle = PlatformTextStyle(includeFontPadding = false),
                                lineHeightStyle = LineHeightStyle(
                                    alignment = LineHeightStyle.Alignment.Center,
                                    trim = LineHeightStyle.Trim.Both
                                )
                            )
                        }
                        BasicTextField(
                            state = segState,
                            modifier = segFieldModifier,
                            textStyle = segCompactEditStyle,
                            keyboardOptions = keyboardOptions,
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            inputTransformation = ListContinuationInputTransformation,
                            outputTransformation = outputTransformation,
                            onTextLayout = { getResult -> layoutRef.value = getResult() },
                            decorator = { innerTextField ->
                                Box(modifier = Modifier.fillMaxWidth()) {
                                    innerTextField()
                                }
                            }
                        )
                    }

                    is InlineEditorSegment.ImageSeg -> {
                        InlineEditableImageBlock(
                            image = seg,
                            onTap = { viewerAssetName = seg.assetName },
                            onLongPress = if (onImageTokensChange != null) ({ menuImage = seg }) else null
                        )
                    }
                }
            }
        }
    }

    // 长按图片弹出尺寸/对齐/说明文字调整菜单（与浏览态保持完全一致的排版能力）
    menuImage?.let { img ->
        val assetFile = remember(context, img.assetName) { AssetStore(context).getAssetFile(img.assetName) }
        ImageActionsMenu(
            assetFile = assetFile,
            currentSize = img.sizePercent,
            currentAlign = img.align,
            currentAlt = img.altText,
            onSelect = { size, align, alt ->
                menuImage = null
                onImageTokensChange?.invoke(
                    MarkdownEngine.MarkdownBlock.Image(
                        altText = img.altText,
                        assetName = img.assetName,
                        sizePercent = img.sizePercent,
                        align = img.align,
                        ordinal = img.ordinal
                    ),
                    size,
                    align,
                    alt
                )
            },
            onInfoClick = {
                menuImage = null
                infoAssetFile = assetFile
            },
            onCopyImage = null,
            onDismiss = { menuImage = null }
        )
    }
}

/**
 * 编辑态原地内嵌图片块：与 MarkdownPreview 保持 100% 一致的宽度比例、EXIF 宽高比和左/中/右对齐排版。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun InlineEditableImageBlock(
    image: InlineEditorSegment.ImageSeg,
    onTap: () -> Unit,
    onLongPress: (() -> Unit)?
) {
    val context = LocalContext.current
    val assetFile = remember(context, image.assetName) { AssetStore(context).getAssetFile(image.assetName) }
    var loadFailed by remember(image.assetName) { mutableStateOf(false) }
    val aspect = remember(assetFile) { decodeImageAspectRatio(assetFile) }

    val fraction = (image.sizePercent.coerceIn(10, 100)) / 100f
    val rest = (1f - fraction).coerceAtLeast(0f)

    Row(modifier = Modifier.fillMaxWidth()) {
        when (image.align) {
            ImageAlign.CENTER -> if (rest > 0f) Spacer(modifier = Modifier.weight(rest / 2f))
            ImageAlign.RIGHT -> if (rest > 0f) Spacer(modifier = Modifier.weight(rest))
            ImageAlign.LEFT, ImageAlign.INLINE -> Unit
        }
        Box(modifier = Modifier.weight(fraction)) {
            if (!assetFile.exists() || loadFailed || aspect == null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.shapes.small)
                        .padding(Dimensions.SpacingMediumLarge)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.BrokenImage,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.width(Dimensions.SpacingMedium))
                    Text(
                        text = image.altText.ifBlank { stringResource(R.string.markdown_image_missing) },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                key(image.assetName, image.sizePercent) {
                    AsyncImage(
                        model = assetFile,
                        contentDescription = image.altText.ifBlank { null },
                        contentScale = ContentScale.Fit,
                        onError = { loadFailed = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(aspect)
                            .clip(RoundedCornerShape(8.dp))
                            .combinedClickable(onClick = onTap, onLongClick = onLongPress)
                    )
                }
            }
        }
        when (image.align) {
            ImageAlign.CENTER -> if (rest > 0f) Spacer(modifier = Modifier.weight(rest / 2f))
            ImageAlign.LEFT, ImageAlign.INLINE -> if (rest > 0f) Spacer(modifier = Modifier.weight(rest))
            ImageAlign.RIGHT -> Unit
        }
    }
}

@Composable
private fun KeepCursorInView(
    requester: BringIntoViewRequester,
    textFieldState: TextFieldState,
    outputTransformation: MarkdownOutputTransformation,
    viewportHeight: () -> Int,
    layout: () -> TextLayoutResult?,
    active: () -> Boolean
) {
    LaunchedEffect(requester, outputTransformation) {
        snapshotFlow { viewportHeight() }.collectLatest {
            val result = layout() ?: return@collectLatest
            if (!active()) return@collectLatest
            val cursor = outputTransformation.toDisplayOffset(textFieldState.text, textFieldState.selection.end)
            requester.bringIntoView(result.getCursorRect(cursor.coerceAtMost(result.layoutInput.text.length)))
        }
    }
}

/**
 * 🆕 v2.12.0: Paste-Handler für das Content-Feld. Bilder zuerst („Bild kopieren"
 * in Chrome legt Uri **und** ein <img>-HTML-Fragment in die ClipData — das Bild ist
 * das, was der Nutzer will), dann HTML→Markdown. Rückgabe `null` = konsumiert,
 * sonst geht [transferable] den normalen Paste-Weg.
 */
@OptIn(ExperimentalFoundationApi::class)
private fun handlePastedContent(
    transferable: TransferableContent,
    context: Context,
    textFieldState: TextFieldState,
    scope: CoroutineScope,
    onPasteImages: (List<Uri>) -> Unit
): TransferableContent? {
    val clipData = transferable.clipEntry.clipData
    val imageUris = (0 until clipData.itemCount)
        .mapNotNull { clipData.getItemAt(it).uri }
        .filter { context.contentResolver.getType(it)?.startsWith("image/") == true }
    if (imageUris.isNotEmpty()) {
        onPasteImages(imageUris)
        return null
    }

    val htmlItem = transferable.clipEntry.firstHtmlItem()
    val html = htmlItem?.htmlText
    if (html == null || !HtmlToMarkdown.hasRichContent(html)) {
        return transferable // nicht zuständig → normaler Paste
    }
    val measured = HtmlToMarkdown.stripStyleAttributes(html).length
    if (measured > HtmlToMarkdown.MAX_HTML_LENGTH) {
        Logger.d("HtmlPaste", "over cap: raw=${html.length} stripped=$measured → plaintext fallback")
        return transferable // nicht zuständig → normaler Paste
    }

    val plain = htmlItem.coerceToText(context)?.toString().orEmpty()
    val sel = textFieldState.selection
    val start = sel.min
    textFieldState.edit {
        if (!sel.collapsed) delete(sel.min, sel.max)
        if (plain.isNotEmpty()) {
            insert(start, plain)
            selection = TextRange(start + plain.length)
        } else {
            selection = TextRange(start)
        }
    }
    scope.launch {
        val markdown = withContext(Dispatchers.Default) { HtmlToMarkdown.convert(html, plain) }
        if (markdown == plain) Logger.d("HtmlPaste", "convert() returned fallback: raw=${html.length}")
        val end = start + plain.length
        if (markdown != plain &&
            textFieldState.text.length >= end &&
            textFieldState.text.subSequence(start, end).toString() == plain
        ) {
            textFieldState.edit {
                replace(start, end, markdown)
                selection = TextRange(start + markdown.length)
            }
        }
    }
    return null // konsumiert
}

/** First ClipData.Item carrying a non-blank `text/html` payload, or null. */
private fun ClipEntry.firstHtmlItem(): android.content.ClipData.Item? {
    val data = clipData
    for (i in 0 until data.itemCount) {
        val item = data.getItemAt(i)
        if (!item.htmlText.isNullOrBlank()) return item
    }
    return null
}

/** Tipp auf `☐`/`☑` am Zeilenanfang schaltet die Aufgabe im WYSIWYG-Editor direkt um. */
private fun toggleTaskCheckbox(
    event: PointerEvent,
    layout: TextLayoutResult?,
    textFieldState: TextFieldState,
    outputTransformation: MarkdownOutputTransformation,
    onBeforeToggle: () -> Unit = {}
) {
    if (event.type != PointerEventType.Press) return
    val tapPos = event.changes.firstOrNull()?.position ?: return
    if (layout == null) return
    val rawText = textFieldState.text.toString()
    val charOff = outputTransformation.toSourceOffset(rawText, layout.getOffsetForPosition(tapPos))
    val lineStartOff = rawText.lastIndexOf('\n', (charOff - 1).coerceAtLeast(0))
        .let { if (it < 0) 0 else it + 1 }
    val lineEndOff = rawText.indexOf('\n', lineStartOff).let { if (it < 0) rawText.length else it }
    val rawLine = rawText.substring(lineStartOff, lineEndOff)
    val indentLen = rawLine.takeWhile { it == ' ' || it == '\t' }.length
    if (charOff - (lineStartOff + indentLen) > CHECKBOX_TAP_PREFIX_COLS) return
    val taskMatch = MarkdownEngine.TASK_LIST_REGEX.matchEntire(rawLine) ?: return
    val isChecked = taskMatch.groupValues[1].equals("x", ignoreCase = true)
    val open = lineStartOff + rawLine.indexOf('[')
    val close = lineStartOff + rawLine.indexOf(']')
    onBeforeToggle()
    textFieldState.edit {
        replace(open + 1, close, if (isChecked) " " else "x")
    }
}

private val ENTER_TASK_REGEX = Regex("""^(\s*)([-*+])\s+\[[ xX]?\](?:\s+(.*))?$""")
private val ENTER_BULLET_REGEX = Regex("""^(\s*)([-*+])\s+(.*)$""")
private val ENTER_ORDERED_REGEX = Regex("""^(\s*)(\d+)\.\s+(.*)$""")

/**
 * 编辑态回车自动续行与编号递增：
 * - 待办（`- [ ] ` / `- [x] `）：续行 `- [ ] `，空行回车退出待办列表；
 * - 项目符号（`- ` / `* ` / `+ `）：续行同符号，空行回车退出符号列表；
 * - 编号（`1. ` / `2. `）：自动递增为 `2. ` / `3. ` 并顺延重排后续同级编号，空行回车退出编号列表。
 */
internal object ListContinuationInputTransformation : InputTransformation {
    override fun TextFieldBuffer.transformInput() {
        val current = toString()
        val old = originalText.toString()
        if (!selection.collapsed || selection.start <= 0) return
        val newlinePos = selection.start - 1
        if (newlinePos !in current.indices || current[newlinePos] != '\n') return

        val oldSelMin = originalSelection.min.coerceIn(0, old.length)
        val oldSelMax = originalSelection.max.coerceIn(oldSelMin, old.length)
        val selectedNewlines = if (oldSelMax > oldSelMin) {
            old.substring(oldSelMin, oldSelMax).count { it == '\n' }
        } else {
            0
        }
        val insertedNewlines = current.count { it == '\n' } - (old.count { it == '\n' } - selectedNewlines)
        if (insertedNewlines != 1) return

        val prevLineStart = if (newlinePos == 0) 0 else current.lastIndexOf('\n', newlinePos - 1) + 1
        if (isInsideFencedCodeBlock(current, prevLineStart)) return

        val prevLine = current.substring(prevLineStart, newlinePos)
        val atEndOfLine = newlinePos + 1 >= current.length || current[newlinePos + 1] == '\n'

        ENTER_TASK_REGEX.matchEntire(prevLine)?.let { match ->
            val indent = match.groupValues[1]
            val marker = match.groupValues[2]
            val body = match.groupValues[3]
            if (body.isBlank() && atEndOfLine) {
                replace(prevLineStart, newlinePos + 1, "")
                selection = TextRange(prevLineStart)
            } else {
                val nextPrefix = "$indent$marker [ ] "
                insert(newlinePos + 1, nextPrefix)
                selection = TextRange(newlinePos + 1 + nextPrefix.length)
            }
            return
        }

        ENTER_BULLET_REGEX.matchEntire(prevLine)?.let { match ->
            val indent = match.groupValues[1]
            val marker = match.groupValues[2]
            val body = match.groupValues[3]
            if (body.isBlank() && atEndOfLine) {
                replace(prevLineStart, newlinePos + 1, "")
                selection = TextRange(prevLineStart)
            } else {
                val nextPrefix = "$indent$marker "
                insert(newlinePos + 1, nextPrefix)
                selection = TextRange(newlinePos + 1 + nextPrefix.length)
            }
            return
        }

        ENTER_ORDERED_REGEX.matchEntire(prevLine)?.let { match ->
            val indent = match.groupValues[1]
            val num = match.groupValues[2].toIntOrNull() ?: return
            val body = match.groupValues[3]
            if (body.isBlank() && atEndOfLine) {
                replace(prevLineStart, newlinePos + 1, "")
                selection = TextRange(prevLineStart)
            } else {
                val nextNum = num + 1
                val nextPrefix = "$indent$nextNum. "
                insert(newlinePos + 1, nextPrefix)
                val newCursor = newlinePos + 1 + nextPrefix.length
                renumberFollowingOrderedItems(indent, nextNum + 1, newCursor)
                selection = TextRange(newCursor)
            }
        }
    }

    private fun isInsideFencedCodeBlock(text: String, offset: Int): Boolean {
        if (offset <= 0) return false
        var fenceCount = 0
        var lineStart = 0
        while (lineStart < offset) {
            val nl = text.indexOf('\n', lineStart)
            val lineEnd = if (nl < 0 || nl > offset) offset else nl
            if (text.substring(lineStart, lineEnd).trimStart().startsWith("```")) {
                fenceCount++
            }
            if (nl < 0 || nl >= offset) break
            lineStart = nl + 1
        }
        return fenceCount % 2 == 1
    }

    private fun TextFieldBuffer.renumberFollowingOrderedItems(
        indent: String,
        startNumber: Int,
        afterOffset: Int
    ) {
        val text = toString()
        val firstNextNewline = text.indexOf('\n', afterOffset)
        if (firstNextNewline < 0 || firstNextNewline + 1 >= text.length) return

        val replacements = mutableListOf<Triple<Int, Int, String>>()
        var expected = startNumber
        var lineStart = firstNextNewline + 1
        while (lineStart < text.length) {
            val nl = text.indexOf('\n', lineStart)
            val lineEnd = if (nl < 0) text.length else nl
            val line = text.substring(lineStart, lineEnd)
            val m = ENTER_ORDERED_REGEX.matchEntire(line) ?: break
            if (m.groupValues[1] != indent) break
            val existingNumStr = m.groupValues[2]
            val existingNum = existingNumStr.toIntOrNull() ?: break
            if (existingNum != expected) {
                val numStart = lineStart + indent.length
                replacements += Triple(numStart, numStart + existingNumStr.length, expected.toString())
            }
            expected++
            if (nl < 0) break
            lineStart = nl + 1
        }
        for ((start, end, replacement) in replacements.asReversed()) {
            replace(start, end, replacement)
        }
    }
}
// Version: V2.0-HeyNote
