package wang.jscloud.journey

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import org.json.JSONObject

@Composable
fun BoardSwitcherSheet(
    boards: List<JSONObject>,
    currentBoard: JSONObject?,
    counts: Map<String, Int>,
    startRenaming: Boolean,
    canCreate: Boolean,
    canDelete: Boolean,
    canExport: Boolean,
    onDismiss: () -> Unit,
    onSwitch: (String) -> Unit,
    onCreate: () -> Unit,
    onRename: (JSONObject, String) -> Unit,
    onDelete: (JSONObject) -> Unit,
    onOpenDeletions: () -> Unit,
    onExport: () -> Unit,
    palette: JourneyPalette,
) {
    val currentId = currentBoard?.s("id").orEmpty()
    val currentTitle = currentBoard?.o("payload")?.s("title")?.ifBlank { null } ?: DEFAULT_BOARD_TITLE
    val currentCount = counts[currentId] ?: 0
    var mode by remember(startRenaming, currentId) { mutableStateOf(if (startRenaming) "rename" else "list") }
    var titleInput by remember(startRenaming, currentId, currentTitle) { mutableStateOf(currentTitle) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth().semantics { testTag = "board-switcher-dialog" },
            shape = RoundedCornerShape(20.dp),
            color = palette.elevated,
            border = BorderStroke(1.dp, palette.border),
            shadowElevation = 8.dp,
        ) {
            when (mode) {
                "rename" -> {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text("重命名白板", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = palette.text)
                        OutlinedTextField(
                            value = titleInput,
                            onValueChange = { if (it.length <= 30) titleInput = it },
                            label = { Text("白板名称") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().semantics { testTag = "board-switcher-rename-input" },
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            TextButton(
                                onClick = { mode = "list" },
                                modifier = Modifier.semantics { testTag = "board-switcher-rename-cancel" },
                            ) {
                                Text("取消")
                            }
                            Spacer(Modifier.width(8.dp))
                            Button(
                                enabled = titleInput.trim().isNotEmpty(),
                                onClick = {
                                    val next = titleInput.trim().take(30)
                                    if (currentBoard != null && next.isNotEmpty() && next != currentTitle) {
                                        onRename(currentBoard, next)
                                    }
                                    onDismiss()
                                },
                                modifier = Modifier.semantics { testTag = "board-switcher-rename-save" },
                            ) {
                                Text("保存")
                            }
                        }
                    }
                }
                "confirm-delete" -> {
                    Column(
                        modifier = Modifier.padding(18.dp).semantics { testTag = "board-switcher-confirm-dialog" },
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            "删除「$currentTitle」？",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.text,
                        )
                        Text(
                            text =
                                if (currentCount > 0)
                                    "白板上的 $currentCount 个对象会一起移到最近删除，可以随白板一起恢复。"
                                else "可以在「最近删除」中恢复。",
                            color = palette.muted,
                            fontSize = 13.sp,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            OutlinedButton(
                                onClick = { mode = "list" },
                                modifier = Modifier.semantics { testTag = "board-switcher-delete-cancel" },
                            ) {
                                Text("取消")
                            }
                            Spacer(Modifier.width(8.dp))
                            Button(
                                onClick = {
                                    onDismiss()
                                    if (currentBoard != null) onDelete(currentBoard)
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = palette.danger),
                                modifier = Modifier.semantics { testTag = "board-switcher-confirm-delete" },
                            ) {
                                Text("删除", color = Color.White)
                            }
                        }
                    }
                }
                else -> {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
                    ) {
                        Text(
                            "切换与管理白板",
                            color = palette.muted,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp),
                        )
                        boards.forEach { b ->
                            val bid = b.s("id")
                            val title = b.o("payload").s("title").ifBlank { DEFAULT_BOARD_TITLE }
                            val isSelected = bid == currentId
                            val count = counts[bid]
                            Row(
                                modifier =
                                    Modifier.fillMaxWidth()
                                        .clickable {
                                            onDismiss()
                                            if (bid != currentId) onSwitch(bid)
                                        }
                                        .padding(horizontal = 18.dp, vertical = 11.dp)
                                        .semantics { testTag = "board-switcher-item-$bid" },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                if (isSelected) {
                                    Icon(
                                        Icons.Outlined.Check,
                                        contentDescription = "当前白板",
                                        tint = palette.primary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                } else {
                                    Spacer(Modifier.size(18.dp))
                                }
                                Text(
                                    text = title,
                                    color = if (isSelected) palette.primary else palette.text,
                                    fontSize = 14.sp,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (count != null) {
                                    Text("$count 项", color = palette.muted, fontSize = 12.sp)
                                }
                            }
                        }

                        HorizontalDivider(Modifier.padding(vertical = 6.dp), color = palette.border)

                        SwitcherActionRow(
                            label = if (canCreate) "新建白板" else "新建白板（已达 20 块上限）",
                            icon = Icons.Outlined.Add,
                            color = if (canCreate) palette.text else palette.muted,
                            enabled = canCreate,
                            tag = "board-switcher-create",
                            onClick = onCreate,
                        )
                        SwitcherActionRow(
                            label = "重命名当前白板",
                            icon = Icons.Outlined.Edit,
                            color = palette.text,
                            enabled = currentBoard != null,
                            tag = "board-switcher-rename",
                            onClick = {
                                titleInput = currentTitle
                                mode = "rename"
                            },
                        )
                        SwitcherActionRow(
                            label = "最近删除…",
                            icon = Icons.Outlined.History,
                            color = palette.text,
                            enabled = true,
                            tag = "board-switcher-deletions",
                            onClick = {
                                onDismiss()
                                onOpenDeletions()
                            },
                        )
                        SwitcherActionRow(
                            label = "导出为图片",
                            icon = Icons.Outlined.Image,
                            color = if (canExport) palette.text else palette.muted,
                            enabled = canExport,
                            tag = "board-switcher-export",
                            onClick = {
                                onDismiss()
                                onExport()
                            },
                        )
                        val deleteAllowed = boards.size > 1 && canDelete
                        val deleteLabel =
                            when {
                                boards.size <= 1 -> "删除当前白板（至少保留一块）"
                                !canDelete -> "删除当前白板（仅创建者或管理员可删）"
                                else -> "删除当前白板"
                            }
                        SwitcherActionRow(
                            label = deleteLabel,
                            icon = Icons.Outlined.DeleteOutline,
                            color = if (deleteAllowed) palette.danger else palette.muted,
                            enabled = deleteAllowed,
                            tag = "board-switcher-delete",
                            onClick = { mode = "confirm-delete" },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SwitcherActionRow(
    label: String,
    icon: ImageVector,
    color: Color,
    enabled: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .heightIn(min = 44.dp)
                .clickable(enabled = enabled, onClick = onClick)
                .padding(horizontal = 18.dp, vertical = 10.dp)
                .semantics { testTag = tag },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(19.dp))
        Text(
            text = label,
            color = color,
            fontSize = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
