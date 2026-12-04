package wang.jscloud.journey

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

const val BOARD_IMAGE_MAX_RAW_BYTES = 40L * 1024L * 1024L
const val BOARD_IMAGE_FULL_LIMIT = 1468006 // Math.round(1.4 * 1024 * 1024)
const val BOARD_IMAGE_GIF_LIMIT = 5 * 1024 * 1024
const val BOARD_IMAGE_THUMB_LIMIT = 280 * 1024
const val BOARD_IMAGE_FULL_MAX_SIDE = 2048
const val BOARD_IMAGE_THUMB_MAX_SIDE = 400
const val BOARD_IMAGE_MAX_BATCH = 12
const val BOARD_GALLERY_MAX_IMAGES = 30
const val BOARD_MAX_STICKERS = 120

private val ENCODE_SIDES = listOf(1.0, 0.75, 0.5, 0.35, 0.25)
private val LOSSY_QUALITIES = listOf(88, 76, 62, 50)
private val PASSTHROUGH_MIMES = setOf("image/jpeg", "image/png", "image/webp")
private val ALPHA_SOURCE_MIMES = setOf("image/png", "image/webp", "image/gif")

data class BoardPickedImage(
    val bytes: ByteArray,
    val mime: String,
    val fileName: String,
    val reportedSizeBytes: Long = bytes.size.toLong(),
)

data class DecodedImageHandle(
    val width: Int,
    val height: Int,
    val hasAlpha: Boolean,
    val needsOrientationFix: Boolean = false,
    internal val nativeBitmap: Any? = null,
)

data class EncodedImageBytes(
    val bytes: ByteArray,
    val mime: String,
)

data class ProcessedBoardImage(
    val fullBytes: ByteArray,
    val fullMime: String,
    val thumbBytes: ByteArray,
    val thumbMime: String,
    val width: Int,
    val height: Int,
    val isGif: Boolean,
    val converted: Boolean,
)

data class UploadedBoardAsset(
    val assetId: String,
    val width: Int,
    val height: Int,
    val isGif: Boolean,
    val mime: String,
    val converted: Boolean,
)

data class BoardUploadPlaceholder(
    val id: String,
    val frame: BoardFrame,
    val status: String, // "uploading" | "failed"
    val message: String = "",
    val retrySource: BoardPickedImage? = null,
)

/** Test-only picker injection so instrumentation tests do not rely on OS photo picker dialogs. */
internal object BoardMediaTestHooks {
    @Volatile
    var pickHandler: ((mode: String, maxCount: Int) -> List<BoardPickedImage>?)? = null
}

interface BoardImageCodec {
    fun decode(rawBytes: ByteArray, mime: String): DecodedImageHandle?

    fun encode(handle: DecodedImageHandle, targetW: Int, targetH: Int, mime: String, quality: Int?): ByteArray?

    fun recycle(handle: DecodedImageHandle) {}
}

fun sniffImageMime(bytes: ByteArray): String? {
    if (bytes.size >= 3 &&
        (bytes[0].toInt() and 0xFF) == 0xFF &&
        (bytes[1].toInt() and 0xFF) == 0xD8 &&
        (bytes[2].toInt() and 0xFF) == 0xFF
    ) {
        return "image/jpeg"
    }
    if (bytes.size >= 8 &&
        (bytes[0].toInt() and 0xFF) == 0x89 &&
        bytes[1] == 0x50.toByte() &&
        bytes[2] == 0x4E.toByte() &&
        bytes[3] == 0x47.toByte() &&
        bytes[4] == 0x0D.toByte() &&
        bytes[5] == 0x0A.toByte() &&
        bytes[6] == 0x1A.toByte() &&
        bytes[7] == 0x0A.toByte()
    ) {
        return "image/png"
    }
    if (bytes.size >= 6) {
        val hdr = String(bytes, 0, 6, Charsets.US_ASCII)
        if (hdr == "GIF87a" || hdr == "GIF89a") return "image/gif"
    }
    if (bytes.size >= 12 &&
        String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF" &&
        String(bytes, 8, 4, Charsets.US_ASCII) == "WEBP"
    ) {
        return "image/webp"
    }
    return null
}

