package wang.jscloud.journey

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.StickyNote2
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.CropFree
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.FitScreen
import androidx.compose.material.icons.outlined.FlipToBack
import androidx.compose.material.icons.outlined.FlipToFront
import androidx.compose.material.icons.outlined.FormatAlignCenter
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import org.json.JSONObject

data class BoardContextMenuState(
    val kind: String, // "canvas" | "item"
    val worldAt: BoardPoint,
)

@Composable
fun BoardContextMenuSheet(
    state: BoardContextMenuState,
    selectedItems: List<JSONObject>,
    hasActiveItems: Boolean,
    onDismiss: () -> Unit,
    onAddSpecAt: (BoardCreateSpec, BoardPoint) -> Unit,
    onPickImagesAt: (BoardPoint) -> Unit = {},
    onExportImage: () -> Unit = {},
    onSelectAll: () -> Unit,
    onFitContent: () -> Unit,
    onEdit: (JSONObject) -> Unit,
    onGalleryAdd: (JSONObject) -> Unit = {},
    onSaveSticker: (JSONObject) -> Unit = {},
    onOpenTarget: (JSONObject) -> Unit = {},
    onOpenLookPop: (String) -> Unit,
    onDuplicate: () -> Unit,
    onFront: () -> Unit,
    onBack: () -> Unit,
    onAlign: (String) -> Unit,
    onWrapSection: () -> Unit,
    onToggleLock: () -> Unit,
    onDelete: () -> Unit,
    palette: JourneyPalette,
) {
    var alignExpanded by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth().semantics { testTag = "board-context-menu" },
            shape = RoundedCornerShape(20.dp),
            color = palette.elevated,
            shadowElevation = 8.dp,
        ) {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
            ) {
                if (state.kind == "canvas") {
                    ContextMenuRow("在这里贴便签", Icons.AutoMirrored.Outlined.StickyNote2, palette.text) {
                        onDismiss()
                        onAddSpecAt(BoardCreateSpec.Note("yellow"), state.worldAt)
                    }
                    ContextMenuRow("在这里加待办", Icons.Outlined.CheckBox, palette.text) {
                        onDismiss()
                        onAddSpecAt(BoardCreateSpec.Todo, state.worldAt)
                    }
                    ContextMenuRow("在这里画分区", Icons.Outlined.Dashboard, palette.text) {
                        onDismiss()
                        onAddSpecAt(BoardCreateSpec.Section(), state.worldAt)
                    }
                    ContextMenuRow("上传图片…", Icons.Outlined.Image, palette.text, tag = "board-ctx-upload-image") {
                        onDismiss()
                        onPickImagesAt(state.worldAt)
                    }
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp), color = palette.border)
                    ContextMenuRow("全选", Icons.Outlined.SelectAll, palette.text, enabled = hasActiveItems) {
                        onDismiss()
                        onSelectAll()
                    }
                    ContextMenuRow("适应全板", Icons.Outlined.FitScreen, palette.text, enabled = hasActiveItems) {
                        onDismiss()
                        onFitContent()
                    }
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp), color = palette.border)
                    ContextMenuRow("导出为图片", Icons.Outlined.Image, palette.text, enabled = hasActiveItems, tag = "board-ctx-export-image") {
                        onDismiss()
                        onExportImage()
                    }
                } else {
                    val one = if (selectedItems.size == 1) selectedItems.first() else null
                    val oneContent = one?.let(::itemContentObj)
                    val oneType = oneContent?.s("type").orEmpty()
                    val oneKind = oneContent?.s("kind").orEmpty()
                    val locked = selectedItems.isNotEmpty() && selectedItems.all(::itemLocked)
                    val lookPop = boardLookPopFor(selectedItems)

                    if (one != null && oneType in setOf("note", "text", "todo", "gallery", "section") && !locked) {
                        ContextMenuRow(
                            label = if (oneType == "gallery") "调整显示" else "编辑",
                            icon = Icons.Outlined.Edit,
                            color = palette.text,
                        ) {
                            onDismiss()
                            onEdit(one)
                        }
                    }
                    if (one != null && oneType == "gallery" && !locked) {
                        ContextMenuRow("添加图片", Icons.Outlined.AddPhotoAlternate, palette.text, tag = "board-ctx-gallery-add") {
                            onDismiss()
                            onGalleryAdd(one)
                        }
                    }
                    if (one != null && oneType == "widget" && oneKind !in setOf("clock", "countdown") && oneKind in WIDGET_OPEN_LABELS) {
                        ContextMenuRow("打开", Icons.Outlined.OpenInNew, palette.text) {
                            onDismiss()
                            onOpenTarget(one)
                        }
                    }
                    if (lookPop != null) {
                        ContextMenuRow("外观与样式…", Icons.Outlined.Palette, palette.text) {
                            onDismiss()
                            onOpenLookPop(lookPop)
                        }
                    }
                    if (one != null && oneType == "image" && oneContent?.s("assetId")?.isNotEmpty() == true) {
                        ContextMenuRow("收藏到我的表情", Icons.Outlined.FavoriteBorder, palette.text, tag = "board-ctx-save-sticker") {
                            onDismiss()
                            onSaveSticker(one)
                        }
                    }
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp), color = palette.border)
                    ContextMenuRow("复制一份", Icons.Outlined.ContentCopy, palette.text) {
                        onDismiss()
                        onDuplicate()
                    }
                    ContextMenuRow("置于顶层", Icons.Outlined.FlipToFront, palette.text) {
                        onDismiss()
                        onFront()
                    }
                    ContextMenuRow("置于底层", Icons.Outlined.FlipToBack, palette.text) {
                        onDismiss()
                        onBack()
                    }
                    if (selectedItems.size > 1 && !locked) {
                        Row(
                            modifier =
                                Modifier.fillMaxWidth()
                                    .clickable { alignExpanded = !alignExpanded }
                                    .padding(horizontal = 18.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(Icons.Outlined.FormatAlignCenter, contentDescription = null, tint = palette.text, modifier = Modifier.size(19.dp))
                            Text("对齐", color = palette.text, fontSize = 14.sp, modifier = Modifier.weight(1f))
                            Icon(
                                if (alignExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                contentDescription = null,
                                tint = palette.muted,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        if (alignExpanded) {
                            listOf(
                                "left" to "左对齐",
                                "hcenter" to "水平居中",
                                "right" to "右对齐",
                                "top" to "顶端对齐",
                                "vcenter" to "垂直居中",
                                "bottom" to "底端对齐",
                                "hspace" to "水平等距",
                                "vspace" to "垂直等距",
                            ).forEach { (mode, label) ->
                                val enabled = !((mode == "hspace" || mode == "vspace") && selectedItems.size < 3)
                                ContextMenuRow(
                                    label = "  · $label",
                                    icon = null,
                                    color = if (enabled) palette.text else palette.muted.copy(alpha = 0.4f),
                                    enabled = enabled,
                                ) {
                                    onDismiss()
                                    onAlign(mode)
                                }
                            }
                        }
                    }
                    if (selectedItems.none { itemContentObj(it).s("type") == "section" }) {
                        ContextMenuRow("框进分区", Icons.Outlined.CropFree, palette.text) {
                            onDismiss()
                            onWrapSection()
                        }
                    }
                    ContextMenuRow(
                        label = if (locked) "解锁" else "锁定",
                        icon = if (locked) Icons.Outlined.LockOpen else Icons.Outlined.Lock,
                        color = palette.text,
                    ) {
                        onDismiss()
                        onToggleLock()
                    }
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp), color = palette.border)
                    ContextMenuRow("删除", Icons.Outlined.DeleteOutline, palette.danger) {
                        onDismiss()
                        onDelete()
                    }
                }
            }
        }
    }
}

@Composable
private fun ContextMenuRow(
    label: String,
    icon: ImageVector?,
    color: Color,
    enabled: Boolean = true,
    tag: String? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
                .then(if (tag != null) Modifier.semantics { testTag = tag } else Modifier)
                .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = if (enabled) color else color.copy(alpha = 0.4f), modifier = Modifier.size(19.dp))
        }
        Text(
            text = label,
            color = if (enabled) color else color.copy(alpha = 0.4f),
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}
