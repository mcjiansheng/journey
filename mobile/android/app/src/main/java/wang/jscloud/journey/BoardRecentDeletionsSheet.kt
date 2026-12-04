package wang.jscloud.journey

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONObject

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BoardRecentDeletionsSheet(
    deletedItems: List<JSONObject>,
    onRestore: (String) -> Unit,
    onDismiss: () -> Unit,
    palette: JourneyPalette,
    deletedBoards: List<JSONObject> = emptyList(),
    canRestoreBoard: Boolean = false,
    onRestoreBoard: (JSONObject) -> Unit = {},
) {
    val visibleDeleted = recentDeletionItems(deletedItems)
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.elevated,
        contentColor = palette.text,
        modifier = Modifier.semantics { testTag = "board-recent-deletions-sheet" },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("最近删除", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = palette.text)
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(32.dp).semantics { testTag = "board-recent-deletions-close" },
                ) {
                    Icon(Icons.Outlined.Close, contentDescription = "关闭", tint = palette.muted)
                }
            }

            if (deletedBoards.isEmpty() && visibleDeleted.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("没有已删除的内容", color = palette.muted, fontSize = 14.sp)
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 400.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (deletedBoards.isNotEmpty()) {
                        Text(
                            "白板",
                            color = palette.muted,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        deletedBoards.forEach { b ->
                            val bid = b.s("id")
                            val title = b.o("payload").s("title").ifBlank { DEFAULT_BOARD_TITLE }
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = palette.card,
                                border = BorderStroke(1.dp, palette.border),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = title,
                                            color = palette.text,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text("整块白板及其内容", color = palette.muted, fontSize = 12.sp)
                                    }
                                    if (canRestoreBoard) {
                                        OutlinedButton(
                                            onClick = { onRestoreBoard(b) },
                                            modifier = Modifier.semantics { testTag = "board-restore-board-$bid" },
                                        ) {
                                            Text("恢复")
                                        }
                                    } else {
                                        Text(
                                            "需创建者或管理员恢复",
                                            color = palette.muted,
                                            fontSize = 12.sp,
                                            modifier = Modifier.semantics { testTag = "board-restore-board-hint-$bid" },
                                        )
                                    }
                                }
                            }
                        }
                        if (visibleDeleted.isNotEmpty()) {
                            Text(
                                "对象",
                                color = palette.muted,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                    }

                    visibleDeleted.forEach { item ->
                        val id = item.s("id")
                        val title = recentDeletionTitle(item)
                        val updatedAt = (item.opt("updatedAt") as? Number)?.toLong()
                        val timeText = if (updatedAt != null && updatedAt > 0L) "删除于 ${fmt.format(Date(updatedAt))}" else "已删除"

                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = palette.card,
                            border = BorderStroke(1.dp, palette.border),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = title,
                                        color = palette.text,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(timeText, color = palette.muted, fontSize = 12.sp)
                                }
                                OutlinedButton(
                                    onClick = { onRestore(id) },
                                    modifier = Modifier.semantics { testTag = "board-restore-$id" },
                                ) {
                                    Text("恢复")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