private fun encodeUnder(
    handle: DecodedImageHandle,
    maxSide: Int,
    types: List<String>,
    limit: Int,
    codec: BoardImageCodec,
): EncodedImageBytes? {
    val w0 = handle.width.coerceAtLeast(1)
    val h0 = handle.height.coerceAtLeast(1)
    val max0 = max(w0, h0).toDouble()
    var last: EncodedImageBytes? = null
    for (factor in ENCODE_SIDES) {
        val side = maxSide * factor
        val k = min(1.0, side / max0)
        val tw = max(1, (w0 * k).roundToInt())
        val th = max(1, (h0 * k).roundToInt())
        for (type in types) {
            val qualities = if (type == "image/png") listOf<Int?>(null) else LOSSY_QUALITIES
            for (q in qualities) {
                val encoded = codec.encode(handle, tw, th, type, q) ?: break
                val candidate = EncodedImageBytes(encoded, type)
                last = candidate
                if (encoded.size <= limit) return candidate
            }
        }
    }
    return last
}

/**
 * Port of `processImageFile` in `app/src/board-sync.js`:
 * - Reject files > 40 MB
 * - Static thumb (GIF takes first frame): max side 400, WebP/JPEG, <= 280 KB
 * - GIF <= 5 MB: preserve animated GIF raw bytes; GIF > 5 MB: convert to static image (`converted = true`)
 * - JPEG/PNG/WebP <= 1.4 MB and maxSide <= 2048 without EXIF orientation fix: passthrough raw bytes
 * - Otherwise re-encode max side 2048 under 1.4 MB, keeping alpha when requested
 */
fun processImageBytes(
    rawBytes: ByteArray,
    declaredMime: String,
    fileName: String,
    keepAlpha: Boolean = true,
    codec: BoardImageCodec = AndroidBoardImageCodec,
    rawSizeBytes: Long = rawBytes.size.toLong(),
): ProcessedBoardImage {
    val effectiveSizeBytes = max(rawBytes.size.toLong(), rawSizeBytes)
    if (effectiveSizeBytes > BOARD_IMAGE_MAX_RAW_BYTES) {
        throw IllegalArgumentException("图片文件过大（超过 40MB）")
    }
    val sniffed = sniffImageMime(rawBytes)
    val isGif =
        declaredMime.equals("image/gif", ignoreCase = true) ||
            fileName.lowercase().endsWith(".gif") ||
            sniffed == "image/gif"

    val decoded =
        codec.decode(rawBytes, sniffed ?: declaredMime)
            ?: throw IllegalArgumentException("这张图片无法读取，换一张试试")

    try {
        val origW = decoded.width.coerceAtLeast(1)
        val origH = decoded.height.coerceAtLeast(1)

        val thumb =
            encodeUnder(
                handle = decoded,
                maxSide = BOARD_IMAGE_THUMB_MAX_SIDE,
                types = listOf("image/webp", "image/jpeg"),
                limit = BOARD_IMAGE_THUMB_LIMIT,
                codec = codec,
            ) ?: throw IllegalArgumentException("这张图片无法读取，换一张试试")
        if (thumb.bytes.size > 300 * 1024) {
            throw IllegalArgumentException("图片压缩后仍然太大，换一张试试")
        }

        if (isGif && sniffed == "image/gif" && effectiveSizeBytes <= BOARD_IMAGE_GIF_LIMIT.toLong()) {
            return ProcessedBoardImage(
                fullBytes = rawBytes,
                fullMime = "image/gif",
                thumbBytes = thumb.bytes,
                thumbMime = thumb.mime,
                width = origW,
                height = origH,
                isGif = true,
                converted = false,
            )
        }

        val effectiveMime = sniffed ?: declaredMime
        if (!isGif &&
            sniffed in PASSTHROUGH_MIMES &&
            effectiveSizeBytes <= BOARD_IMAGE_FULL_LIMIT.toLong() &&
            max(origW, origH) <= BOARD_IMAGE_FULL_MAX_SIDE &&
            !decoded.needsOrientationFix
        ) {
            return ProcessedBoardImage(
                fullBytes = rawBytes,
                fullMime = sniffed!!,
                thumbBytes = thumb.bytes,
                thumbMime = thumb.mime,
                width = origW,
                height = origH,
                isGif = false,
                converted = false,
            )
        }

        val alpha = keepAlpha && (effectiveMime in ALPHA_SOURCE_MIMES || decoded.hasAlpha)
        val fullTypes = if (alpha) listOf("image/webp", "image/png") else listOf("image/jpeg")
        val full =
            encodeUnder(
                handle = decoded,
                maxSide = BOARD_IMAGE_FULL_MAX_SIDE,
                types = fullTypes,
                limit = BOARD_IMAGE_FULL_LIMIT,
                codec = codec,
            )
        if (full == null || full.bytes.size > BOARD_IMAGE_FULL_LIMIT) {
            throw IllegalArgumentException("图片压缩后仍然太大，换一张试试")
        }
        return ProcessedBoardImage(
            fullBytes = full.bytes,
            fullMime = full.mime,
            thumbBytes = thumb.bytes,
            thumbMime = thumb.mime,
            width = origW,
            height = origH,
            isGif = false,
            converted = isGif,
        )
    } finally {
        codec.recycle(decoded)
    }
}

