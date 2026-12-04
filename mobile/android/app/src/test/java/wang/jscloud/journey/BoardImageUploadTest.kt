package wang.jscloud.journey

import java.util.concurrent.TimeUnit
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class BoardImageUploadTest {
    private class FakeCodec(
        private val width: Int = 800,
        private val height: Int = 600,
        private val hasAlpha: Boolean = false,
        private val needsOrientationFix: Boolean = false,
        private val failDecode: Boolean = false,
        private val encodeHandler: (targetW: Int, targetH: Int, mime: String, quality: Int?) -> ByteArray? =
            { tw, th, mime, q ->
                val header =
                    when (mime) {
                        "image/png" -> byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
                        "image/webp" -> "RIFF0000WEBP".toByteArray(Charsets.US_ASCII)
                        else -> byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
                    }
                val sizeHint = ((q ?: 100) + tw + th) / 20
                header + ByteArray(sizeHint.coerceIn(16, 4096))
            },
    ) : BoardImageCodec {
        val encodeCalls = mutableListOf<String>()

        override fun decode(rawBytes: ByteArray, mime: String): DecodedImageHandle? {
            if (failDecode) return null
            return DecodedImageHandle(
                width = width,
                height = height,
                hasAlpha = hasAlpha,
                needsOrientationFix = needsOrientationFix,
            )
        }

        override fun encode(
            handle: DecodedImageHandle,
            targetW: Int,
            targetH: Int,
            mime: String,
            quality: Int?,
        ): ByteArray? {
            encodeCalls.add("$mime@${targetW}x$targetH:q=${quality ?: "-"}")
            return encodeHandler(targetW, targetH, mime, quality)
        }
    }

    private fun pngMagic(size: Int = 128): ByteArray =
        byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(size - 8)

    private fun jpegMagic(size: Int = 128): ByteArray =
        byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(size - 4)

    private fun webpMagic(size: Int = 128): ByteArray =
        ("RIFF" + "0000" + "WEBP").toByteArray(Charsets.US_ASCII) + ByteArray(size - 12)

    private fun gifMagic(size: Int = 128): ByteArray =
        "GIF89a".toByteArray(Charsets.US_ASCII) + ByteArray(size - 6)

    @Test
    fun sniffImageMimeDetectsSupportedFormatsAndRejectsGarbage() {
        assertEquals("image/jpeg", sniffImageMime(jpegMagic()))
        assertEquals("image/png", sniffImageMime(pngMagic()))
        assertEquals("image/gif", sniffImageMime(gifMagic()))
        assertEquals("image/webp", sniffImageMime(webpMagic()))
        assertNull(sniffImageMime("not-an-image".toByteArray()))
        assertNull(sniffImageMime(ByteArray(2)))
    }

    @Test
    fun processImageRejectsOver40MbAndUnreadableFiles() {
        val overLimitErr =
            assertThrows(IllegalArgumentException::class.java) {
                processImageBytes(
                    rawBytes = jpegMagic(64),
                    declaredMime = "image/jpeg",
                    fileName = "huge.jpg",
                    codec = FakeCodec(),
                    rawSizeBytes = BOARD_IMAGE_MAX_RAW_BYTES + 1L,
                )
            }
        assertEquals("图片文件过大（超过 40MB）", overLimitErr.message)

        val unreadableErr =
            assertThrows(IllegalArgumentException::class.java) {
                processImageBytes(
                    rawBytes = jpegMagic(64),
                    declaredMime = "image/jpeg",
                    fileName = "broken.jpg",
                    codec = FakeCodec(failDecode = true),
                )
            }
        assertEquals("这张图片无法读取，换一张试试", unreadableErr.message)
    }

    @Test
    fun processImagePreservesSmallStaticPassthroughAndGenerates400pxThumb() {
        val rawPng = pngMagic(512)
        val pngCodec = FakeCodec(width = 1600, height = 1200, hasAlpha = true)
        val outPng = processImageBytes(rawPng, "image/png", "photo.png", keepAlpha = true, codec = pngCodec)
        assertSame(rawPng, outPng.fullBytes)
        assertEquals("image/png", outPng.fullMime)
        assertFalse(outPng.isGif)
        assertFalse(outPng.converted)
        assertEquals("image/webp", outPng.thumbMime)
        assertTrue(outPng.thumbBytes.size <= BOARD_IMAGE_THUMB_LIMIT)
        assertTrue(pngCodec.encodeCalls.single().startsWith("image/webp@400x300"))

        val rawJpg = jpegMagic(1024)
        val jpgCodec = FakeCodec(width = 2048, height = 1024, hasAlpha = false)
        val outJpg = processImageBytes(rawJpg, "image/jpeg", "pic.jpg", keepAlpha = true, codec = jpgCodec)
        assertSame(rawJpg, outJpg.fullBytes)
        assertEquals("image/jpeg", outJpg.fullMime)

        val rawWebp = webpMagic(600)
        val webpCodec = FakeCodec(width = 1000, height = 800, hasAlpha = true)
        val outWebp = processImageBytes(rawWebp, "image/webp", "pic.webp", keepAlpha = true, codec = webpCodec)
        assertSame(rawWebp, outWebp.fullBytes)
        assertEquals("image/webp", outWebp.fullMime)
    }

    @Test
    fun processImageReencodesOversizedOrHeavyFilesPreservingAlphaOrUsingJpeg() {
        // Large transparent PNG (> 2048px) -> WebP preserving alpha at maxSide 2048
        val rawLargePng = pngMagic(2000)
        val alphaCodec = FakeCodec(width = 4096, height = 2048, hasAlpha = true)
        val outAlpha = processImageBytes(rawLargePng, "image/png", "big.png", keepAlpha = true, codec = alphaCodec)
        assertFalse(outAlpha.isGif)
        assertFalse(outAlpha.converted)
        assertEquals("image/webp", outAlpha.fullMime)
        assertEquals(4096, outAlpha.width)
        assertEquals(2048, outAlpha.height)
        assertTrue(alphaCodec.encodeCalls.any { it.startsWith("image/webp@2048x1024") })

        // Transparent PNG where WebP fails -> falls back to PNG preserving alpha
        val pngFallbackCodec =
            FakeCodec(
                width = 3000,
                height = 3000,
                hasAlpha = true,
                encodeHandler = { tw, _, mime, _ ->
                    if (tw <= 400 && mime == "image/jpeg") jpegMagic(4096)
                    else if (tw > 400 && mime == "image/png") pngMagic(100_000)
                    else null
                },
            )
        val outFallback = processImageBytes(pngMagic(400), "image/png", "big.png", keepAlpha = true, codec = pngFallbackCodec)
        assertEquals("image/png", outFallback.fullMime)
        assertEquals("image/jpeg", outFallback.thumbMime)

        // Heavy opaque JPEG (> 1.4MB) -> steps down quality / scale to fit under 1.4MB
        var attempts = 0
        val opaqueCodec =
            FakeCodec(
                width = 1600,
                height = 1200,
                hasAlpha = false,
                encodeHandler = { tw, _, mime, q ->
                    if (tw <= 400) jpegMagic(20_000)
                    else {
                        attempts++
                        val sz = if (q == 50) 900_000 else BOARD_IMAGE_FULL_LIMIT + 50_000
                        jpegMagic(sz)
                    }
                },
            )
        val outHeavy =
            processImageBytes(
                rawBytes = jpegMagic(500),
                declaredMime = "image/jpeg",
                fileName = "heavy.jpg",
                keepAlpha = false,
                codec = opaqueCodec,
                rawSizeBytes = (BOARD_IMAGE_FULL_LIMIT + 10_000).toLong(),
            )
        assertEquals("image/jpeg", outHeavy.fullMime)
        assertTrue(outHeavy.fullBytes.size <= BOARD_IMAGE_FULL_LIMIT)
        assertTrue(attempts >= 4)

        // Exif rotation requires re-encode even for small files
        val rotatedCodec = FakeCodec(width = 1200, height = 900, hasAlpha = false, needsOrientationFix = true)
        val rawRot = jpegMagic(500)
        val outRot = processImageBytes(rawRot, "image/jpeg", "rot.jpg", keepAlpha = true, codec = rotatedCodec)
        assertNotSame(rawRot, outRot.fullBytes)
        assertEquals("image/jpeg", outRot.fullMime)

        // Still over limit after all retries -> throws
        val impossibleCodec =
            FakeCodec(
                width = 2000,
                height = 2000,
                hasAlpha = false,
                encodeHandler = { tw, _, _, _ ->
                    if (tw <= 400) jpegMagic(10_000) else jpegMagic(BOARD_IMAGE_FULL_LIMIT + 100)
                },
            )
        val tooBigErr =
            assertThrows(IllegalArgumentException::class.java) {
                processImageBytes(
                    rawBytes = jpegMagic(100),
                    declaredMime = "image/jpeg",
                    fileName = "huge.jpg",
                    codec = impossibleCodec,
                    rawSizeBytes = (BOARD_IMAGE_FULL_LIMIT + 1000).toLong(),
                )
            }
        assertEquals("图片压缩后仍然太大，换一张试试", tooBigErr.message)
    }

    @Test
    fun processImagePreservesGifUnder5MbAndConvertsOver5MbToStill() {
        val rawGif = gifMagic(1024)
        val gifCodec = FakeCodec(width = 320, height = 240, hasAlpha = true)
        val outGif = processImageBytes(rawGif, "image/gif", "anim.gif", keepAlpha = true, codec = gifCodec)
        assertSame(rawGif, outGif.fullBytes)
        assertEquals("image/gif", outGif.fullMime)
        assertTrue(outGif.isGif)
        assertFalse(outGif.converted)
        assertEquals("image/webp", outGif.thumbMime)

        // GIF > 5MB converts to still image (`converted = true`)
        val outLargeGif =
            processImageBytes(
                rawBytes = rawGif,
                declaredMime = "image/gif",
                fileName = "large.gif",
                keepAlpha = true,
                codec = gifCodec,
                rawSizeBytes = (BOARD_IMAGE_GIF_LIMIT + 1).toLong(),
            )
        assertFalse(outLargeGif.isGif)
        assertTrue(outLargeGif.converted)
        assertEquals("image/webp", outLargeGif.fullMime)
    }

    @Test
    fun uploadBoardAssetPutOrderAndApi204AndToStickersDuplicate() {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true,"variant":"full"}"""))
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true,"variant":"thumb"}"""))
            server.enqueue(MockResponse().setResponseCode(204).setBody(""))
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"id":"st-1","duplicate":true}"""))

            val emptyJar =
                object : CookieJar {
                    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {}
                    override fun loadForRequest(url: HttpUrl): List<Cookie> = emptyList()
                }
            val api = JourneyApi(server.url("/").toString().trimEnd('/'), emptyJar).apply { csrf = "csrf-123" }

            val res =
                uploadBoardAsset(
                    api = api,
                    tripId = "trip-1",
                    picked = BoardPickedImage(pngMagic(256), "image/png", "a.png"),
                    codec = FakeCodec(width = 640, height = 480, hasAlpha = true),
                    assetId = "asset-abc",
                )
            assertEquals("asset-abc", res.assetId)
            assertEquals("image/png", res.mime)
            assertEquals(640, res.width)
            assertEquals(480, res.height)

            val req1 = server.takeRequest(2, TimeUnit.SECONDS)!!
            assertEquals("PUT", req1.method)
            assertEquals("/api/trips/trip-1/assets/asset-abc?variant=full", req1.path)
            assertEquals("image/png", req1.getHeader("Content-Type")?.substringBefore(';'))
            assertEquals("csrf-123", req1.getHeader("X-CSRF-Token"))

            val req2 = server.takeRequest(2, TimeUnit.SECONDS)!!
            assertEquals("PUT", req2.method)
            assertEquals("/api/trips/trip-1/assets/asset-abc?variant=thumb", req2.path)
            assertEquals("image/webp", req2.getHeader("Content-Type")?.substringBefore(';'))

            val delRes = api.request("/api/me/stickers/st-1", "DELETE")
            assertEquals(0, delRes.length())
            val req3 = server.takeRequest(2, TimeUnit.SECONDS)!!
            assertEquals("DELETE", req3.method)

            val dupRes = api.request("/api/trips/trip-1/assets/asset-abc/to-stickers?w=640&h=480", "POST")
            assertTrue(dupRes.optBoolean("duplicate", false))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun b5ItemBuildersAndGallerySideSnapResizeMatchWeb() {
        val uploaded = UploadedBoardAsset("a-1", width = 800, height = 400, isGif = false, mime = "image/png", converted = false)
        val imgSpec = buildImageItemSpec(uploaded, BoardFrame(100.0, 200.0, 240.0, 180.0), emptyList())
        assertEquals("image", imgSpec.o("content").s("type"))
        assertEquals("none", imgSpec.o("style").s("frameStyle"))
        assertEquals(320.0, imgSpec.o("frame").d("w"), 1e-6)
        assertEquals(160.0, imgSpec.o("frame").d("h"), 1e-6)
        assertEquals(60.0, imgSpec.o("frame").d("x"), 1e-6)
        assertEquals(210.0, imgSpec.o("frame").d("y"), 1e-6)

        val galSpec = buildGalleryItemSpec(listOf(uploaded), BoardPoint(50.0, 60.0), emptyList())
        assertEquals("2:1", galSpec.o("style").s("ratio"))
        assertEquals(360.0, galSpec.o("frame").d("w"), 1e-6)
        assertEquals(180.0, galSpec.o("frame").d("h"), 1e-6)
        assertEquals(1, galSpec.o("content").a("images").length())

        val stSpec =
            buildStickerItemData(
                UploadedBoardAsset("a-2", width = 100, height = 200, isGif = false, mime = "image/webp", converted = false),
                obj("id" to "st-1", "mime" to "image/webp", "width" to 100, "height" to 200),
                BoardPoint(10.0, 20.0),
                emptyList(),
            )
        assertEquals("sticker", stSpec.o("style").s("frameStyle"))
        assertEquals(70.0, stSpec.o("frame").d("w"), 1e-6)
        assertEquals(140.0, stSpec.o("frame").d("h"), 1e-6)

        // Gallery side handle drag snaps to GALLERY_SNAP_RATIOS accounting for polaroid padding
        val galleryItem =
            obj(
                "id" to "g-1",
                "content" to obj("type" to "gallery", "images" to JSONArray()),
                "style" to obj("frameStyle" to "polaroid", "ratio" to "4:3"),
                "frame" to BoardFrame(100.0, 100.0, 320.0, 266.0).toJson(),
            )
        val sideRes = sideResizeResult(galleryItem, BoardFrame(100.0, 100.0, 320.0, 266.0), "e", BoardPoint(510.0, 200.0))
        // innerH = 266 - 8 - 30 = 228; dragged w = 410 -> innerW = 410 - 16 = 394; 394/228 = 1.728 -> snaps to 16:9
        assertEquals("16:9", sideRes.ratio)
        assertEquals(421.0, sideRes.frame.w, 1e-6)
        assertEquals("16:9", transformDimLabel(galleryItem, sideRes.frame, galleryRatio = sideRes.ratio))
    }
}
