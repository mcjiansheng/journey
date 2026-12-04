package wang.jscloud.journey

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import org.json.JSONObject

/**
 * Account-scoped personal sticker library (`BoardStickerPanel.jsx:my-stickers`):
 * displays uploaded stickers, upload button (`＋`), manage/remove mode, and long-press actions.
 * Rendered as non-scrolling 5-column rows so it composes cleanly above `LazyVerticalGrid`.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BoardMyStickersSection(
    store: JourneyStore,
    tripId: String,
    stickers: List<JSONObject>,
    uploading: Boolean,
    onUploadSticker: () -> Unit,
    onSelectSticker: (JSONObject) -> Unit,
    onRemoveSticker: (String) -> Unit,
    palette: JourneyPalette,
) {
    var manageMode by remember { mutableStateOf(false) }
    var menuSticker by remember { mutableStateOf<JSONObject?>(null) }

    Column(
        modifier = Modifier.fillMaxWidth().semantics { testTag = "board-my-stickers" },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("我的表情", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = palette.muted)
                Text("${stickers.size}", fontSize = 12.sp, color = palette.muted)
            }
            if (stickers.isNotEmpty()) {
                TextButton(
                    onClick = { manageMode = !manageMode },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    modifier = Modifier.semantics { testTag = "board-stickers-manage" },
                ) {
                    Text(if (manageMode) "完成" else "管理", fontSize = 12.5.sp)
                }
            }
        }

        val cells: List<JSONObject?> = listOf(null) + stickers
        val rows = cells.chunked(5)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            rows.forEach { row ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    row.forEach { entry ->
                        if (entry == null) {
                            Surface(
                                modifier =
                                    Modifier.weight(1f)
                                        .aspectRatio(1f)
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable(enabled = !uploading, onClick = onUploadSticker)
                                        .semantics {
                                            testTag = "board-sticker-add"
                                            contentDescription = "上传自己的表情"
                                        },
                                shape = RoundedCornerShape(10.dp),
                                color = palette.page,
                                border = BorderStroke(1.dp, palette.border),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    if (uploading) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(20.dp),
                                            strokeWidth = 2.dp,
                                            color = palette.primary,
                                        )
                                    } else {
                                        Icon(
                                            Icons.Outlined.Add,
                                            contentDescription = null,
                                            tint = palette.primary,
                                            modifier = Modifier.size(22.dp),
                                        )
                                    }
                                }
                            }
                        } else {
                            val stId = entry.s("id")
                            val animated = entry.optBoolean("animated", false) || entry.s("mime") == "image/gif"
                            Box(Modifier.weight(1f).aspectRatio(1f)) {
                                Surface(
                                    modifier =
                                        Modifier.fillMaxSize()
                                            .clip(RoundedCornerShape(10.dp))
                                            .combinedClickable(
                                                onClick = {
                                                    if (manageMode) onRemoveSticker(stId)
                                                    else onSelectSticker(entry)
                                                },
                                                onLongClick = {
                                                    if (!manageMode) menuSticker = entry
                                                },
                                            )
                                            .semantics {
                                                testTag =
                                                    if (manageMode) "board-my-sticker-remove-$stId"
                                                    else "board-my-sticker-$stId"
                                                contentDescription =
                                                    when {
                                                        manageMode -> "删除这个表情"
                                                        animated -> "添加我的动图表情"
                                                        else -> "添加我的表情"
                                                    }
                                                customActions =
                                                    listOf(
                                                        CustomAccessibilityAction("加到白板") {
                                                            onSelectSticker(entry)
                                                            true
                                                        },
                                                        CustomAccessibilityAction("取消收藏") {
                                                            onRemoveSticker(stId)
                                                            true
                                                        },
                                                    )
                                            },
                                    shape = RoundedCornerShape(10.dp),
                                    color = palette.page,
                                    border = if (manageMode) BorderStroke(1.dp, palette.danger.copy(alpha = 0.55f)) else null,
                                ) {
                                    Box(Modifier.fillMaxSize().padding(4.dp), contentAlignment = Alignment.Center) {
                                        BoardAssetImage(
                                            store = store,
                                            tripId = tripId,
                                            assetId = "",
                                            src = "/api/me/stickers/${JourneyApi.encode(stId)}",
                                            variant = "full",
                                            isGif = animated,
                                            playAnimated = animated && !palette.reducedMotion,
                                            oneShot = false,
                                            reducedMotion = palette.reducedMotion,
                                            onManualPlay = {},
                                            onOneShotComplete = {},
                                            contentScale = ContentScale.Fit,
                                            showPlayButton = false,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    }
                                }
                                if (manageMode) {
                                    Box(
                                        modifier =
                                            Modifier.align(Alignment.TopEnd)
                                                .offset(x = 3.dp, y = (-3).dp)
                                                .size(18.dp)
                                                .background(palette.danger, CircleShape)
                                                .border(1.dp, Color.White, CircleShape),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            Icons.Outlined.Close,
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(12.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                    repeat(5 - row.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }

    val selectedMenuSticker = menuSticker
    if (selectedMenuSticker != null) {
        val stId = selectedMenuSticker.s("id")
        Dialog(onDismissRequest = { menuSticker = null }) {
            Surface(
                modifier = Modifier.fillMaxWidth().semantics { testTag = "board-sticker-context-menu" },
                shape = RoundedCornerShape(18.dp),
                color = palette.elevated,
            ) {
                Column(Modifier.padding(vertical = 8.dp)) {
                    Row(
                        modifier =
                            Modifier.fillMaxWidth()
                                .clickable {
                                    menuSticker = null
                                    onSelectSticker(selectedMenuSticker)
                                }
                                .padding(horizontal = 18.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(Icons.Outlined.Image, contentDescription = null, tint = palette.text, modifier = Modifier.size(19.dp))
                        Text("加到白板", color = palette.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                    HorizontalDivider(color = palette.border)
                    Row(
                        modifier =
                            Modifier.fillMaxWidth()
                                .clickable {
                                    menuSticker = null
                                    onRemoveSticker(stId)
                                }
                                .padding(horizontal = 18.dp, vertical = 12.dp)
                                .semantics { testTag = "board-sticker-remove-$stId" },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(Icons.Outlined.DeleteOutline, contentDescription = null, tint = palette.danger, modifier = Modifier.size(19.dp))
                        Text("取消收藏", color = palette.danger, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}
