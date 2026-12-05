package wang.jscloud.journey

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import org.json.JSONObject

object BoardExportTestHooks {
    @Volatile
    var lastExportFile: File? = null

    @Volatile
    var lastExportWidth: Int = 0

    @Volatile
    var lastExportHeight: Int = 0
}

data class BoardExportPlan(
    val bounds: BoardRect,
    val pad: Double,
    val worldW: Double,
    val worldH: Double,
    val scale: Double,
    val pixelW: Int,
    val pixelH: Int,
    val sortedItems: List<JSONObject>,
)

/** Port of `exportScale(W, H)` in `app/src/board-export.js`. */
fun exportScale(w: Double, h: Double): Double {
    val safeW = max(1.0, w)
    val safeH = max(1.0, h)
    val s = min(2.0, min(sqrt(24_000_000.0 / (safeW * safeH)), 16_000.0 / max(safeW, safeH)))
    return max(0.25, s)
}

/** Port of `exportFileName` in `app/src/board-export.js`. */
fun exportFileName(
    tripName: String?,
    boardTitle: String?,
    date: Date = Date(),
): String {
    val regex = Regex("""[\\/:*?"<>|]+""")
    fun clean(raw: String?): String = (raw ?: "").replace(regex, " ").trim()
    val dateStr = SimpleDateFormat("yyyyMMdd", Locale.US).format(date)
    val head = listOf(clean(tripName), clean(boardTitle).ifBlank { "白板" })
        .filter { it.isNotEmpty() }
        .joinToString("-")
    return "$head-$dateStr.png"
}

/** Computes world bounding box + 64 padding + exportScale + sorted z items. */
fun computeBoardExportPlan(
    activeItems: List<JSONObject>,
    measuredTextSizes: Map<String, BoardSize> = emptyMap(),
    pad: Double = 64.0,
): BoardExportPlan? {
    val sorted = sortItemsByZ(activeItems)
    if (sorted.isEmpty()) return null
    val frames =
        sorted.map { it ->
            val raw = itemBoardFrameWithRotation(it)
            val content = itemContentObj(it)
            if (content.s("type") == "text") {
                val m = measuredTextSizes[it.s("id")]
                val autoWidth = itemStyleObj(it).opt("autoWidth") != false
                if (m != null) {
                    raw.copy(
                        w = if (autoWidth) m.w else raw.w,
                        h = m.h,
                    )
                } else {
                    raw
                }
            } else {
                raw
            }
        }
    val bounds = groupBounds(frames) ?: return null
    val worldW = ceil(bounds.w + pad * 2.0)
    val worldH = ceil(bounds.h + pad * 2.0)
    val scale = exportScale(worldW, worldH)
    val pixelW = max(1, (worldW * scale).roundToInt())
    val pixelH = max(1, (worldH * scale).roundToInt())
    return BoardExportPlan(
        bounds = bounds,
        pad = pad,
        worldW = worldW,
        worldH = worldH,
        scale = scale,
        pixelW = pixelW,
        pixelH = pixelH,
        sortedItems = sorted,
    )
}

fun createExportCacheFile(context: Context, fileName: String): File {
    val dir = File(context.cacheDir, "exports").apply { mkdirs() }
    val safe = fileName.replace(Regex("""[\\/:*?"<>|]+"""), "_").ifBlank { "board-export.png" }
    return File(dir, safe)
}

fun writePngBitmapToFile(bitmap: Bitmap, file: File) {
    file.parentFile?.mkdirs()
    FileOutputStream(file).use { out ->
        if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
            throw IllegalStateException("PNG 编码失败")
        }
        out.flush()
    }
}

fun savePngToGallery(context: Context, file: File, fileName: String): Result<Uri> =
    runCatching {
        val resolver = context.contentResolver
        val values =
            ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Journey")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
        val uri =
            resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("无法创建相册条目")
        resolver.openOutputStream(uri)?.use { out ->
            file.inputStream().use { input -> input.copyTo(out) }
        } ?: throw IllegalStateException("无法写入相册文件")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
        }
        uri
    }

fun shareExportedPng(context: Context, file: File) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val intent =
        Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    context.startActivity(Intent.createChooser(intent, "分享白板图片"))
}

/**
 * Renders the whole board offscreen into `graphicsLayer` at full export scale and 64-unit margin
 * without displaying a preview on the live stage.
 */