object AndroidBoardImageCodec : BoardImageCodec {
    override fun decode(rawBytes: ByteArray, mime: String): DecodedImageHandle? {
        if (rawBytes.isEmpty()) return null
        val orientation =
            runCatching {
                ExifInterface(ByteArrayInputStream(rawBytes)).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (bounds.outWidth / sample > BOARD_IMAGE_FULL_MAX_SIDE * 2 ||
            bounds.outHeight / sample > BOARD_IMAGE_FULL_MAX_SIDE * 2
        ) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        var bmp = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, opts) ?: return null
        val matrix = exifMatrix(orientation)
        val needsOrientationFix = orientation != ExifInterface.ORIENTATION_NORMAL && orientation != ExifInterface.ORIENTATION_UNDEFINED
        if (!matrix.isIdentity) {
            val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true)
            if (rotated !== bmp) bmp.recycle()
            bmp = rotated
        }
        val swapped =
            orientation == ExifInterface.ORIENTATION_ROTATE_90 ||
                orientation == ExifInterface.ORIENTATION_ROTATE_270 ||
                orientation == ExifInterface.ORIENTATION_TRANSPOSE ||
                orientation == ExifInterface.ORIENTATION_TRANSVERSE
        val origW = if (swapped) bounds.outHeight else bounds.outWidth
        val origH = if (swapped) bounds.outWidth else bounds.outHeight
        return DecodedImageHandle(
            width = origW,
            height = origH,
            hasAlpha = bmp.hasAlpha(),
            needsOrientationFix = needsOrientationFix,
            nativeBitmap = bmp,
        )
    }

    override fun encode(
        handle: DecodedImageHandle,
        targetW: Int,
        targetH: Int,
        mime: String,
        quality: Int?,
    ): ByteArray? {
        val src = handle.nativeBitmap as? Bitmap ?: return null
        val scaled =
            if (src.width == targetW && src.height == targetH) src
            else Bitmap.createScaledBitmap(src, targetW, targetH, true)
        return try {
            val fmt =
                when (mime) {
                    "image/webp" ->
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Bitmap.CompressFormat.WEBP_LOSSY
                        else @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP
                    "image/png" -> Bitmap.CompressFormat.PNG
                    else -> Bitmap.CompressFormat.JPEG
                }
            val out = ByteArrayOutputStream()
            val ok = scaled.compress(fmt, quality ?: 100, out)
            if (ok) out.toByteArray() else null
        } finally {
            if (scaled !== src) scaled.recycle()
        }
    }

    override fun recycle(handle: DecodedImageHandle) {
        (handle.nativeBitmap as? Bitmap)?.recycle()
    }

    private fun exifMatrix(orientation: Int): Matrix =
        Matrix().apply {
            when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> postRotate(90f)
                ExifInterface.ORIENTATION_ROTATE_180 -> postRotate(180f)
                ExifInterface.ORIENTATION_ROTATE_270 -> postRotate(270f)
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> postScale(-1f, 1f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> postScale(1f, -1f)
                ExifInterface.ORIENTATION_TRANSPOSE -> {
                    postRotate(90f)
                    postScale(-1f, 1f)
                }
                ExifInterface.ORIENTATION_TRANSVERSE -> {
                    postRotate(270f)
                    postScale(-1f, 1f)
                }
            }
        }
}

fun readPickedImageFromUri(resolver: ContentResolver, uri: Uri): BoardPickedImage? =
    runCatching {
        val mime = resolver.getType(uri).orEmpty()
        var name = "image"
        var declaredSize = -1L
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIdx >= 0) name = c.getString(nameIdx) ?: name
                val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                if (sizeIdx >= 0 && !c.isNull(sizeIdx)) declaredSize = c.getLong(sizeIdx)
            }
        }
        if (declaredSize > BOARD_IMAGE_MAX_RAW_BYTES) {
            return@runCatching BoardPickedImage(
                bytes = ByteArray(0),
                mime = mime.ifBlank { "image/jpeg" },
                fileName = name,
                reportedSizeBytes = declaredSize,
            )
        }
        val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: return@runCatching null
        BoardPickedImage(
            bytes = bytes,
            mime = mime.ifBlank { sniffImageMime(bytes) ?: "image/jpeg" },
            fileName = name,
            reportedSizeBytes = max(declaredSize, bytes.size.toLong()),
        )
    }.getOrNull()

