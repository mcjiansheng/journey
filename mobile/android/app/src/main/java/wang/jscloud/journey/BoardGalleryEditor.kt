package wang.jscloud.journey

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BoardImageSourceSheet(
    onPickAlbum: () -> Unit,
    onTakePhoto: () -> Unit,
    onDismiss: () -> Unit,
    palette: JourneyPalette,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.elevated,
        contentColor = palette.text,
        modifier = Modifier.semantics { testTag = "board-image-source-sheet" },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("上传图片", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = palette.text)
            Surface(
                modifier =
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable {
                            onDismiss()
                            onPickAlbum()
                        }
                        .semantics { testTag = "board-pick-gallery-images" },
                shape = RoundedCornerShape(14.dp),
                color = palette.card,
                border = BorderStroke(1.dp, palette.border),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(Icons.Outlined.PhotoLibrary, contentDescription = null, tint = palette.primary)
                    Column {
                        Text("从相册选择（最多 $BOARD_IMAGE_MAX_BATCH 张）", fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = palette.text)
                        Text("支持 JPG、PNG、WebP、GIF", fontSize = 12.sp, color = palette.muted)
                    }
                }
            }
            Surface(
                modifier =
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable {
                            onDismiss()
                            onTakePhoto()
                        }
                        .semantics { testTag = "board-pick-camera-image" },
                shape = RoundedCornerShape(14.dp),
                color = palette.card,
                border = BorderStroke(1.dp, palette.border),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(Icons.Outlined.PhotoCamera, contentDescription = null, tint = palette.primary)
                    Column {
                        Text("拍照", fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = palette.text)
                        Text("使用相机拍摄照片贴到白板", fontSize = 12.sp, color = palette.muted)
                    }
                }
            }
        }
    }
}

private fun roundCropCoord(value: Double, minV: Double = -1.0, maxV: Double = 1.0): Double =
    (value.coerceIn(minV, maxV) * 1000.0).roundToInt() / 1000.0

/**
 * Gallery crop editor (`BoardRichItems.jsx:GalleryView` editing mode):
 * drag to pan `crop.x`/`crop.y`, pinch or press − / ＋ / 重置 to zoom `1..4`, switch photos,
 * add more photos (up to 30), or remove the current photo.
 */