@Composable
fun BoardExportOffscreenHost(
    plan: BoardExportPlan,
    store: JourneyStore,
    snapshot: JSONObject?,
    tripId: String,
    designColors: DesignTokens.Colors,
    palette: JourneyPalette,
    galleryIndices: Map<String, Int>,
    graphicsLayer: GraphicsLayer,
) {
    val baseDensity = LocalDensity.current.density
    val exportDensity = remember(plan.scale) { Density(density = plan.scale.toFloat(), fontScale = 1f) }
    val scalePx = plan.scale.toFloat()

    Box(Modifier.size(1.dp).clipToBounds()) {
        CompositionLocalProvider(
            LocalDensity provides exportDensity,
            LocalBoardMapDetail provides true,
        ) {
            Box(
                modifier =
                    Modifier.layout { measurable, _ ->
                        val p = measurable.measure(Constraints.fixed(plan.pixelW, plan.pixelH))
                        layout(1, 1) { p.place(0, 0) }
                    }
                        .drawWithContent {
                            graphicsLayer.record(size = IntSize(plan.pixelW, plan.pixelH)) {
                                this@drawWithContent.drawContent()
                            }
                        }
                        .background(designColors.page),
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    drawRect(designColors.page)
                }
                val originX = plan.pad - plan.bounds.x
                val originY = plan.pad - plan.bounds.y
                Layout(
                    content = {
                        plan.sortedItems.forEach { item ->
                            val itemId = item.s("id")
                            BoardItemView(
                                item = item,
                                store = store,
                                snapshot = snapshot,
                                tripId = tripId,
                                zoom = (plan.scale / baseDensity.toDouble()).toFloat(),
                                designColors = designColors,
                                playingGifIds = emptySet(),
                                eligibleGifIds = emptySet(),
                                reducedMotion = true,
                                onManualPlayGif = {},
                                onOneShotGifComplete = {},
                                galleryIndex = galleryIndices[itemId] ?: 0,
                                selected = false,
                                marqueeActive = true,
                                exportMode = true,
                            )
                        }
                    },
                ) { measurables, _ ->
                    val unconstrained = Constraints()
                    val placeables = measurables.map { it.measure(unconstrained) }
                    layout(plan.pixelW, plan.pixelH) {
                        placeables.forEachIndexed { idx, placeable ->
                            val f = itemFrameRect(plan.sortedItems[idx])
                            placeable.place(
                                x = ((f.x + originX) * scalePx).roundToInt(),
                                y = ((f.y + originY) * scalePx).roundToInt(),
                                zIndex = idx.toFloat(),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun BoardExportProgressDialog(
    progress: Float,
    label: String,
    onCancel: () -> Unit,
    palette: JourneyPalette,
) {
    Dialog(onDismissRequest = onCancel) {
        Surface(
            modifier = Modifier.fillMaxWidth().semantics { testTag = "board-export-progress-dialog" },
            shape = RoundedCornerShape(18.dp),
            color = palette.elevated,
            border = BorderStroke(1.dp, palette.border),
            shadowElevation = 6.dp,
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("正在导出白板图片", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = palette.text)
                LinearProgressIndicator(
                    progress = { progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                    color = palette.primary,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "$label · ${(progress.coerceIn(0f, 1f) * 100).roundToInt()}%",
                        color = palette.muted,
                        fontSize = 13.sp,
                    )
                    TextButton(
                        onClick = onCancel,
                        modifier = Modifier.semantics { testTag = "board-export-cancel" },
                    ) {
                        Text("取消")
                    }
                }
            }
        }
    }
}

@Composable
fun BoardExportResultDialog(
    fileName: String,
    width: Int,
    height: Int,
    onSaveToGallery: () -> Unit,
    onShare: () -> Unit,
    onDismiss: () -> Unit,
    palette: JourneyPalette,
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth().semantics { testTag = "board-export-result-dialog" },
            shape = RoundedCornerShape(18.dp),
            color = palette.elevated,
            border = BorderStroke(1.dp, palette.border),
            shadowElevation = 6.dp,
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("白板图片已就绪", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = palette.text)
                Text(
                    "$fileName\n尺寸 ${width} × ${height} 像素（含 64 边距）",
                    color = palette.muted,
                    fontSize = 13.sp,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = onSaveToGallery,
                        modifier = Modifier.weight(1f).semantics { testTag = "board-export-save-gallery" },
                    ) {
                        Text("存入相册")
                    }
                    Button(
                        onClick = onShare,
                        colors = ButtonDefaults.buttonColors(containerColor = palette.primary),
                        modifier = Modifier.weight(1f).semantics { testTag = "board-export-share" },
                    ) {
                        Text("分享图片", color = Color.White)
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.semantics { testTag = "board-export-result-close" },
                    ) {
                        Text("关闭")
                    }
                }
            }
        }
    }
}
