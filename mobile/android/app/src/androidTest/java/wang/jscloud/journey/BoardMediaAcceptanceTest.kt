package wang.jscloud.journey

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.down
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.moveBy
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.up
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BoardMediaAcceptanceTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @After
    fun clearHooks() {
        BoardMediaTestHooks.pickHandler = null
    }

    private fun makeTransparentPng(
        w: Int = 240,
        h: Int = 180,
        fillArgb: Int = 0xCC2EA082.toInt(),
        accentArgb: Int = 0xFFFFD166.toInt(),
    ): BoardPickedImage {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(0x00000000)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fillArgb }
        c.drawCircle(w / 2f, h / 2f, minOf(w, h) * 0.42f, p)
        p.color = accentArgb
        c.drawCircle(w / 2f, h / 2f, minOf(w, h) * 0.18f, p)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        return BoardPickedImage(out.toByteArray(), "image/png", "sample-$fillArgb.png")
    }

    private fun makeAnimatedGif(w: Int = 64, h: Int = 64): BoardPickedImage {
        fun lzwBlock(pixelIdx: Int, count: Int): ByteArray {
            val bits = ArrayList<Int>(count * 5)
            fun push3(v: Int) {
                bits.add(v and 1)
                bits.add((v shr 1) and 1)
                bits.add((v shr 2) and 1)
            }
            push3(4)
            for (i in 0 until count) {
                push3(pixelIdx)
                if ((i + 1) % 2 == 0) push3(4)
            }
            push3(5)
            val out = ByteArray((bits.size + 7) / 8)
            for (j in bits.indices) {
                if (bits[j] != 0) out[j / 8] = (out[j / 8].toInt() or (1 shl (j % 8))).toByte()
            }
            return out
        }

        val bos = ByteArrayOutputStream()
        bos.write("GIF89a".toByteArray(Charsets.US_ASCII))
        bos.write(byteArrayOf((w and 0xFF).toByte(), (w shr 8).toByte(), (h and 0xFF).toByte(), (h shr 8).toByte()))
        bos.write(byteArrayOf(0x80.toByte(), 0, 0))
        // Global color table (2 RGB entries)
        bos.write(byteArrayOf(220.toByte(), 70, 70, 50, 145.toByte(), 225.toByte()))
        // NETSCAPE2.0 loop forever
        bos.write(byteArrayOf(0x21, 0xFF.toByte(), 0x0B))
        bos.write("NETSCAPE2.0".toByteArray(Charsets.US_ASCII))
        bos.write(byteArrayOf(3, 1, 0, 0, 0))
        for (idx in 0..1) {
            bos.write(byteArrayOf(0x21, 0xF9.toByte(), 4, 4, 12, 0, 0, 0))
            bos.write(
                byteArrayOf(
                    0x2C,
                    0,
                    0,
                    0,
                    0,
                    (w and 0xFF).toByte(),
                    (w shr 8).toByte(),
                    (h and 0xFF).toByte(),
                    (h shr 8).toByte(),
                    0,
                    2,
                )
            )
            val lzw = lzwBlock(idx, w * h)
            var off = 0
            while (off < lzw.size) {
                val len = minOf(255, lzw.size - off)
                bos.write(len)
                bos.write(lzw, off, len)
                off += len
            }
            bos.write(0)
        }
        bos.write(0x3B)
        return BoardPickedImage(bos.toByteArray(), "image/gif", "anim.gif")
    }

    private fun waitText(text: String, substring: Boolean = false, timeoutMillis: Long = 20000) {
        compose.waitUntil(timeoutMillis) {
            compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitTag(tag: String, timeoutMillis: Long = 20000) {
        compose.waitUntil(timeoutMillis) {
            compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitTagGone(tag: String, timeoutMillis: Long = 10000) {
        compose.waitUntil(timeoutMillis) {
            compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isEmpty()
        }
    }

    private fun capture(name: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val directory =
            File(instrumentation.targetContext.getExternalFilesDir(null), "acceptance")
                .apply { mkdirs() }
        val shot = instrumentation.uiAutomation.takeScreenshot()
        FileOutputStream(File(directory, "$name.png")).use {
            shot.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        shot.recycle()
    }

    private fun setTheme(label: String) {
        compose.onNodeWithContentDescription("我的设置").performClick()
        waitText("外观")
        compose.onNodeWithText("外观").performClick()
        compose.onAllNodesWithText(label, substring = false).onLast().performClick()
        waitText("完成")
        compose.onNodeWithText("完成").performClick()
        compose.waitUntil(10000) {
            compose.onAllNodesWithText("外观").fetchSemanticsNodes().isEmpty()
        }
    }

    private fun loginAndOpenBoard(identifier: String, password: String, tripName: String) {
        compose.waitUntil(30000) {
            compose.onAllNodesWithText("邮箱或手机号").fetchSemanticsNodes().isNotEmpty() ||
                compose.onAllNodesWithContentDescription("我的设置").fetchSemanticsNodes().isNotEmpty()
        }
        if (compose.onAllNodesWithText("邮箱或手机号").fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithText("邮箱或手机号").performTextInput(identifier)
            compose.onNodeWithText("密码").performTextInput(password)
            compose.onAllNodesWithText("登录").onLast().performClick()
        }
        if (compose.onAllNodesWithText("白板", substring = false).fetchSemanticsNodes().isEmpty()) {
            waitText(tripName)
            compose.onNodeWithText(tripName).performClick()
            waitText("白板")
        }
        compose.onNodeWithText("白板", substring = false).performClick()
        waitTag("board-title-chip")
        waitTag("board-zoom-bar")
        waitTag("board-toolbar")
    }

    private fun clearBoardSelection() {
        val stageBounds = compose.onNodeWithTag("board-stage").fetchSemanticsNode().boundsInRoot
        val safePt = Offset(stageBounds.width - 24f, 140f)
        compose.onNodeWithTag("board-stage").performTouchInput {
            click(safePt)
        }
        compose.waitForIdle()
    }

    private fun selectItemOnce(itemId: String) {
        clearBoardSelection()
        val tag = "board-item-$itemId"
        waitTag(tag)
        compose.onNodeWithTag(tag).performClick()
        compose.waitForIdle()
    }

    private fun openActionsFor(itemId: String) {
        selectItemOnce(itemId)
        SystemClock.sleep(320)
        compose.onNodeWithTag("board-item-$itemId").performClick()
        waitTag("board-actions-bar")
    }

    private fun performCustomAction(tag: String, label: String) {
        val node = compose.onNodeWithTag(tag).fetchSemanticsNode()
        val act = node.config[SemanticsActions.CustomActions].first { it.label == label }
        compose.runOnUiThread { act.action() }
        compose.waitForIdle()
    }

    private fun boardItemCount(): Int =
        compose.onAllNodes(
            SemanticsMatcher("boardItemTag") {
                it.config.getOrElse(SemanticsProperties.TestTag) { "" }.startsWith("board-item-")
            }
        ).fetchSemanticsNodes().size

    private fun coordPost(coordUrl: String?, name: String, data: JSONObject = JSONObject()) {
        if (coordUrl.isNullOrBlank()) return
        val conn = (URL("${coordUrl.trimEnd('/')}/event").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Connection", "close")
            connectTimeout = 5000
            readTimeout = 10000
        }
        val payload = JSONObject().apply {
            put("name", name)
            put("data", data)
        }
        conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        conn.disconnect()
        assertTrue("coordPost($name) failed with HTTP $code", code in 200..299)
    }

    private fun coordWait(coordUrl: String?, name: String, timeoutMs: Long = 120000): JSONObject? {
        if (coordUrl.isNullOrBlank()) return null
        val url = URL("${coordUrl.trimEnd('/')}/wait?name=$name&timeoutMs=$timeoutMs")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("Connection", "close")
            connectTimeout = 5000
            readTimeout = (timeoutMs + 5000).toInt()
        }
        val code = conn.responseCode
        val body = (if (code in 200..299) conn.inputStream else conn.errorStream).bufferedReader().use { it.readText() }
        conn.disconnect()
        assertTrue("coordWait($name) failed ($code): $body", code in 200..299)
        return JSONObject(body)
    }

    @Test
    fun boardMediaFullWorkflowAndBidirectionalInterop() {
        val args = InstrumentationRegistry.getArguments()
        val identifier = args.getString("identifier")
        val password = args.getString("password")
        val trip = args.getString("tripName")
        val coordUrl = args.getString("coordUrl")
        val seedPhotoId = args.getString("seedPhotoId")
        val seedGalleryId = args.getString("seedGalleryId")

        assumeTrue(
            "Pass fixture identifier, password and tripName",
            !identifier.isNullOrBlank() && !password.isNullOrBlank() && !trip.isNullOrBlank(),
        )

        loginAndOpenBoard(identifier!!, password!!, trip!!)
        compose.onNodeWithTag("board-zoom-fit").performClick()
        compose.waitForIdle()

        waitTag("board-item-${seedPhotoId!!}")
        waitTag("board-item-${seedGalleryId!!}")

        // Verify failed upload placeholder displays reason & remove button works
        BoardMediaTestHooks.pickHandler = { _, _ ->
            listOf(BoardPickedImage("not-a-valid-image".toByteArray(), "image/jpeg", "bad.jpg"))
        }
        compose.onNodeWithTag("board-tool-upload").performClick()
        waitTag("board-upload-placeholder-failed")
        waitText("无法读取", substring = true)
        compose.onNodeWithTag("board-upload-remove").performClick()
        waitTagGone("board-upload-placeholder-failed")

        if (!coordUrl.isNullOrBlank()) {
            clearBoardSelection()
            coordWait(coordUrl, "web_ready_for_a2w")
            coordPost(coordUrl, "android_ready_for_a2w")

            // A->W #1: Upload transparent PNG + multi-frame animated GIF via toolbar Upload
            coordWait(coordUrl, "go_a2w_1")
            val countBefore1 = boardItemCount()
            BoardMediaTestHooks.pickHandler = { mode, _ ->
                if (mode == "image") listOf(makeTransparentPng(), makeAnimatedGif()) else null
            }
            coordPost(coordUrl, "a2w_1_commit")
            compose.onNodeWithTag("board-tool-upload").performClick()
            compose.waitUntil(20000) { boardItemCount() >= countBefore1 + 2 }
            coordPost(coordUrl, "a2w_1_done")

            // A->W #2: Switch seedPhoto frameStyle -> polaroid
            coordWait(coordUrl, "go_a2w_2")
            compose.onNodeWithTag("board-zoom-fit").performClick()
            compose.waitForIdle()
            openActionsFor(seedPhotoId)
            compose.onNodeWithTag("board-action-style").performClick()
            waitTag("board-frame-polaroid")
            coordPost(coordUrl, "a2w_2_commit")
            compose.onNodeWithTag("board-frame-polaroid").performClick()
            compose.waitUntil(10000) {
                val sd =
                    compose.onNodeWithTag("board-item-$seedPhotoId")
                        .fetchSemanticsNode()
                        .config
                        .getOrElse(SemanticsProperties.StateDescription) { "" }
                sd.contains("polaroid")
            }
            coordPost(coordUrl, "a2w_2_done")

            // A->W #3: Create gallery via Sticker panel -> crop editor zoom+apply -> card frame -> side handle ratio snap
            coordWait(coordUrl, "go_a2w_3")
            val galNodesBefore =
                compose.onAllNodes(
                    SemanticsMatcher("galleryNode") {
                        it.config.getOrElse(SemanticsProperties.TestTag) { "" }.startsWith("board-item-") &&
                            it.config.getOrElse(SemanticsProperties.StateDescription) { "" }.startsWith("图库:")
                    }
                ).fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag] }.toSet()

            BoardMediaTestHooks.pickHandler = { mode, _ ->
                if (mode == "gallery") listOf(makeTransparentPng(320, 240, 0xFF3E8E7E.toInt()), makeAnimatedGif()) else null
            }
            compose.onNodeWithTag("board-tool-sticker").performClick()
            waitTag("board-sticker-sheet")
            waitTag("board-add-gallery")
            compose.onNodeWithTag("board-add-gallery").performScrollTo().performClick()
            waitTagGone("board-sticker-sheet")

            compose.waitUntil(20000) {
                compose.onAllNodes(
                    SemanticsMatcher("newGallery") {
                        val t = it.config.getOrElse(SemanticsProperties.TestTag) { "" }
                        t.startsWith("board-item-") &&
                            t !in galNodesBefore &&
                            it.config.getOrElse(SemanticsProperties.StateDescription) { "" }.startsWith("图库:")
                    }
                ).fetchSemanticsNodes().isNotEmpty()
            }
            val newGalleryTag =
                compose.onAllNodes(
                    SemanticsMatcher("newGallery") {
                        val t = it.config.getOrElse(SemanticsProperties.TestTag) { "" }
                        t.startsWith("board-item-") &&
                            t !in galNodesBefore &&
                            it.config.getOrElse(SemanticsProperties.StateDescription) { "" }.startsWith("图库:")
                    }
                ).fetchSemanticsNodes().first().config[SemanticsProperties.TestTag]
            val newGalleryId = newGalleryTag.removePrefix("board-item-")

            // Open gallery crop editor (`调整显示`), zoom in, capture editor screenshot, close
            openActionsFor(newGalleryId)
            compose.onNodeWithTag("board-action-gallery-crop").performClick()
            waitTag("board-edit-gallery-dialog")
            compose.onNodeWithTag("board-gallery-crop-zoom-in").performClick()
            waitText("120%", substring = false)
            compose.waitForIdle()
            SystemClock.sleep(250)
            capture("android-gallery-editor")
            compose.onNodeWithTag("board-gallery-edit-done").performClick()
            waitTagGone("board-edit-gallery-dialog")

            // Frame style -> card
            openActionsFor(newGalleryId)
            compose.onNodeWithTag("board-action-style").performClick()
            waitTag("board-frame-card")
            compose.onNodeWithTag("board-frame-card").performClick()
            compose.waitUntil(10000) {
                compose.onNodeWithTag(newGalleryTag)
                    .fetchSemanticsNode()
                    .config
                    .getOrElse(SemanticsProperties.StateDescription) { "" }
                    .contains("card")
            }

            // Drag east handle `board-handle-side-e` -> snaps ratio
            selectItemOnce(newGalleryId)
            waitTag("board-handle-side-e")
            coordPost(coordUrl, "a2w_3_commit")
            compose.onNodeWithTag("board-handle-side-e").performTouchInput {
                down(center)
                moveBy(Offset(180f, 0f), delayMillis = 80)
                moveBy(Offset(140f, 0f), delayMillis = 80)
                up()
            }
            compose.waitUntil(10000) {
                !compose.onNodeWithTag(newGalleryTag)
                    .fetchSemanticsNode()
                    .config
                    .getOrElse(SemanticsProperties.StateDescription) { "" }
                    .contains("4:3")
            }
            coordPost(coordUrl, "a2w_3_done")

            // A->W #4: Save seedPhoto to stickers (and verify duplicate guard), upload sticker, place on board
            coordWait(coordUrl, "go_a2w_4")
            openActionsFor(seedPhotoId)
            compose.onNodeWithTag("board-action-save-sticker").performClick()
            waitText("已收藏到我的表情", substring = true)
            SystemClock.sleep(250)
            compose.onNodeWithTag("board-action-save-sticker").performClick()
            waitText("已经在我的表情里了", substring = true)

            compose.onNodeWithTag("board-tool-sticker").performClick()
            waitTag("board-sticker-sheet")
            compose.onNodeWithTag("board-panel-tab-emoji").performClick()
            waitTag("board-my-stickers")
            waitTag("board-sticker-add")
            val stickersBefore =
                compose.onAllNodes(
                    SemanticsMatcher("mySticker") {
                        it.config.getOrElse(SemanticsProperties.TestTag) { "" }.startsWith("board-my-sticker-")
                    }
                ).fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag] }.toSet()
            BoardMediaTestHooks.pickHandler = { mode, _ ->
                if (mode == "sticker") listOf(makeTransparentPng(160, 160, 0xEE5C6BC0.toInt(), 0xFFFFFFFF.toInt())) else null
            }
            compose.onNodeWithTag("board-sticker-add").performClick()
            compose.waitUntil(15000) {
                compose.onAllNodes(
                    SemanticsMatcher("myStickerNew") {
                        val t = it.config.getOrElse(SemanticsProperties.TestTag) { "" }
                        t.startsWith("board-my-sticker-") && t !in stickersBefore
                    }
                ).fetchSemanticsNodes().isNotEmpty()
            }
            val uploadedStickerTag =
                compose.onAllNodes(
                    SemanticsMatcher("myStickerNew") {
                        val t = it.config.getOrElse(SemanticsProperties.TestTag) { "" }
                        t.startsWith("board-my-sticker-") && t !in stickersBefore
                    }
                ).fetchSemanticsNodes().first().config[SemanticsProperties.TestTag]
            compose.waitForIdle()
            SystemClock.sleep(300)
            capture("android-my-stickers")

            coordPost(coordUrl, "a2w_4_commit")
            compose.onNodeWithTag(uploadedStickerTag).performClick()
            waitTagGone("board-sticker-sheet")
            compose.waitUntil(15000) {
                compose.onAllNodes(
                    SemanticsMatcher("stickerItem") {
                        it.config.getOrElse(SemanticsProperties.StateDescription) { "" } == "相框:sticker"
                    }
                ).fetchSemanticsNodes().isNotEmpty()
            }
            coordPost(coordUrl, "a2w_4_done")

            // Prepare for W->A (stay on board)
            clearBoardSelection()
            compose.onNodeWithTag("board-zoom-fit").performClick()
            compose.waitForIdle()
            coordPost(coordUrl, "android_ready_for_w2a")

            // W->A #1: Web uploads an image
            val w1 = coordWait(coordUrl, "w2a_1_saved")!!
            val exp1 = w1.getJSONObject("data").getInt("expectedMinCount")
            compose.waitUntil(15000) { boardItemCount() >= exp1 }
            coordPost(coordUrl, "w2a_1_seen")

            // W->A #2: Web changes seedPhoto frame -> tape
            coordWait(coordUrl, "w2a_2_saved")!!
            compose.waitUntil(15000) {
                compose.onNodeWithTag("board-item-$seedPhotoId")
                    .fetchSemanticsNode()
                    .config
                    .getOrElse(SemanticsProperties.StateDescription) { "" }
                    .contains("tape")
            }
            coordPost(coordUrl, "w2a_2_seen")

            // W->A #3: Web places personal sticker onto board
            val w3 = coordWait(coordUrl, "w2a_3_saved")!!
            val exp3 = w3.getJSONObject("data").getInt("expectedMinCount")
            compose.waitUntil(15000) { boardItemCount() >= exp3 }
            coordPost(coordUrl, "w2a_3_seen")

            // W->A #4: Web appends a 2nd image to seedGallery -> next arrow appears
            coordWait(coordUrl, "w2a_4_saved")!!
            waitTag("board-gallery-next-$seedGalleryId", timeoutMillis = 15000)
            coordPost(coordUrl, "w2a_4_seen")
        }

        // Same-viewport Light & Dark screenshots with all panels closed
        clearBoardSelection()
        if (compose.onAllNodesWithTag("board-toast-banner").fetchSemanticsNodes().isNotEmpty()) {
            SystemClock.sleep(5200)
        }
        coordPost(coordUrl, "android_ready_for_screenshots")

        setTheme("浅色")
        clearBoardSelection()
        compose.onNodeWithTag("board-zoom-fit").performClick()
        compose.waitForIdle()
        SystemClock.sleep(900)
        capture("android-board-light")

        setTheme("深色")
        clearBoardSelection()
        compose.onNodeWithTag("board-zoom-fit").performClick()
        compose.waitForIdle()
        SystemClock.sleep(900)
        capture("android-board-dark")

        setTheme("浅色")
        coordPost(coordUrl, "android_done")
    }

    @Test
    fun talkbackMediaWorkflowWithoutDragging() {
        val args = InstrumentationRegistry.getArguments()
        val identifier = args.getString("identifier")
        val password = args.getString("password")
        val trip = args.getString("tripName")
        val seedPhotoId = args.getString("seedPhotoId")
        val seedGalleryId = args.getString("seedGalleryId")

        assumeTrue(
            "Pass fixture identifier, password and tripName",
            !identifier.isNullOrBlank() && !password.isNullOrBlank() && !trip.isNullOrBlank(),
        )

        loginAndOpenBoard(identifier!!, password!!, trip!!)
        compose.onNodeWithTag("board-zoom-fit").performClick()
        compose.waitForIdle()

        // 1. Upload via toolbar button without dragging
        val countBefore = boardItemCount()
        BoardMediaTestHooks.pickHandler = { mode, _ ->
            if (mode == "image") listOf(makeTransparentPng(200, 150)) else null
        }
        compose.onNodeWithContentDescription("上传图片").performClick()
        compose.waitUntil(15000) { boardItemCount() >= countBefore + 1 }

        // 2. Use custom a11y actions on seedPhoto (`外观与样式` -> choose `stamp`)
        if (!seedPhotoId.isNullOrBlank()) {
            performCustomAction("board-item-$seedPhotoId", "外观与样式")
            waitTag("board-frame-stamp")
            compose.onNodeWithTag("board-frame-stamp").performClick()
            compose.waitUntil(10000) {
                compose.onNodeWithTag("board-item-$seedPhotoId")
                    .fetchSemanticsNode()
                    .config
                    .getOrElse(SemanticsProperties.StateDescription) { "" }
                    .contains("stamp")
            }
            performCustomAction("board-item-$seedPhotoId", "收藏到我的表情")
        }

        // 3. Use custom a11y actions on seedGallery without dragging (`切换比例` & `调整显示`)
        if (!seedGalleryId.isNullOrBlank()) {
            val tag = "board-item-$seedGalleryId"
            val beforeState =
                compose.onNodeWithTag(tag).fetchSemanticsNode().config.getOrElse(SemanticsProperties.StateDescription) { "" }
            val nextActionLabel =
                compose.onNodeWithTag(tag)
                    .fetchSemanticsNode()
                    .config[SemanticsActions.CustomActions]
                    .first { it.label.startsWith("切换比例为") }
                    .label
            performCustomAction(tag, nextActionLabel)
            compose.waitUntil(10000) {
                compose.onNodeWithTag(tag).fetchSemanticsNode().config.getOrElse(SemanticsProperties.StateDescription) { "" } != beforeState
            }

            performCustomAction(tag, "调整显示")
            waitTag("board-edit-gallery-dialog")
            compose.onNodeWithTag("board-gallery-crop-zoom-in").performClick()
            compose.onNodeWithTag("board-gallery-crop-reset").performClick()
            compose.onNodeWithTag("board-gallery-edit-done").performClick()
            waitTagGone("board-edit-gallery-dialog")
        }

        // 4. Open Sticker -> Emoji -> My Stickers manage mode & remove 1 sticker without dragging
        compose.onNodeWithContentDescription("贴纸").performClick()
        waitTag("board-sticker-sheet")
        compose.onNodeWithTag("board-panel-tab-emoji").performClick()
        waitTag("board-stickers-manage")
        val beforeStickers =
            compose.onAllNodes(
                SemanticsMatcher("mySticker") {
                    it.config.getOrElse(SemanticsProperties.TestTag) { "" }.startsWith("board-my-sticker-")
                }
            ).fetchSemanticsNodes().size
        assertTrue(beforeStickers >= 1)
        compose.onNodeWithTag("board-stickers-manage").performClick()
        val firstRemoveTag =
            compose.onAllNodes(
                SemanticsMatcher("myStickerRm") {
                    it.config.getOrElse(SemanticsProperties.TestTag) { "" }.startsWith("board-my-sticker-remove-")
                }
            ).fetchSemanticsNodes().first().config[SemanticsProperties.TestTag]
        compose.onNodeWithTag(firstRemoveTag).performClick()
        compose.waitUntil(10000) {
            compose.onAllNodes(
                SemanticsMatcher("myStickerAfter") {
                    it.config.getOrElse(SemanticsProperties.TestTag) { "" }.startsWith("board-my-sticker-")
                }
            ).fetchSemanticsNodes().size == beforeStickers - 1
        }
        compose.onNodeWithTag("board-stickers-manage").performClick()
        compose.onNodeWithContentDescription("关闭").performClick()
        waitTagGone("board-sticker-sheet")
    }
}
