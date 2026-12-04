package wang.jscloud.journey

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DragIndicator
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlin.math.max
import kotlin.math.roundToInt
import org.json.JSONObject

@Composable
fun BoardNoteEditDialog(
    item: JSONObject,
    onCommit: (text: String, html: String, autoHeight: Double?) -> Unit,
    onDismiss: () -> Unit,
    palette: JourneyPalette,
) {
    val content = itemContentObj(item)
    val style = itemStyleObj(item)
    val frame = itemBoardFrame(item)
    var draft by remember(item.s("id")) { mutableStateOf(content.s("text")) }
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current

    fun saveAndClose() {
        val text = draft.replace("\r\n", "\n").take(BOARD_TEXT_MAX_LEN)
        val html = plainToRichText(text)
        val variant = style.s("variant").ifBlank { "plain" }
        val fontSizeSp =
            when (style.s("fontSize")) {
                "s" -> 13f
                "l" -> 21f
                else -> 16f
            }
        val topPad = if (variant == "tape") 24.0 else 16.0
        val bottomPad = if (variant == "torn") 22.0 else 16.0
        val maxWpx = with(density) { max(40.0, frame.w - 32.0).dp.roundToPx() }
        val layoutRes =
            measurer.measure(
                text = text.ifEmpty { "写点什么" },
                style = TextStyle(fontSize = fontSizeSp.sp, lineHeight = (fontSizeSp * 1.45f).sp),
                constraints = Constraints(maxWidth = maxWpx),
            )
        val measuredDp = layoutRes.size.height / density.density.toDouble() + topPad + bottomPad
        val taller = computeNoteAutoHeight(frame.h, measuredDp)
        onCommit(text, html, taller)
    }

    Dialog(onDismissRequest = ::saveAndClose) {
        Surface(
            modifier = Modifier.fillMaxWidth().semantics { testTag = "board-edit-note-dialog" },
            shape = RoundedCornerShape(22.dp),
            color = palette.elevated,
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("编辑便签", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = palette.text)
                OutlinedTextField(
                    value = draft,
                    onValueChange = { if (it.length <= BOARD_TEXT_MAX_LEN) draft = it },
                    placeholder = { Text("写点什么") },
                    minLines = 4,
                    maxLines = 10,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().semantics { testTag = "board-edit-note-input" },
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("取消") }
                    Button(
                        onClick = ::saveAndClose,
                        modifier = Modifier.semantics { testTag = "board-edit-note-save" },
                    ) {
                        Text("完成")
                    }
                }
            }
        }
    }
}

