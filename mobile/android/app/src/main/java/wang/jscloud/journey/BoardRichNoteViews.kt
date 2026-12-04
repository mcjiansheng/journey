package wang.jscloud.journey

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.FormatAlignLeft
import androidx.compose.material.icons.automirrored.outlined.FormatAlignRight
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.FormatAlignCenter
import androidx.compose.material.icons.outlined.FormatBold
import androidx.compose.material.icons.outlined.FormatItalic
import androidx.compose.material.icons.outlined.FormatListNumbered
import androidx.compose.material.icons.outlined.FormatStrikethrough
import androidx.compose.material.icons.outlined.FormatUnderlined
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.max
import org.json.JSONObject

fun resolveNoteTextColor(
    colorId: String?,
    defaultInk: Color,
    designColors: DesignTokens.Colors,
): Color =
    when (colorId) {
        "red" -> resolveBoardTokenColor("var(--ink-red)", designColors)
        "orange" -> resolveBoardTokenColor("var(--ink-orange)", designColors)
        "blue" -> resolveBoardTokenColor("var(--ink-blue)", designColors)
        "purple" -> resolveBoardTokenColor("var(--ink-purple)", designColors)
        "accent" -> resolveBoardTokenColor("var(--ink-accent)", designColors)
        else -> defaultInk
    }

private fun spanStyleFor(
    style: RichInlineStyle,
    defaultInk: Color,
    designColors: DesignTokens.Colors,
    checkedLine: Boolean,
): SpanStyle {
    val decorations = mutableListOf<TextDecoration>()
    if (style.underline) decorations.add(TextDecoration.Underline)
    if (style.strike || checkedLine) decorations.add(TextDecoration.LineThrough)
    val baseColor =
        if (style.color != null) resolveNoteTextColor(style.color, defaultInk, designColors)
        else if (checkedLine) defaultInk.copy(alpha = 0.50f)
        else defaultInk
    return SpanStyle(
        color = baseColor,
        fontWeight = if (style.bold) FontWeight(720) else null,
        fontStyle = if (style.italic) FontStyle.Italic else null,
        textDecoration = if (decorations.isEmpty()) null else TextDecoration.combine(decorations),
    )
}

fun buildRichRunAnnotatedString(
    runs: List<RichTextRun>,
    defaultInk: Color,
    designColors: DesignTokens.Colors,
    checkedLine: Boolean = false,
): AnnotatedString =
    buildAnnotatedString {
        for (run in runs) {
            if (run.text.isEmpty()) continue
            val start = length
            append(run.text)
            addStyle(spanStyleFor(run.style, defaultInk, designColors, checkedLine), start, length)
        }
    }

fun buildCharStyledAnnotatedString(
    text: String,
    charStyles: List<RichInlineStyle>,
    defaultInk: Color,
    designColors: DesignTokens.Colors,
    checkedLine: Boolean = false,
): AnnotatedString =
    buildAnnotatedString {
        append(text)
        if (text.isEmpty()) return@buildAnnotatedString
        var start = 0
        var cur = charStyles.getOrElse(0) { RichInlineStyle() }
        for (i in 1 until text.length) {
            val next = charStyles.getOrElse(i) { RichInlineStyle() }
            if (next != cur) {
                addStyle(spanStyleFor(cur, defaultInk, designColors, checkedLine), start, i)
                start = i
                cur = next
            }
        }
        addStyle(spanStyleFor(cur, defaultInk, designColors, checkedLine), start, text.length)
    }

private fun textAlignFor(align: String?): TextAlign =
    when (align) {
        "center" -> TextAlign.Center
        "right" -> TextAlign.End
        else -> TextAlign.Start
    }

/**
 * Renders formatted note content on the canvas (`board.css` "Rich note text" + `BoardItem.jsx`).
 * Checklist boxes toggle directly on pointer tap without entering edit mode.
 */