fun uploadBoardAsset(
    api: JourneyApi,
    tripId: String,
    picked: BoardPickedImage,
    keepAlpha: Boolean = true,
    codec: BoardImageCodec = AndroidBoardImageCodec,
    assetId: String = UUID.randomUUID().toString(),
): UploadedBoardAsset {
    val processed =
        processImageBytes(
            rawBytes = picked.bytes,
            declaredMime = picked.mime,
            fileName = picked.fileName,
            keepAlpha = keepAlpha,
            codec = codec,
            rawSizeBytes = picked.reportedSizeBytes,
        )
    val encTrip = JourneyApi.encode(tripId)
    val encAsset = JourneyApi.encode(assetId)
    // Upload full variant first, then thumb variant (Board spec §5 B5)
    api.putBinary("/api/trips/$encTrip/assets/$encAsset?variant=full", processed.fullBytes, processed.fullMime)
    api.putBinary("/api/trips/$encTrip/assets/$encAsset?variant=thumb", processed.thumbBytes, processed.thumbMime)
    return UploadedBoardAsset(
        assetId = assetId,
        width = processed.width,
        height = processed.height,
        isGif = processed.isGif,
        mime = processed.fullMime,
        converted = processed.converted,
    )
}

fun buildImageItemSpec(
    uploaded: UploadedBoardAsset,
    placeholderFrame: BoardFrame,
    activeItems: List<JSONObject>,
): JSONObject {
    val origW = (if (uploaded.width > 0) uploaded.width else 400).toDouble()
    val origH = (if (uploaded.height > 0) uploaded.height else 300).toDouble()
    val w = boardJsRound(min(320.0, origW))
    val h = boardJsRound(w * (origH / origW))
    val x = boardJsRound(placeholderFrame.x + placeholderFrame.w / 2.0 - w / 2.0)
    val y = boardJsRound(placeholderFrame.y + placeholderFrame.h / 2.0 - h / 2.0)
    return obj(
        "content" to
            obj(
                "type" to "image",
                "assetId" to uploaded.assetId,
                "mime" to uploaded.mime,
                "width" to uploaded.width,
                "height" to uploaded.height,
                "animated" to uploaded.isGif,
                "caption" to "",
            ),
        "style" to obj("frameStyle" to "none"),
        "frame" to BoardFrame(x, y, w, h, 0.0, 1.0).toJson(),
        "z" to topZ(activeItems),
    )
}

fun buildGalleryImageEntry(uploaded: UploadedBoardAsset): JSONObject =
    obj(
        "assetId" to uploaded.assetId,
        "mime" to uploaded.mime,
        "width" to uploaded.width,
        "height" to uploaded.height,
        "animated" to uploaded.isGif,
        "crop" to obj("x" to 0.0, "y" to 0.0, "zoom" to 1.0),
    )

fun buildGalleryItemSpec(
    uploadedList: List<UploadedBoardAsset>,
    spawnPoint: BoardPoint,
    activeItems: List<JSONObject>,
): JSONObject {
    val first = uploadedList.first()
    val fw = (if (first.width > 0) first.width else 400).toDouble()
    val fh = (if (first.height > 0) first.height else 300).toDouble()
    val ratio = snapRatio(fw / fh)
    val size = galleryFrameSize(if (ratioNumber(ratio) >= 1.0) 360.0 else 260.0, ratio)
    return obj(
        "content" to
            obj(
                "type" to "gallery",
                "images" to JSONArray(uploadedList.map(::buildGalleryImageEntry)),
            ),
        "style" to obj("ratio" to ratio),
        "frame" to BoardFrame(spawnPoint.x, spawnPoint.y, size.w, size.h, 0.0, 1.0).toJson(),
        "z" to topZ(activeItems),
    )
}

fun buildStickerItemData(
    uploaded: UploadedBoardAsset,
    sticker: JSONObject,
    spawnPoint: BoardPoint,
    activeItems: List<JSONObject>,
): JSONObject {
    val tmpl = specTemplate(BoardCreateSpec.Sticker(sticker))
    val side = 140
    return obj(
        "content" to
            obj(
                "type" to "image",
                "assetId" to uploaded.assetId,
                "mime" to uploaded.mime.ifBlank { sticker.s("mime").ifBlank { "image/png" } },
                "width" to if (uploaded.width > 0) uploaded.width else sticker.optInt("width", side),
                "height" to if (uploaded.height > 0) uploaded.height else sticker.optInt("height", side),
                "animated" to uploaded.isGif,
                "caption" to "",
            ),
        "style" to obj("frameStyle" to "sticker"),
        "frame" to BoardFrame(spawnPoint.x, spawnPoint.y, tmpl.w, tmpl.h, 0.0, 1.0).toJson(),
        "z" to topZ(activeItems),
    )
}