@Composable
fun BoardTextEditDialog(
    item: JSONObject,
    onCommit: (text: String, newSize: BoardSize?) -> Unit,
    onDismiss: () -> Unit,
    palette: JourneyPalette,
) {
    val content = itemContentObj(item)
    val style = itemStyleObj(item)
    val frame = itemBoardFrame(item)
    var draft by remember(item.s("id")) { mutableStateOf(content.s("text")) }
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current

    fun saveAndClose() {
        val text = draft.replace("\r\n", "\n").take(BOARD_TEXT_MAX_LEN)
        if (text.trim().isEmpty()) {
            onCommit("", null)
            return
        }
        val sizeKey = style.s("size").ifBlank { "body" }
        val variant = style.s("variant").ifBlank { "plain" }
        val autoWidth = style.opt("autoWidth") != false
        val scale = if (frame.scale > 0.0) frame.scale else 1.0
        val baseFontSize =
            when (sizeKey) {
                "title" -> 28f
                "small", "meta" -> 14f
                else -> 18f
            }
        val baseWeight =
            when {
                variant == "outline" -> FontWeight.ExtraBold
                variant == "hand" -> FontWeight.Normal
                sizeKey == "title" -> FontWeight.Bold
                sizeKey == "small" || sizeKey == "meta" -> FontWeight.Medium
                else -> FontWeight.SemiBold
            }
        val fontFamily = if (variant == "hand") FontFamily.Cursive else FontFamily.Default
        val hPad = if (variant == "label") 24.0 else 8.0
        val vPad = 8.0
        val constraints =
            if (autoWidth) Constraints()
            else Constraints(maxWidth = with(density) { max(24.0, frame.w / scale - hPad).dp.roundToPx() })
        val layoutRes =
            measurer.measure(
                text = text,
                style =
                    TextStyle(
                        fontSize = baseFontSize.sp,
                        lineHeight = (baseFontSize * 1.35f).sp,
                        fontWeight = baseWeight,
                        fontFamily = fontFamily,
                    ),
                constraints = constraints,
            )
        val unscaledW = layoutRes.size.width / density.density.toDouble() + hPad
        val unscaledH = layoutRes.size.height / density.density.toDouble() + vPad
        val newSize = scaledTextBoxSize(unscaledW, unscaledH, scale, autoWidth, frame.w)
        onCommit(text, newSize)
    }

    Dialog(onDismissRequest = ::saveAndClose) {
        Surface(
            modifier = Modifier.fillMaxWidth().semantics { testTag = "board-edit-text-dialog" },
            shape = RoundedCornerShape(22.dp),
            color = palette.elevated,
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("编辑文字", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = palette.text)
                OutlinedTextField(
                    value = draft,
                    onValueChange = { if (it.length <= BOARD_TEXT_MAX_LEN) draft = it },
                    placeholder = { Text("输入文字") },
                    minLines = 2,
                    maxLines = 8,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().semantics { testTag = "board-edit-text-input" },
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { if (content.s("text").trim().isEmpty()) onCommit("", null) else onDismiss() }) {
                        Text("取消")
                    }
                    Button(
                        onClick = ::saveAndClose,
                        modifier = Modifier.semantics { testTag = "board-edit-text-save" },
                    ) {
                        Text("完成")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BoardTodoEditSheet(
    item: JSONObject,
    onCommit: (nextContent: JSONObject, tallerHeight: Double?) -> Unit,
    onDismiss: () -> Unit,
    designColors: DesignTokens.Colors,
    palette: JourneyPalette,
) {
    val content = itemContentObj(item)
    val frame = itemBoardFrame(item)
    var title by remember(item.s("id")) { mutableStateOf(content.s("title").ifBlank { "待办" }) }
    var rows by remember(item.s("id")) {
        mutableStateOf(
            content.a("items").rows().map { r ->
                TodoDraftItem(
                    id = r.s("id").ifBlank { java.util.UUID.randomUUID().toString() },
                    text = r.s("text"),
                    done = r.optBoolean("done", false),
                )
            }
        )
    }
    var newItemText by remember { mutableStateOf("") }
    var draggingIndex by remember { mutableStateOf<Int?>(null) }
    var dragOffsetPx by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current.density

    fun addRow() {
        val clean = newItemText.trim().take(BOARD_TODO_MAX_ITEM_TEXT)
        if (clean.isEmpty() || rows.size >= BOARD_TODO_MAX_ITEMS) return
        rows = rows + TodoDraftItem(text = clean, done = false)
        newItemText = ""
    }

    fun finish() {
        addRow()
        val nextContent = sanitizeTodoContent(title.ifBlank { "待办" }, rows)
        val count = nextContent.a("items").length()
        val taller = computeTodoAutoHeight(frame.h, count)
        onCommit(nextContent, taller)
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = ::finish,
        sheetState = sheetState,
        containerColor = palette.elevated,
        contentColor = palette.text,
        modifier = Modifier.semantics { testTag = "board-edit-todo-sheet" },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("编辑待办清单", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = palette.text)
                Button(
                    onClick = ::finish,
                    modifier = Modifier.semantics { testTag = "board-edit-todo-done" },
                ) {
                    Text("完成")
                }
            }

            OutlinedTextField(
                value = title,
                onValueChange = { if (it.length <= BOARD_TODO_MAX_TITLE) title = it },
                label = { Text("清单标题") },
                placeholder = { Text("待办标题") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().semantics { testTag = "board-edit-todo-title" },
            )

            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                rows.forEachIndexed { idx, row ->
                    val isDragging = draggingIndex == idx
                    Row(
                        modifier =
                            Modifier.fillMaxWidth()
                                .graphicsLayer { translationY = if (isDragging) dragOffsetPx else 0f }
                                .background(palette.card, RoundedCornerShape(12.dp))
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier =
                                Modifier.size(28.dp)
                                    .pointerInput(row.id, rows.size) {
                                        val rowStepPx = 56f * density
                                        detectDragGestures(
                                            onDragStart = {
                                                draggingIndex = idx
                                                dragOffsetPx = 0f
                                            },
                                            onDrag = { change, dragAmount ->
                                                change.consume()
                                                val cur = draggingIndex ?: return@detectDragGestures
                                                dragOffsetPx += dragAmount.y
                                                if (dragOffsetPx > rowStepPx * 0.6f && cur < rows.lastIndex) {
                                                    rows = reorderTodoItems(rows, cur, cur + 1)
                                                    draggingIndex = cur + 1
                                                    dragOffsetPx -= rowStepPx
                                                } else if (dragOffsetPx < -rowStepPx * 0.6f && cur > 0) {
                                                    rows = reorderTodoItems(rows, cur, cur - 1)
                                                    draggingIndex = cur - 1
                                                    dragOffsetPx += rowStepPx
                                                }
                                            },
                                            onDragEnd = {
                                                draggingIndex = null
                                                dragOffsetPx = 0f
                                            },
                                            onDragCancel = {
                                                draggingIndex = null
                                                dragOffsetPx = 0f
                                            },
                                        )
                                    },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Outlined.DragIndicator, contentDescription = "拖动排序", tint = palette.muted, modifier = Modifier.size(18.dp))
                        }

                        Box(
                            modifier =
                                Modifier.size(22.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(if (row.done) designColors.primary else designColors.surface)
                                    .border(1.5.dp, if (row.done) designColors.primary else palette.border, RoundedCornerShape(6.dp))
                                    .clickable {
                                        rows = rows.mapIndexed { i, r -> if (i == idx) r.copy(done = !r.done) else r }
                                    },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (row.done) {
                                Icon(Icons.Outlined.Check, contentDescription = null, tint = designColors.onPrimary, modifier = Modifier.size(13.dp))
                            }
                        }

                        OutlinedTextField(
                            value = row.text,
                            onValueChange = { v ->
                                if (v.length <= BOARD_TODO_MAX_ITEM_TEXT) {
                                    rows = rows.mapIndexed { i, r -> if (i == idx) r.copy(text = v) else r }
                                }
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f),
                        )

                        IconButton(
                            onClick = { if (idx > 0) rows = reorderTodoItems(rows, idx, idx - 1) },
                            enabled = idx > 0,
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(Icons.Outlined.ArrowUpward, contentDescription = "上移", tint = palette.muted, modifier = Modifier.size(16.dp))
                        }
                        IconButton(
                            onClick = { if (idx < rows.lastIndex) rows = reorderTodoItems(rows, idx, idx + 1) },
                            enabled = idx < rows.lastIndex,
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(Icons.Outlined.ArrowDownward, contentDescription = "下移", tint = palette.muted, modifier = Modifier.size(16.dp))
                        }
                        IconButton(
                            onClick = { rows = rows.filterIndexed { i, _ -> i != idx } },
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(Icons.Outlined.Close, contentDescription = "删除「${row.text}」", tint = palette.danger, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = newItemText,
                    onValueChange = { if (it.length <= BOARD_TODO_MAX_ITEM_TEXT) newItemText = it },
                    placeholder = { Text("添加一项（最多 ${BOARD_TODO_MAX_ITEMS} 条）", fontSize = 13.sp) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f).semantics { testTag = "board-edit-todo-new-input" },
                )
                Surface(
                    modifier =
                        Modifier.size(48.dp)
                            .semantics {
                                testTag = "board-edit-todo-add-btn"
                                contentDescription = "添加待办项"
                            },
                    shape = RoundedCornerShape(14.dp),
                    color = palette.primary,
                    onClick = ::addRow,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.Add, contentDescription = null, tint = palette.onPrimary)
                    }
                }
            }
        }
    }
}

@Composable
fun BoardSectionRenameDialog(
    item: JSONObject,
    onCommit: (String) -> Unit,
    onDismiss: () -> Unit,
    palette: JourneyPalette,
) {
    val content = itemContentObj(item)
    var draft by remember(item.s("id")) { mutableStateOf(content.s("title")) }

    Dialog(onDismissRequest = { onCommit(sanitizeSectionTitle(draft)) }) {
        Surface(
            modifier = Modifier.fillMaxWidth().semantics { testTag = "board-edit-section-dialog" },
            shape = RoundedCornerShape(22.dp),
            color = palette.elevated,
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("重命名分区", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = palette.text)
                OutlinedTextField(
                    value = draft,
                    onValueChange = { if (it.length <= BOARD_SECTION_MAX_TITLE) draft = it },
                    placeholder = { Text("分区名称") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().semantics { testTag = "board-edit-section-input" },
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("取消") }
                    Button(
                        onClick = { onCommit(sanitizeSectionTitle(draft)) },
                        modifier = Modifier.semantics { testTag = "board-edit-section-save" },
                    ) {
                        Text("完成")
                    }
                }
            }
        }
    }
}