@Composable
fun RichNoteContentView(
    itemId: String,
    content: JSONObject,
    style: JSONObject,
    defaultInk: Color,
    designColors: DesignTokens.Colors,
    locked: Boolean,
    marqueeActive: Boolean,
    onChecklistToggle: ((Int) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val htmlKey = content.s("html")
    val textKey = content.s("text")
    val doc = remember(htmlKey, textKey) { parseRichNoteHtml(noteSourceHtml(content)) }
    val fontSizeSp = noteFontSizeSp(style.s("fontSize"))
    val lineHeightSp = fontSizeSp * 1.45f

    if (doc.isEmpty()) {
        Text(
            text = "写点什么",
            color = defaultInk.copy(alpha = 0.45f),
            fontSize = fontSizeSp.sp,
            lineHeight = lineHeightSp.sp,
            overflow = TextOverflow.Clip,
            modifier = modifier,
        )
        return
    }

    val listMarginV = (fontSizeSp * 0.15f).dp
    val liMarginV = (fontSizeSp * 0.05f).dp
    val listGutter = (fontSizeSp * 1.35f).dp
    val checkGutter = max(24f, fontSizeSp * 1.55f).dp
    val checkBoxSize = (fontSizeSp * 0.95f).dp
    val checkCorner = (fontSizeSp * 0.25f).dp
    val checkTopOffset = (fontSizeSp * 0.22f).dp

    Column(modifier = modifier) {
        var orderedCounter = 0
        var prevKind: RichBlockKind? = null

        doc.blocks.forEachIndexed { idx, block ->
            val isList = block.kind != RichBlockKind.PARAGRAPH
            val prevWasSameList = prevKind == block.kind && isList
            if (isList && !prevWasSameList) {
                Spacer(Modifier.height(listMarginV))
                orderedCounter = 0
            }
            if (block.kind == RichBlockKind.ORDERED) {
                orderedCounter += 1
            }

            val annotated =
                remember(block, defaultInk, designColors) {
                    buildRichRunAnnotatedString(
                        runs = block.runs,
                        defaultInk = defaultInk,
                        designColors = designColors,
                        checkedLine = block.kind == RichBlockKind.CHECK && block.checked,
                    )
                }
            val align = textAlignFor(block.align)

            when (block.kind) {
                RichBlockKind.PARAGRAPH -> {
                    Text(
                        text = if (annotated.isEmpty()) AnnotatedString(" ") else annotated,
                        color = defaultInk,
                        fontSize = fontSizeSp.sp,
                        lineHeight = lineHeightSp.sp,
                        textAlign = align,
                        overflow = TextOverflow.Clip,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                RichBlockKind.BULLET -> {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = liMarginV),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Text(
                            text = "•",
                            color = defaultInk,
                            fontSize = fontSizeSp.sp,
                            lineHeight = lineHeightSp.sp,
                            modifier = Modifier.width(listGutter),
                        )
                        Text(
                            text = annotated,
                            color = defaultInk,
                            fontSize = fontSizeSp.sp,
                            lineHeight = lineHeightSp.sp,
                            textAlign = align,
                            overflow = TextOverflow.Clip,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                RichBlockKind.ORDERED -> {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = liMarginV),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Text(
                            text = "$orderedCounter.",
                            color = defaultInk,
                            fontSize = fontSizeSp.sp,
                            lineHeight = lineHeightSp.sp,
                            modifier = Modifier.width(listGutter),
                        )
                        Text(
                            text = annotated,
                            color = defaultInk,
                            fontSize = fontSizeSp.sp,
                            lineHeight = lineHeightSp.sp,
                            textAlign = align,
                            overflow = TextOverflow.Clip,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                RichBlockKind.CHECK -> {
                    val canToggle = !locked && !marqueeActive && onChecklistToggle != null
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = liMarginV),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Box(
                            modifier =
                                Modifier.width(checkGutter)
                                    .heightIn(min = lineHeightSp.dp)
                                    .then(
                                        if (canToggle) {
                                            Modifier.clickable { onChecklistToggle?.invoke(idx) }
                                        } else {
                                            Modifier
                                        }
                                    )
                                    .semantics {
                                        testTag = "board-note-check-$itemId-$idx"
                                        role = Role.Checkbox
                                        stateDescription = if (block.checked) "已完成" else "未完成"
                                        contentDescription = block.plainText.ifEmpty { "清单项" }
                                    },
                            contentAlignment = Alignment.TopStart,
                        ) {
                            Box(
                                modifier =
                                    Modifier.offset(y = checkTopOffset)
                                        .size(checkBoxSize)
                                        .clip(RoundedCornerShape(checkCorner))
                                        .background(if (block.checked) designColors.primary else Color.Transparent)
                                        .border(
                                            1.5.dp,
                                            if (block.checked) designColors.primary else defaultInk.copy(alpha = 0.55f),
                                            RoundedCornerShape(checkCorner),
                                        ),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (block.checked) {
                                    Icon(
                                        Icons.Outlined.Check,
                                        contentDescription = null,
                                        tint = designColors.onPrimary,
                                        modifier = Modifier.size((fontSizeSp * 0.68f).dp),
                                    )
                                }
                            }
                        }
                        Text(
                            text = annotated,
                            color = if (block.checked) defaultInk.copy(alpha = 0.50f) else defaultInk,
                            fontSize = fontSizeSp.sp,
                            lineHeight = lineHeightSp.sp,
                            textAlign = align,
                            overflow = TextOverflow.Clip,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            val nextKind = doc.blocks.getOrNull(idx + 1)?.kind
            if (isList && nextKind != block.kind) {
                Spacer(Modifier.height(listMarginV))
            }
            prevKind = block.kind
        }
    }
}

fun measureRichNoteHeightDp(
    doc: RichNoteDocument,
    fontSizeKey: String,
    variant: String,
    frameW: Double,
    measurer: TextMeasurer,
    density: Density,
    defaultInk: Color,
    designColors: DesignTokens.Colors,
): Double {
    val fontSizeSp = noteFontSizeSp(fontSizeKey)
    val lineHeightSp = fontSizeSp * 1.45f
    val topPad = if (variant == "tape") 24.0 else 16.0
    val bottomPad = if (variant == "torn") 22.0 else 16.0
    val contentW = max(40.0, frameW - 32.0)

    if (doc.isEmpty()) {
        val res =
            measurer.measure(
                text = "写点什么",
                style = TextStyle(fontSize = fontSizeSp.sp, lineHeight = lineHeightSp.sp),
                constraints = Constraints(maxWidth = with(density) { contentW.dp.roundToPx() }),
            )
        return res.size.height / density.density.toDouble() + topPad + bottomPad
    }

    var totalDp = topPad + bottomPad
    var prevKind: RichBlockKind? = null
    doc.blocks.forEachIndexed { idx, block ->
        val isList = block.kind != RichBlockKind.PARAGRAPH
        if (isList && prevKind != block.kind) totalDp += fontSizeSp * 0.15
        val gutterDp =
            when (block.kind) {
                RichBlockKind.PARAGRAPH -> 0.0
                RichBlockKind.CHECK -> max(24.0, fontSizeSp * 1.55)
                RichBlockKind.BULLET, RichBlockKind.ORDERED -> fontSizeSp * 1.35
            }
        val availW = max(24.0, contentW - gutterDp)
        val annotated =
            buildRichRunAnnotatedString(
                runs = block.runs,
                defaultInk = defaultInk,
                designColors = designColors,
                checkedLine = block.kind == RichBlockKind.CHECK && block.checked,
            )
        val res =
            measurer.measure(
                text = if (annotated.isEmpty()) AnnotatedString(" ") else annotated,
                style = TextStyle(fontSize = fontSizeSp.sp, lineHeight = lineHeightSp.sp),
                constraints = Constraints(maxWidth = with(density) { availW.dp.roundToPx() }),
            )
        totalDp += res.size.height / density.density.toDouble()
        if (isList) {
            totalDp += fontSizeSp * 0.10
            if (doc.blocks.getOrNull(idx + 1)?.kind != block.kind) {
                totalDp += fontSizeSp * 0.15
            }
        }
        prevKind = block.kind
    }
    return totalDp
}

/**
 * Rich-text sticky note editor with floating-style [NoteFormatBar] matching web `NoteFormatBar.jsx`:
 * bold, italic, underline, strike, bullet/numbered/checklist, left/center/right align, s/m/l font sizes,
 * and 6 `NOTE_TEXT_COLORS`.
 */
@Composable
fun BoardRichNoteEditDialog(
    item: JSONObject,
    onCommit: (text: String, html: String, fontSize: String, autoHeight: Double?) -> Unit,
    onDismiss: () -> Unit,
    designColors: DesignTokens.Colors,
    palette: JourneyPalette,
) {
    val itemId = item.s("id")
    val content = itemContentObj(item)
    val style = itemStyleObj(item)
    val frame = itemBoardFrame(item)
    val variant = style.s("variant").ifBlank { "plain" }
    val isKraft = variant == "kraft"
    val noteBg =
        if (isKraft) BOARD_KRAFT_BG
        else resolveNoteCardColor(style.s("color").ifBlank { null }, designColors)
    val defaultInk = if (isKraft) BOARD_KRAFT_INK else palette.text

    var editorState by remember(itemId) { mutableStateOf(RichNoteEditorState.fromNote(content, style)) }
    var colorsOpen by remember { mutableStateOf(false) }
    val compositions = remember(itemId) { mutableStateMapOf<String, TextRange?>() }
    val focusRequesters = remember(itemId) { mutableMapOf<String, FocusRequester>() }
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current

    fun requesterFor(id: String): FocusRequester =
        focusRequesters.getOrPut(id) { FocusRequester() }

    LaunchedEffect(editorState.focusedIndex, editorState.blocks.size) {
        val target = editorState.blocks.getOrNull(editorState.focusedIndex) ?: return@LaunchedEffect
        runCatching { requesterFor(target.id).requestFocus() }
    }

    fun saveAndClose() {
        val (plain, html) = editorState.toCommitResult()
        val measuredDp =
            measureRichNoteHeightDp(
                doc = editorState.toDocument(),
                fontSizeKey = editorState.fontSize,
                variant = variant,
                frameW = frame.w,
                measurer = measurer,
                density = density,
                defaultInk = defaultInk,
                designColors = designColors,
            )
        val taller = computeNoteAutoHeight(frame.h, measuredDp)
        onCommit(plain, html, editorState.fontSize, taller)
    }

    val activeInline = editorState.activeInlineStyle()
    val activeKind = editorState.activeBlockKind()
    val activeAlign = editorState.activeAlign()
    val fontSizeSp = noteFontSizeSp(editorState.fontSize)
    val lineHeightSp = fontSizeSp * 1.45f

    Dialog(
        onDismissRequest = ::saveAndClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier =
                Modifier.fillMaxWidth(0.95f)
                    .imePadding()
                    .semantics { testTag = "board-edit-note-dialog" },
            shape = RoundedCornerShape(22.dp),
            color = palette.elevated,
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("编辑便签", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = palette.text)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        TextButton(
                            onClick = { editorState = editorState.selectCurrentBlock() },
                            modifier =
                                Modifier.semantics {
                                    testTag = "board-fmt-select-block"
                                    contentDescription = "全选当前段落"
                                },
                        ) {
                            Text("全选本段", fontSize = 12.sp)
                        }
                        TextButton(
                            onClick = onDismiss,
                            modifier = Modifier.semantics { testTag = "board-edit-note-cancel" },
                        ) {
                            Text("取消")
                        }
                        Button(
                            onClick = ::saveAndClose,
                            modifier = Modifier.semantics { testTag = "board-edit-note-save" },
                        ) {
                            Text("完成")
                        }
                    }
                }

                // Format Bar (NoteFormatBar.jsx parity)
                Surface(
                    modifier =
                        Modifier.fillMaxWidth()
                            .semantics {
                                testTag = "board-note-format-bar"
                                contentDescription = "便签文字格式"
                            },
                    shape = RoundedCornerShape(14.dp),
                    color = palette.card,
                    border = BorderStroke(1.dp, palette.border),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            FormatIconBtn(
                                icon = Icons.Outlined.FormatBold,
                                label = "粗体",
                                tag = "board-fmt-bold",
                                active = activeInline.bold,
                                palette = palette,
                                onClick = { editorState = editorState.toggleBold() },
                            )
                            FormatIconBtn(
                                icon = Icons.Outlined.FormatItalic,
                                label = "斜体",
                                tag = "board-fmt-italic",
                                active = activeInline.italic,
                                palette = palette,
                                onClick = { editorState = editorState.toggleItalic() },
                            )
                            FormatIconBtn(
                                icon = Icons.Outlined.FormatUnderlined,
                                label = "下划线",
                                tag = "board-fmt-underline",
                                active = activeInline.underline,
                                palette = palette,
                                onClick = { editorState = editorState.toggleUnderline() },
                            )
                            FormatIconBtn(
                                icon = Icons.Outlined.FormatStrikethrough,
                                label = "删除线",
                                tag = "board-fmt-strike",
                                active = activeInline.strike,
                                palette = palette,
                                onClick = { editorState = editorState.toggleStrike() },
                            )
                            FormatDivider(palette)
                            FormatIconBtn(
                                icon = Icons.AutoMirrored.Outlined.FormatListBulleted,
                                label = "项目符号列表",
                                tag = "board-fmt-ul",
                                active = activeKind == RichBlockKind.BULLET,
                                palette = palette,
                                onClick = { editorState = editorState.toggleListKind(RichBlockKind.BULLET) },
                            )
                            FormatIconBtn(
                                icon = Icons.Outlined.FormatListNumbered,
                                label = "编号列表",
                                tag = "board-fmt-ol",
                                active = activeKind == RichBlockKind.ORDERED,
                                palette = palette,
                                onClick = { editorState = editorState.toggleListKind(RichBlockKind.ORDERED) },
                            )
                            FormatIconBtn(
                                icon = Icons.Outlined.CheckBox,
                                label = "勾选清单",
                                tag = "board-fmt-check",
                                active = activeKind == RichBlockKind.CHECK,
                                palette = palette,
                                onClick = { editorState = editorState.toggleListKind(RichBlockKind.CHECK) },
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            FormatIconBtn(
                                icon = Icons.AutoMirrored.Outlined.FormatAlignLeft,
                                label = "左对齐",
                                tag = "board-fmt-align-left",
                                active = activeAlign == "left",
                                palette = palette,
                                onClick = { editorState = editorState.setAlign("left") },
                            )
                            FormatIconBtn(
                                icon = Icons.Outlined.FormatAlignCenter,
                                label = "居中",
                                tag = "board-fmt-align-center",
                                active = activeAlign == "center",
                                palette = palette,
                                onClick = { editorState = editorState.setAlign("center") },
                            )
                            FormatIconBtn(
                                icon = Icons.AutoMirrored.Outlined.FormatAlignRight,
                                label = "右对齐",
                                tag = "board-fmt-align-right",
                                active = activeAlign == "right",
                                palette = palette,
                                onClick = { editorState = editorState.setAlign("right") },
                            )
                            FormatDivider(palette)
                            val sizeSpMap = mapOf("s" to 11.sp, "m" to 14.sp, "l" to 18.sp)
                            NOTE_FONT_SIZES.forEach { (szKey, szLabel) ->
                                val isActive = editorState.fontSize == szKey
                                Box(
                                    modifier =
                                        Modifier.size(width = 34.dp, height = 38.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(if (isActive) palette.primary.copy(alpha = 0.18f) else Color.Transparent)
                                            .clickable { editorState = editorState.setFontSize(szKey) }
                                            .semantics {
                                                testTag = "board-fmt-size-$szKey"
                                                contentDescription = szLabel
                                                selected = isActive
                                                stateDescription = if (isActive) "已选中" else "未选中"
                                            },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = "A",
                                        fontSize = sizeSpMap[szKey] ?: 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isActive) palette.primary else palette.text,
                                    )
                                }
                            }
                            FormatDivider(palette)
                            Box(
                                modifier =
                                    Modifier.size(38.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (colorsOpen) palette.primary.copy(alpha = 0.18f) else Color.Transparent)
                                        .clickable { colorsOpen = !colorsOpen }
                                        .semantics {
                                            testTag = "board-fmt-color"
                                            contentDescription = "文字颜色"
                                            selected = colorsOpen
                                        },
                                contentAlignment = Alignment.Center,
                            ) {
                                val dotColor =
                                    if (activeInline.color != null) {
                                        resolveNoteTextColor(activeInline.color, palette.text, designColors)
                                    } else {
                                        null
                                    }
                                val brush =
                                    if (dotColor != null) {
                                        SolidColor(dotColor)
                                    } else {
                                        Brush.sweepGradient(
                                            listOf(
                                                designColors.inkRed,
                                                designColors.inkOrange,
                                                designColors.inkBlue,
                                                designColors.inkPurple,
                                                designColors.inkRed,
                                            )
                                        )
                                    }
                                Box(
                                    Modifier.size(18.dp)
                                        .clip(CircleShape)
                                        .background(brush)
                                        .border(1.dp, palette.text.copy(alpha = 0.2f), CircleShape)
                                )
                            }
                        }

                        if (colorsOpen) {
                            HorizontalDivider(color = palette.border)
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                horizontalArrangement = Arrangement.SpaceEvenly,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                NOTE_TEXT_COLORS.forEach { spec ->
                                    val isCurrent =
                                        (spec.id == "ink" && activeInline.color == null) ||
                                            activeInline.color == spec.id
                                    val swatchColor = resolveNoteTextColor(spec.id, palette.text, designColors)
                                    Box(
                                        modifier =
                                            Modifier.size(38.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(if (isCurrent) palette.primary.copy(alpha = 0.16f) else Color.Transparent)
                                                .clickable {
                                                    editorState = editorState.setTextColor(spec.id)
                                                    colorsOpen = false
                                                }
                                                .semantics {
                                                    testTag = "board-fmt-color-${spec.id}"
                                                    contentDescription = "文字颜色：${spec.name}"
                                                    selected = isCurrent
                                                },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Box(
                                            Modifier.size(20.dp)
                                                .clip(CircleShape)
                                                .background(swatchColor)
                                                .border(
                                                    width = if (isCurrent) 2.dp else 1.dp,
                                                    color = if (isCurrent) palette.primary else palette.text.copy(alpha = 0.25f),
                                                    shape = CircleShape,
                                                )
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Rich Note Paper Editor Surface
                Surface(
                    modifier =
                        Modifier.fillMaxWidth()
                            .heightIn(min = 160.dp, max = 280.dp),
                    shape = RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp, bottomEnd = 20.dp, bottomStart = 10.dp),
                    color = noteBg,
                    border = BorderStroke(1.dp, palette.border),
                ) {
                    Column(
                        modifier =
                            Modifier.fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        var orderedCounter = 0
                        editorState.blocks.forEachIndexed { idx, block ->
                            if (block.kind == RichBlockKind.ORDERED) orderedCounter += 1
                            else orderedCounter = 0

                            val visualTransformation =
                                remember(block.text, block.charStyles, block.kind, block.checked, defaultInk, designColors) {
                                    VisualTransformation {
                                        TransformedText(
                                            buildCharStyledAnnotatedString(
                                                text = block.text,
                                                charStyles = block.charStyles,
                                                defaultInk = defaultInk,
                                                designColors = designColors,
                                                checkedLine = block.kind == RichBlockKind.CHECK && block.checked,
                                            ),
                                            OffsetMapping.Identity,
                                        )
                                    }
                                }
                            val tfv =
                                TextFieldValue(
                                    text = block.text,
                                    selection = TextRange(block.selStart, block.selEnd),
                                    composition = compositions[block.id],
                                )
                            val align = textAlignFor(block.align)

                            Row(
                                modifier =
                                    Modifier.fillMaxWidth()
                                        .semantics { testTag = "board-rich-note-block-$idx" },
                                verticalAlignment = Alignment.Top,
                            ) {
                                when (block.kind) {
                                    RichBlockKind.BULLET -> {
                                        Text(
                                            text = "•",
                                            color = defaultInk,
                                            fontSize = fontSizeSp.sp,
                                            lineHeight = lineHeightSp.sp,
                                            modifier = Modifier.width(22.dp),
                                        )
                                    }
                                    RichBlockKind.ORDERED -> {
                                        Text(
                                            text = "$orderedCounter.",
                                            color = defaultInk,
                                            fontSize = fontSizeSp.sp,
                                            lineHeight = lineHeightSp.sp,
                                            modifier = Modifier.width(24.dp),
                                        )
                                    }
                                    RichBlockKind.CHECK -> {
                                        Box(
                                            modifier =
                                                Modifier.width(26.dp)
                                                    .heightIn(min = lineHeightSp.dp)
                                                    .clickable {
                                                        editorState = editorState.toggleBlockChecked(idx)
                                                    }
                                                    .semantics {
                                                        testTag = "board-edit-note-check-$idx"
                                                        role = Role.Checkbox
                                                        stateDescription = if (block.checked) "已完成" else "未完成"
                                                        contentDescription = block.text.ifEmpty { "清单项" }
                                                    },
                                            contentAlignment = Alignment.CenterStart,
                                        ) {
                                            Box(
                                                modifier =
                                                    Modifier.size(18.dp)
                                                        .clip(RoundedCornerShape(4.dp))
                                                        .background(if (block.checked) designColors.primary else Color.Transparent)
                                                        .border(
                                                            1.5.dp,
                                                            if (block.checked) designColors.primary else defaultInk.copy(alpha = 0.55f),
                                                            RoundedCornerShape(4.dp),
                                                        ),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                if (block.checked) {
                                                    Icon(
                                                        Icons.Outlined.Check,
                                                        contentDescription = null,
                                                        tint = designColors.onPrimary,
                                                        modifier = Modifier.size(12.dp),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    RichBlockKind.PARAGRAPH -> Unit
                                }

                                Box(modifier = Modifier.weight(1f)) {
                                    if (block.text.isEmpty() && editorState.blocks.size == 1 && block.kind == RichBlockKind.PARAGRAPH) {
                                        Text(
                                            text = "写点什么",
                                            color = defaultInk.copy(alpha = 0.45f),
                                            fontSize = fontSizeSp.sp,
                                            lineHeight = lineHeightSp.sp,
                                            textAlign = align,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                    BasicTextField(
                                        value = tfv,
                                        onValueChange = { nextVal ->
                                            compositions[block.id] = nextVal.composition
                                            editorState =
                                                editorState.updateBlockText(
                                                    index = idx,
                                                    rawNewText = nextVal.text,
                                                    rawSelStart = nextVal.selection.start,
                                                    rawSelEnd = nextVal.selection.end,
                                                )
                                        },
                                        textStyle =
                                            TextStyle(
                                                color = defaultInk,
                                                fontSize = fontSizeSp.sp,
                                                lineHeight = lineHeightSp.sp,
                                                textAlign = align,
                                            ),
                                        cursorBrush = SolidColor(palette.primary),
                                        visualTransformation = visualTransformation,
                                        modifier =
                                            Modifier.fillMaxWidth()
                                                .focusRequester(requesterFor(block.id))
                                                .onFocusChanged { focusState ->
                                                    if (focusState.isFocused && editorState.focusedIndex != idx) {
                                                        editorState = editorState.focusBlock(idx)
                                                    }
                                                }
                                                .onPreviewKeyEvent { keyEvent ->
                                                    if (
                                                        keyEvent.type == KeyEventType.KeyDown &&
                                                        keyEvent.key == Key.Backspace &&
                                                        block.selStart == 0 &&
                                                        block.selEnd == 0 &&
                                                        (block.kind != RichBlockKind.PARAGRAPH || idx > 0)
                                                    ) {
                                                        editorState = editorState.handleBackspaceAtStart(idx)
                                                        true
                                                    } else {
                                                        false
                                                    }
                                                }
                                                .semantics {
                                                    testTag =
                                                        if (idx == 0) "board-edit-note-input"
                                                        else "board-edit-note-input-$idx"
                                                    contentDescription = "便签第 ${idx + 1} 段"
                                                },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FormatIconBtn(
    icon: ImageVector,
    label: String,
    tag: String,
    active: Boolean,
    palette: JourneyPalette,
    onClick: () -> Unit,
) {
    Box(
        modifier =
            Modifier.size(38.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(if (active) palette.primary.copy(alpha = 0.18f) else Color.Transparent)
                .clickable(onClick = onClick)
                .semantics {
                    testTag = tag
                    contentDescription = label
                    selected = active
                    stateDescription = if (active) "已开启" else "未开启"
                },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (active) palette.primary else palette.text,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun FormatDivider(palette: JourneyPalette) {
    Box(
        modifier =
            Modifier.padding(horizontal = 3.dp)
                .width(1.dp)
                .height(20.dp)
                .background(palette.border)
    )
}