@Composable
fun BoardGalleryEditSheet(
    item: JSONObject,
    store: JourneyStore,
    tripId: String,
    initialIndex: Int,
    onIndexChange: (Int) -> Unit,
    onCommitContent: (JSONObject) -> Unit,
    onAddImages: () -> Unit,
    onDismiss: () -> Unit,
    designColors: DesignTokens.Colors,
    palette: JourneyPalette,
) {
    val itemId = item.s("id")
    val content = itemContentObj(item)
    val style = itemStyleObj(item)
    val images = content.a("images").rows()
    val count = images.size
    val safeIndex = if (count > 0) ((initialIndex % count) + count) % count else 0
    val current = images.getOrNull(safeIndex)
    val savedCrop = current?.optJSONObject("crop")
    val ratio = style.s("ratio").ifBlank { "4:3" }
    val windowAspect = ratioValue(ratio).toFloat().coerceIn(0.45f, 2.2f)

    var draftX by remember(itemId, safeIndex, savedCrop?.toString()) {
        mutableDoubleStateOf(savedCrop?.d("x", 0.0) ?: 0.0)
    }
    var draftY by remember(itemId, safeIndex, savedCrop?.toString()) {
        mutableDoubleStateOf(savedCrop?.d("y", 0.0) ?: 0.0)
    }
    var draftZoom by remember(itemId, safeIndex, savedCrop?.toString()) {
        mutableDoubleStateOf((savedCrop?.d("zoom", 1.0) ?: 1.0).coerceIn(1.0, 4.0))
    }
    var previewSize by remember { mutableStateOf(IntSize.Zero) }

    fun applyCrop(nx: Double, ny: Double, nz: Double, commitNow: Boolean) {
        val rx = roundCropCoord(nx, -1.0, 1.0)
        val ry = roundCropCoord(ny, -1.0, 1.0)
        val rz = roundCropCoord(nz, 1.0, 4.0)
        draftX = rx
        draftY = ry
        draftZoom = rz
        if (commitNow && current != null) {
            val nextImages =
                images.mapIndexed { idx, img ->
                    if (idx == safeIndex) {
                        img.copyJson().apply {
                            put("crop", obj("x" to rx, "y" to ry, "zoom" to rz))
                        }
                    } else {
                        img
                    }
                }
            onCommitContent(content.copyJson().apply { put("images", JSONArray(nextImages)) })
        }
    }

    fun commitAndDismiss() {
        val sx = roundCropCoord(savedCrop?.d("x", 0.0) ?: 0.0, -1.0, 1.0)
        val sy = roundCropCoord(savedCrop?.d("y", 0.0) ?: 0.0, -1.0, 1.0)
        val sz = roundCropCoord((savedCrop?.d("zoom", 1.0) ?: 1.0).coerceIn(1.0, 4.0), 1.0, 4.0)
        if (current != null && (draftX != sx || draftY != sy || draftZoom != sz)) {
            applyCrop(draftX, draftY, draftZoom, commitNow = true)
        }
        onDismiss()
    }

    Dialog(onDismissRequest = ::commitAndDismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth().semantics { testTag = "board-edit-gallery-dialog" },
            shape = RoundedCornerShape(22.dp),
            color = palette.elevated,
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = if (count > 0) "调整显示（${safeIndex + 1}/$count）" else "调整显示",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.text,
                    )
                    Button(
                        onClick = ::commitAndDismiss,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        modifier = Modifier.height(34.dp).semantics { testTag = "board-gallery-edit-done" },
                    ) {
                        Text("完成", fontSize = 13.sp)
                    }
                }

                // Cropped photo window
                Box(
                    modifier =
                        Modifier.fillMaxWidth()
                            .aspectRatio(windowAspect)
                            .clip(RoundedCornerShape(14.dp))
                            .border(2.dp, palette.primary, RoundedCornerShape(14.dp))
                            .background(palette.text.copy(alpha = 0.06f))
                            .clipToBounds()
                            .onSizeChanged { previewSize = it }
                            .pointerInput(itemId, safeIndex, count) {
                                if (count == 0) return@pointerInput
                                detectTransformGestures { _, pan, zoom, _ ->
                                    val w = previewSize.width.toDouble().coerceAtLeast(1.0)
                                    val h = previewSize.height.toDouble().coerceAtLeast(1.0)
                                    val c = images.getOrNull(safeIndex) ?: return@detectTransformGestures
                                    val nextZoom = (draftZoom * zoom.toDouble()).coerceIn(1.0, 4.0)
                                    val box =
                                        galleryImageBox(
                                            imgW = c.d("width", 1.0),
                                            imgH = c.d("height", 1.0),
                                            cropX = draftX,
                                            cropY = draftY,
                                            cropZoom = nextZoom,
                                            w = w,
                                            h = h,
                                        )
                                    val rangeX = box.width - w
                                    val rangeY = box.height - h
                                    val nx =
                                        if (rangeX > 0.0) (draftX - (2.0 * pan.x) / rangeX).coerceIn(-1.0, 1.0)
                                        else 0.0
                                    val ny =
                                        if (rangeY > 0.0) (draftY - (2.0 * pan.y) / rangeY).coerceIn(-1.0, 1.0)
                                        else 0.0
                                    applyCrop(nx, ny, nextZoom, commitNow = false)
                                }
                            },
                    contentAlignment = Alignment.Center,
                ) {
                    if (current == null) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text("图库里还没有图片", color = palette.muted, fontSize = 13.sp)
                            OutlinedButton(onClick = onAddImages) {
                                Text("＋ 添加图片")
                            }
                        }
                    } else if (previewSize.width > 0 && previewSize.height > 0) {
                        val w = previewSize.width.toDouble()
                        val h = previewSize.height.toDouble()
                        val box =
                            galleryImageBox(
                                imgW = current.d("width", 1.0),
                                imgH = current.d("height", 1.0),
                                cropX = draftX,
                                cropY = draftY,
                                cropZoom = draftZoom,
                                w = w,
                                h = h,
                            )
                        val isGif = isGifContent(current.s("mime"), current.optBoolean("animated", false))
                        Layout(
                            content = {
                                BoardAssetImage(
                                    store = store,
                                    tripId = tripId,
                                    assetId = current.s("assetId"),
                                    src = current.s("src"),
                                    variant = "full",
                                    isGif = isGif,
                                    playAnimated = isGif && !palette.reducedMotion,
                                    oneShot = false,
                                    reducedMotion = palette.reducedMotion,
                                    onManualPlay = {},
                                    onOneShotComplete = {},
                                    contentScale = ContentScale.Crop,
                                    showPlayButton = false,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            },
                        ) { measurables, constraints ->
                            val placeable =
                                measurables.first().measure(
                                    Constraints.fixed(
                                        max(1, box.width.roundToInt()),
                                        max(1, box.height.roundToInt()),
                                    )
                                )
                            layout(constraints.maxWidth, constraints.maxHeight) {
                                placeable.place(box.left.roundToInt(), box.top.roundToInt())
                            }
                        }
                    }

                    if (count > 1) {
                        Surface(
                            modifier =
                                Modifier.align(Alignment.CenterStart)
                                    .padding(start = 8.dp)
                                    .size(30.dp)
                                    .clickable { onIndexChange((safeIndex - 1 + count) % count) }
                                    .semantics { testTag = "board-gallery-edit-prev" },
                            shape = CircleShape,
                            color = designColors.surface.copy(alpha = 0.88f),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Outlined.ChevronLeft, contentDescription = "上一张", tint = palette.text, modifier = Modifier.size(20.dp))
                            }
                        }
                        Surface(
                            modifier =
                                Modifier.align(Alignment.CenterEnd)
                                    .padding(end = 8.dp)
                                    .size(30.dp)
                                    .clickable { onIndexChange((safeIndex + 1) % count) }
                                    .semantics { testTag = "board-gallery-edit-next" },
                            shape = CircleShape,
                            color = designColors.surface.copy(alpha = 0.88f),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Outlined.ChevronRight, contentDescription = "下一张", tint = palette.text, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                }

                // Crop controls (zoom − / % / + / reset)
                if (current != null) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        IconButton(
                            onClick = { applyCrop(draftX, draftY, draftZoom / 1.2, commitNow = true) },
                            modifier = Modifier.size(34.dp).semantics { testTag = "board-gallery-crop-zoom-out" },
                        ) {
                            Icon(Icons.Outlined.Remove, contentDescription = "缩小", tint = palette.text, modifier = Modifier.size(18.dp))
                        }
                        Text(
                            text = "${(draftZoom * 100.0).roundToInt()}%",
                            color = palette.text,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.semantics { testTag = "board-gallery-crop-zoom-pct" },
                        )
                        IconButton(
                            onClick = { applyCrop(draftX, draftY, draftZoom * 1.2, commitNow = true) },
                            modifier = Modifier.size(34.dp).semantics { testTag = "board-gallery-crop-zoom-in" },
                        ) {
                            Icon(Icons.Outlined.Add, contentDescription = "放大", tint = palette.text, modifier = Modifier.size(18.dp))
                        }
                        TextButton(
                            onClick = { applyCrop(0.0, 0.0, 1.0, commitNow = true) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.semantics { testTag = "board-gallery-crop-reset" },
                        ) {
                            Text("重置", fontSize = 13.sp)
                        }
                        Spacer(Modifier.weight(1f))
                        TextButton(
                            onClick = { applyCrop(draftX, draftY, draftZoom, commitNow = true) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.semantics { testTag = "board-gallery-crop-apply" },
                        ) {
                            Text("应用位置", fontSize = 12.5.sp)
                        }
                    }
                }

                // Bottom action row: add images / remove current
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = onAddImages,
                        enabled = count < BOARD_GALLERY_MAX_IMAGES,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.semantics { testTag = "board-gallery-edit-add" },
                    ) {
                        Icon(Icons.Outlined.AddPhotoAlternate, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("添加图片", fontSize = 13.sp)
                    }
                    if (current != null) {
                        OutlinedButton(
                            onClick = {
                                val nextImages = images.filterIndexed { idx, _ -> idx != safeIndex }
                                onCommitContent(content.copyJson().apply { put("images", JSONArray(nextImages)) })
                                onIndexChange(max(0, min(safeIndex, nextImages.lastIndex)))
                            },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.danger),
                            border = BorderStroke(1.dp, palette.danger.copy(alpha = 0.45f)),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier.semantics { testTag = "board-gallery-edit-remove" },
                        ) {
                            Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("移除这张", fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    }
}
