package wang.jscloud.journey

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.StickyNote2
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File
import java.util.UUID
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

fun boardWorldDensity(density: Float): Density = Density(density = density, fontScale = 1f)

private data class BoardToastBanner(
    val id: Long,
    val message: String,
    val undoIds: List<String> = emptyList(),
)

private data class BoardExportResultState(
    val file: File,
    val fileName: String,
    val width: Int,
    val height: Int,
)

private sealed class HandleGesture {
    data class SingleResize(
        val item: JSONObject,
        val anchor: String,
        val frame0: BoardFrame,
        val bbox0: BoardSize,
    ) : HandleGesture()

    data class SingleSide(
        val item: JSONObject,
        val side: String,
        val frame0: BoardFrame,
        var ratio: String? = null,
    ) : HandleGesture()

    data class WidgetReshape(
        val item: JSONObject,
        val edge: String,
        val axis: String,
        val kind: String,
        var sizeCode: String,
        val wk: Double,
        val frame0: BoardFrame,
    ) : HandleGesture()

    data class SingleRotate(
        val item: JSONObject,
        val frame0: BoardFrame,
        val center: BoardPoint,
        val baseAngle: Double,
        var startAngle: Double? = null,
    ) : HandleGesture()

    data class GroupResize(
        val itemsById: Map<String, JSONObject>,
        val frames0: Map<String, BoardFrame>,
        val box0: BoardRect,
        val anchor: String,
    ) : HandleGesture()

    data class GroupRotate(
        val frames0: Map<String, BoardFrame>,
        val center: BoardPoint,
        var startAngle: Double? = null,
    ) : HandleGesture()
}

@Composable
fun BoardScreen(store: JourneyStore) {
    val tripId = store.tripId ?: return
    val boards = store.boards()
    val deletedBoardsList = store.deletedBoards()
    val resolvedBoardId = resolveBoardId(store.snapshot, store.selectedBoardId)
    val activeBoard = boards.find { it.s("id") == resolvedBoardId } ?: boards.firstOrNull()
    val boardId = activeBoard?.s("id")?.ifBlank { null } ?: resolvedBoardId
    val boardPayload = activeBoard?.o("payload")
    val boardTitle = boardPayload?.s("title")?.ifBlank { null } ?: DEFAULT_BOARD_TITLE
    val tripName = store.snapshot?.o("trip")?.s("name")

    LaunchedEffect(boardId) {
        store.selectBoard(boardId)
    }

    val context = LocalContext.current
    val palette = LocalJourneyPalette.current
    val designColors = boardDesignColors(store, palette.dark)
    val density = LocalDensity.current.density
    val scope = rememberCoroutineScope()

    val savedView = remember(tripId, boardId) { store.boardViewport(boardId) }
    var view by remember(tripId, boardId) { mutableStateOf(savedView ?: BoardViewport()) }
    var initializedView by remember(tripId, boardId) { mutableStateOf(savedView != null) }
    var stageSize by remember { mutableStateOf(BoardSize(0.0, 0.0)) }
    var stageCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var manualPlayGifs by remember(tripId, boardId) { mutableStateOf<Set<String>>(emptySet()) }

    // B3 editing & interaction state
    var tool by remember(tripId, boardId) { mutableStateOf(BoardTool.SELECT) }
    var penColor by remember(tripId, boardId) { mutableStateOf("default") }
    var penSize by remember(tripId, boardId) { mutableIntStateOf(4) }
    var hlColor by remember(tripId, boardId) { mutableStateOf("yellow") }
    var draftStroke by remember(tripId, boardId) { mutableStateOf<BoardDraftStroke?>(null) }
    var eraserRing by remember(tripId, boardId) { mutableStateOf<BoardEraserRingState?>(null) }
    var a11yStrokeSeq by remember(tripId, boardId) { mutableIntStateOf(0) }
    var selectedIds by remember(tripId, boardId) { mutableStateOf<Set<String>>(emptySet()) }
    var actionsOpen by remember(tripId, boardId) { mutableStateOf(false) }
    var actionsPop by remember(tripId, boardId) { mutableStateOf<String?>(null) }
    var editingId by remember(tripId, boardId) { mutableStateOf<String?>(null) }
    var contextMenu by remember(tripId, boardId) { mutableStateOf<BoardContextMenuState?>(null) }
    var panelOpen by remember(tripId, boardId) { mutableStateOf(false) }
    var deletionsOpen by remember(tripId, boardId) { mutableStateOf(false) }
    var switcherOpen by remember(tripId) { mutableStateOf(false) }
    var switcherRenamingBoardId by remember(tripId) { mutableStateOf<String?>(null) }
    var moreMenuOpen by remember(tripId, boardId) { mutableStateOf(false) }
    var exportPlan by remember(tripId, boardId) { mutableStateOf<BoardExportPlan?>(null) }
    var exportProgress by remember(tripId, boardId) { mutableStateOf<Pair<Float, String>?>(null) }
    var exportResult by remember(tripId, boardId) { mutableStateOf<BoardExportResultState?>(null) }
    var exportJob by remember(tripId, boardId) { mutableStateOf<Job?>(null) }
    val exportGraphicsLayer = rememberGraphicsLayer()
    var snapOn by remember(context) { mutableStateOf(BoardLocalPrefs.isSnapEnabled(context)) }
    var recentEmoji by remember(context) { mutableStateOf(BoardLocalPrefs.loadRecentEmoji(context)) }

    var liveFrames by remember(tripId, boardId) { mutableStateOf<Map<String, BoardFrame>>(emptyMap()) }
    var liveSizes by remember(tripId, boardId) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var liveRatios by remember(tripId, boardId) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var liveGuides by remember(tripId, boardId) { mutableStateOf<List<SnapGuide>>(emptyList()) }
    var liveAngleLabel by remember(tripId, boardId) { mutableStateOf<String?>(null) }
    var liveGroupAngleLabel by remember(tripId, boardId) { mutableStateOf<String?>(null) }
    var gestureActive by remember(tripId, boardId) { mutableStateOf(false) }
    var handleGesture by remember(tripId, boardId) { mutableStateOf<HandleGesture?>(null) }
    var marqueeRect by remember(tripId, boardId) { mutableStateOf<BoardRect?>(null) }
    var measuredTextSizes by remember(tripId, boardId) { mutableStateOf<Map<String, BoardSize>>(emptyMap()) }
    var galleryIndices by remember(tripId, boardId) { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var uploads by remember(tripId, boardId) { mutableStateOf<List<BoardUploadPlaceholder>>(emptyList()) }
    var stickerUploadingCount by remember(tripId, boardId) { mutableIntStateOf(0) }
    var showImageSourceSheet by remember(tripId, boardId) { mutableStateOf(false) }
    var pendingUploadAt by remember(tripId, boardId) { mutableStateOf<BoardPoint?>(null) }
    var pendingGalleryTargetId by remember(tripId, boardId) { mutableStateOf<String?>(null) }
    var pendingGalleryAt by remember(tripId, boardId) { mutableStateOf<BoardPoint?>(null) }
    var pendingCameraFile by remember(tripId, boardId) { mutableStateOf<File?>(null) }
    var toast by remember(tripId, boardId) { mutableStateOf<BoardToastBanner?>(null) }
    var toastSeq by remember { mutableLongStateOf(0L) }
    var schedulePlaceDialogItem by remember(tripId, boardId) { mutableStateOf<JSONObject?>(null) }

    var lastTapItemId by remember(tripId, boardId) { mutableStateOf<String?>(null) }
    var lastTapAtMs by remember(tripId, boardId) { mutableLongStateOf(0L) }
    var menuJob by remember(tripId, boardId) { mutableStateOf<Job?>(null) }

    val history = remember(tripId, boardId) { BoardHistoryStack() }
    var historyVersion by remember(tripId, boardId) { mutableIntStateOf(0) }

    val presenceController =
        remember(store, scope) {
            BoardPresenceController(
                api = store.api,
                events = store.events,
                deviceIdProvider = { store.presenceDeviceId() },
                isForeground = { store.isForeground },
                isLoading = { store.boardSync.loading },
                scope = scope,
            )
        }
    val peerPresences = presenceController.peerPresences
    val remoteLive = presenceController.remoteLive
    val peerSelections = presenceController.peerSelections

    val latestView by rememberUpdatedState(view)
    val latestInitializedView by rememberUpdatedState(initializedView)
    val latestTripId by rememberUpdatedState(tripId)
    val latestBoardId by rememberUpdatedState(boardId)

    LaunchedEffect(tripId, store.snapshot != null, boards.isEmpty()) {
        if (store.snapshot != null && boards.isEmpty()) {
            store.ensureDefaultBoard()
        }
    }

    LaunchedEffect(tripId, boardId) {
        store.launch { store.openBoard(boardId) }
    }

    DisposableEffect(tripId, boardId) {
        presenceController.attach(tripId, boardId, store.cachedPresencesForBoard(boardId))
        store.boardPeers = presenceController.boardPeers
        onDispose {
            presenceController.detach(sendLeave = true)
            store.boardPeers = emptyMap()
            menuJob?.cancel()
            history.clear()
            historyVersion += 1
            if (latestInitializedView) {
                store.saveBoardViewport(latestBoardId, latestView, targetTripId = latestTripId)
            }
            store.boardSync.resetActiveBoard()
        }
    }

    LaunchedEffect(peerPresences) {
        store.boardPeers = presenceController.boardPeers
    }

    LaunchedEffect(tripId, boardId, store.boardSync.loading) {
        if (!store.boardSync.loading) {
            presenceController.sendPresence(PresenceUpdate(), immediate = true)
        }
    }

    LaunchedEffect(toast?.id) {
        val id = toast?.id ?: return@LaunchedEffect
        delay(5000)
        if (toast?.id == id) toast = null
    }

    val allActiveItems = store.boardSync.activeItems
    val loading = store.boardSync.loading
    val itemsById = remember(store.boardSync.items) { store.boardSync.items.associateBy { it.s("id") } }
    val latestActiveItems by rememberUpdatedState(allActiveItems)
    val latestItemsById by rememberUpdatedState(itemsById)
    val latestMeasuredTextSizes by rememberUpdatedState(measuredTextSizes)

    // Prune stale selection IDs if items were deleted remotely
    LaunchedEffect(allActiveItems) {
        val activeIds = allActiveItems.mapTo(HashSet()) { it.s("id") }
        val filtered = selectedIds.filterTo(LinkedHashSet()) { it in activeIds }
        if (filtered.size != selectedIds.size) {
            selectedIds = filtered
            if (filtered.isEmpty()) {
                actionsOpen = false
                actionsPop = null
            }
        }
        if (editingId != null && editingId !in activeIds) {
            editingId = null
        }
    }

    LaunchedEffect(loading, allActiveItems, stageSize, boardId) {
        if (!initializedView && !loading && stageSize.w > 0.0 && stageSize.h > 0.0) {
            initializedView = true
            if (allActiveItems.isNotEmpty()) {
                view = center(allActiveItems, stageSize, maxK = DEFAULT_ZOOM)
            }
        }
    }

    LaunchedEffect(view, boardId, initializedView) {
        if (!initializedView) return@LaunchedEffect
        delay(500)
        store.saveBoardViewport(boardId, view)
    }

    fun showToast(message: String, undoIds: List<String> = emptyList()) {
        toastSeq += 1L
        toast = BoardToastBanner(id = toastSeq, message = message, undoIds = undoIds)
    }

    LaunchedEffect(store.boardNotice) {
        val msg = store.boardNotice ?: return@LaunchedEffect
        store.boardNotice = null
        showToast(msg)
    }

    fun startBoardExport() {
        if (exportJob != null) return
        val itemsToExport = latestActiveItems
        if (itemsToExport.isEmpty()) {
            showToast("白板上还没有内容可以导出")
            return
        }
        val plan = computeBoardExportPlan(itemsToExport, latestMeasuredTextSizes)
        if (plan == null) {
            showToast("白板上还没有内容可以导出")
            return
        }
        selectedIds = emptySet()
        editingId = null
        contextMenu = null
        actionsOpen = false
        actionsPop = null
        panelOpen = false
        switcherOpen = false
        exportPlan = plan
        exportProgress = 0.08f to "正在载入图片"
        val fileName = exportFileName(tripName, boardTitle)
        exportJob =
            scope.launch {
                try {
                    withFrameNanos { }
                    withFrameNanos { }
                    if (!isActive) throw CancellationException()
                    exportProgress = 0.45f to "正在绘制"
                    delay(180)
                    withFrameNanos { }
                    if (!isActive) throw CancellationException()
                    val imageBitmap = exportGraphicsLayer.toImageBitmap()
                    val androidBitmap = imageBitmap.asAndroidBitmap()
                    exportProgress = 0.85f to "正在生成 PNG"
                    val outFile = createExportCacheFile(context, fileName)
                    withContext(Dispatchers.IO) {
                        writePngBitmapToFile(androidBitmap, outFile)
                    }
                    if (!isActive) throw CancellationException()
                    BoardExportTestHooks.lastExportFile = outFile
                    BoardExportTestHooks.lastExportWidth = plan.pixelW
                    BoardExportTestHooks.lastExportHeight = plan.pixelH
                    exportPlan = null
                    exportProgress = null
                    exportResult = BoardExportResultState(outFile, fileName, plan.pixelW, plan.pixelH)
                } catch (_: CancellationException) {
                    exportPlan = null
                    exportProgress = null
                    showToast("已取消导出")
                } catch (err: Exception) {
                    exportPlan = null
                    exportProgress = null
                    showToast(err.message ?: "导出失败，请稍后重试")
                } finally {
                    exportJob = null
                }
            }
    }

    fun applyPatches(changes: List<Pair<String, JSONObject>>, record: Boolean = true) {
        if (changes.isEmpty()) return
        val historyEntries = mutableListOf<BoardPatchHistoryChange>()
        val curById = latestItemsById
        for ((id, patch) in changes) {
            val target = curById[id]
            if (record && target != null) {
                historyEntries.add(recordPatchBefore(target, patch))
            }
        }
        if (record && historyEntries.isNotEmpty()) {
            history.push(BoardHistoryEntry.Patch(historyEntries))
            historyVersion += 1
        }
        store.launch {
            for ((id, patch) in changes) {
                runCatching { store.boardSync.patchBoardItem(id, patch) }
            }
        }
    }

    fun deleteItems(ids: Collection<String>, showDeleteToast: Boolean = true, record: Boolean = true) {
        val list =
            ids.distinct().filter { id ->
                val it = itemsById[id]
                it != null && it.s("state") != "deleted"
            }
        if (list.isEmpty()) return
        if (record) {
            history.push(BoardHistoryEntry.Delete(list))
            historyVersion += 1
        }
        selectedIds = emptySet()
        actionsOpen = false
        actionsPop = null
        if (editingId in list) editingId = null
        store.launch {
            for (id in list) {
                runCatching { store.boardSync.deleteBoardItem(id) }
            }
        }
        if (showDeleteToast) {
            val msg = if (list.size > 1) "已删除 ${list.size} 个对象" else "已删除"
            showToast(msg, undoIds = list)
        }
    }

    fun restoreItems(ids: Collection<String>) {
        val list = ids.distinct()
        if (list.isEmpty()) return
        store.launch {
            for (id in list) {
                runCatching { store.boardSync.restoreBoardItem(id) }
            }
        }
    }

    fun runHistory(entry: BoardHistoryEntry, undoDirection: Boolean) {
        when (entry) {
            is BoardHistoryEntry.Patch -> {
                store.launch {
                    for (c in entry.changes) {
                        val patch = if (undoDirection) c.before else c.after
                        runCatching {
                            store.boardSync.patchBoardItem(c.id, patch, replaceStyle = undoDirection)
                        }
                    }
                }
            }
            is BoardHistoryEntry.Add -> {
                val remove = undoDirection
                store.launch {
                    for (id in entry.ids) {
                        runCatching {
                            if (remove) store.boardSync.deleteBoardItem(id)
                            else store.boardSync.restoreBoardItem(id)
                        }
                    }
                }
            }
            is BoardHistoryEntry.Delete -> {
                val remove = !undoDirection
                store.launch {
                    for (id in entry.ids) {
                        runCatching {
                            if (remove) store.boardSync.deleteBoardItem(id)
                            else store.boardSync.restoreBoardItem(id)
                        }
                    }
                }
            }
        }
    }

    fun performUndo() {
        val entry = history.undo() ?: return
        historyVersion += 1
        menuJob?.cancel()
        selectedIds = emptySet()
        actionsOpen = false
        actionsPop = null
        editingId = null
        runHistory(entry, undoDirection = true)
    }

    fun performRedo() {
        val entry = history.redo() ?: return
        historyVersion += 1
        menuJob?.cancel()
        selectedIds = emptySet()
        actionsOpen = false
        actionsPop = null
        editingId = null
        runHistory(entry, undoDirection = false)
    }

    fun openWidgetTarget(item: JSONObject) {
        val content = itemContentObj(item)
        val kind = content.s("kind")
        menuJob?.cancel()
        actionsOpen = false
        actionsPop = null
        when (kind) {
            "activity" -> {
                val actId = content.s("activityId")
                val act = store.objects("activity").find { it.s("id") == actId && it.s("state") == "active" }
                if (act != null) {
                    val dId = act.o("payload").s("dayId")
                    if (dId.isNotEmpty()) store.selectedDay = dId
                    store.highlightedActivity = actId
                }
                store.page = "行程"
            }
            "day", "route" -> {
                val dayId = content.s("dayId")
                val day = store.objects("day").find { it.s("id") == dayId && it.s("state") == "active" }
                if (day != null) store.selectedDay = dayId
                store.page = "行程"
            }
            "place" -> {
                val favId = content.s("favoriteId")
                if (favId.isNotEmpty()) store.focusedFavoriteId = favId
                store.page = "地图"
            }
            "places" -> {
                store.page = "地图"
            }
            "expense" -> {
                store.page = "费用"
            }
        }
    }

    fun schedulePlaceToDay(item: JSONObject, dayId: String) {
        val snap = store.snapshot ?: return
        val actId = java.util.UUID.randomUUID().toString()
        val patch = buildPlaceScheduleActivityPatch(snap, item, dayId)
        val itemId = item.s("id")
        schedulePlaceDialogItem = null
        actionsOpen = false
        actionsPop = null
        store.launch {
            try {
                store.mutate("create", objectId = actId, objectType = "activity", patch = patch)
            } catch (err: Exception) {
                showToast(err.message ?: "加入行程失败，请稍后重试")
                return@launch
            }
            try {
                store.boardSync.patchBoardItem(itemId, obj("linkedActivityId" to actId))
            } catch (err: Exception) {
                showToast(err.message ?: "已加入行程，但关联状态更新失败")
            }
        }
    }

    fun startImageUpload(
        picked: BoardPickedImage,
        placeholder: BoardUploadPlaceholder? = null,
        at: BoardPoint? = null,
    ) {
        val id = placeholder?.id ?: UUID.randomUUID().toString()
        val frame =
            placeholder?.frame
                ?: spawnAt(240.0, 180.0, at, stageSize, BoardInsets(), view, latestActiveItems).let {
                    BoardFrame(it.x, it.y, 240.0, 180.0)
                }
        uploads =
            uploads.filterNot { it.id == id } +
                BoardUploadPlaceholder(
                    id = id,
                    frame = frame,
                    status = "uploading",
                    message = "正在上传…",
                    retrySource = picked,
                )
        scope.launch(Dispatchers.IO) {
            try {
                val res = uploadBoardAsset(store.api, tripId, picked, keepAlpha = true)
                withContext(Dispatchers.Main) {
                    if (res.converted) showToast("动图超过 5MB，已转成静态图片")
                    uploads = uploads.filterNot { it.id == id }
                }
                store.launch {
                    val spec = buildImageItemSpec(res, frame, store.boardSync.activeItems)
                    val created = store.boardSync.addBoardItem(spec)
                    val newId = created.s("id")
                    withContext(Dispatchers.Main) {
                        history.push(BoardHistoryEntry.Add(listOf(newId)))
                        historyVersion += 1
                        selectedIds = setOf(newId)
                    }
                }
            } catch (err: Exception) {
                withContext(Dispatchers.Main) {
                    uploads =
                        uploads.map {
                            if (it.id == id) {
                                it.copy(
                                    status = "failed",
                                    message = err.message ?: "上传失败",
                                    retrySource = picked,
                                )
                            } else {
                                it
                            }
                        }
                }
            }
        }
    }

    fun onPickedImagesForBoard(picked: List<BoardPickedImage>, at: BoardPoint? = null) {
        val list = picked.take(BOARD_IMAGE_MAX_BATCH)
        if (list.isEmpty()) return
        val mid =
            at
                ?: if (stageSize.w > 0.0 && stageSize.h > 0.0) {
                    val a = visibleArea(stageSize, BoardInsets())
                    toWorld(BoardPoint(a.x + a.w / 2.0, a.y + a.h / 2.0), view)
                } else {
                    null
                }
        list.forEachIndexed { idx, img ->
            val itemAt =
                if (idx == 0 && at == null) null
                else mid?.let { BoardPoint(it.x + idx * 28.0, it.y + idx * 28.0) }
            startImageUpload(img, null, itemAt)
        }
    }

    fun onGalleryPicked(
        picked: List<BoardPickedImage>,
        targetItemId: String? = null,
        at: BoardPoint? = null,
    ) {
        val list = picked.take(BOARD_GALLERY_MAX_IMAGES)
        if (list.isEmpty()) return
        val placeholderId = if (targetItemId == null) UUID.randomUUID().toString() else null
        val placeholderFrame =
            if (placeholderId != null) {
                spawnAt(320.0, 320.0, at, stageSize, BoardInsets(), view, latestActiveItems).let {
                    BoardFrame(it.x, it.y, 320.0, 320.0)
                }
            } else {
                null
            }
        if (placeholderId != null && placeholderFrame != null) {
            uploads =
                uploads +
                    BoardUploadPlaceholder(
                        id = placeholderId,
                        frame = placeholderFrame,
                        status = "uploading",
                        message = "正在上传…",
                    )
        }
        scope.launch(Dispatchers.IO) {
            val uploaded = mutableListOf<UploadedBoardAsset>()
            var lastErr: Exception? = null
            for (img in list) {
                try {
                    uploaded.add(uploadBoardAsset(store.api, tripId, img, keepAlpha = true))
                } catch (err: Exception) {
                    lastErr = err
                }
            }
            withContext(Dispatchers.Main) {
                if (placeholderId != null) {
                    uploads = uploads.filterNot { it.id == placeholderId }
                }
                if (lastErr != null) {
                    val prefix = if (uploaded.isNotEmpty()) "部分" else ""
                    showToast("${prefix}图片上传失败：${lastErr?.message ?: ""}")
                }
            }
            if (uploaded.isEmpty()) return@launch
            if (targetItemId != null) {
                val target = latestItemsById[targetItemId] ?: return@launch
                val content = itemContentObj(target)
                val nextImages =
                    (content.a("images").rows() + uploaded.map(::buildGalleryImageEntry))
                        .take(BOARD_GALLERY_MAX_IMAGES)
                withContext(Dispatchers.Main) {
                    applyPatches(
                        listOf(
                            targetItemId to
                                obj("content" to content.copyJson().apply { put("images", JSONArray(nextImages)) })
                        )
                    )
                }
                return@launch
            }
            val pt = placeholderFrame ?: return@launch
            store.launch {
                val spec = buildGalleryItemSpec(uploaded, BoardPoint(pt.x, pt.y), store.boardSync.activeItems)
                val created = store.boardSync.addBoardItem(spec)
                val newId = created.s("id")
                withContext(Dispatchers.Main) {
                    history.push(BoardHistoryEntry.Add(listOf(newId)))
                    historyVersion += 1
                    selectedIds = setOf(newId)
                }
            }
        }
    }

    fun uploadCustomStickers(picked: List<BoardPickedImage>) {
        if (picked.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            for (img in picked) {
                withContext(Dispatchers.Main) { stickerUploadingCount += 1 }
                try {
                    val processed =
                        processImageBytes(
                            rawBytes = img.bytes,
                            declaredMime = img.mime,
                            fileName = img.fileName,
                            keepAlpha = true,
                            rawSizeBytes = img.reportedSizeBytes,
                        )
                    val stickerId = UUID.randomUUID().toString()
                    val sticker =
                        store.api.putBinary(
                            "/api/me/stickers/${JourneyApi.encode(stickerId)}?w=${processed.width}&h=${processed.height}",
                            processed.fullBytes,
                            processed.fullMime,
                        )
                    withContext(Dispatchers.Main) {
                        val sid = sticker.s("id")
                        store.updateLocalStickers(listOf(sticker) + store.accountStickers().filter { it.s("id") != sid })
                    }
                } catch (err: Exception) {
                    withContext(Dispatchers.Main) {
                        showToast(err.message ?: "表情上传失败")
                    }
                } finally {
                    withContext(Dispatchers.Main) { stickerUploadingCount = max(0, stickerUploadingCount - 1) }
                }
            }
        }
    }

    fun removeCustomSticker(id: String) {
        store.updateLocalStickers(store.accountStickers().filter { it.s("id") != id })
        scope.launch(Dispatchers.IO) {
            try {
                store.api.request("/api/me/stickers/${JourneyApi.encode(id)}", "DELETE")
            } catch (err: Exception) {
                withContext(Dispatchers.Main) { showToast(err.message ?: "删除表情失败") }
            }
        }
    }

    fun placeCustomSticker(sticker: JSONObject, at: BoardPoint? = null) {
        val tmpl = specTemplate(BoardCreateSpec.Sticker(sticker))
        val pt = spawnAt(tmpl.w, tmpl.h, at, stageSize, BoardInsets(), view, latestActiveItems)
        val uid = UUID.randomUUID().toString()
        uploads =
            uploads +
                BoardUploadPlaceholder(
                    id = uid,
                    frame = BoardFrame(pt.x, pt.y, tmpl.w, tmpl.h),
                    status = "uploading",
                    message = "正在上传…",
                )
        scope.launch(Dispatchers.IO) {
            try {
                val (bytes, fetchedMime) = store.api.getBytes("/api/me/stickers/${JourneyApi.encode(sticker.s("id"))}")
                val mime = sticker.s("mime").ifBlank { fetchedMime }.ifBlank { "image/png" }
                val ext = mime.substringAfter('/', "png")
                val picked = BoardPickedImage(bytes, mime, "sticker.$ext")
                val uploaded = uploadBoardAsset(store.api, tripId, picked, keepAlpha = true)
                store.launch {
                    val data = buildStickerItemData(uploaded, sticker, pt, store.boardSync.activeItems)
                    val created = store.boardSync.addBoardItem(data)
                    val newId = created.s("id")
                    withContext(Dispatchers.Main) {
                        history.push(BoardHistoryEntry.Add(listOf(newId)))
                        historyVersion += 1
                        selectedIds = setOf(newId)
                    }
                }
            } catch (err: Exception) {
                withContext(Dispatchers.Main) {
                    showToast(err.message ?: "表情贴到白板失败")
                }
            } finally {
                withContext(Dispatchers.Main) {
                    uploads = uploads.filterNot { it.id == uid }
                }
            }
        }
    }

    fun saveImageToStickers(item: JSONObject) {
        val c = itemContentObj(item)
        val assetId = c.s("assetId")
        if (c.s("type") != "image" || assetId.isEmpty()) return
        val itemTripId = item.s("tripId").ifBlank { tripId }
        val w = c.optInt("width", 200).coerceAtLeast(1)
        val h = c.optInt("height", 200).coerceAtLeast(1)
        scope.launch(Dispatchers.IO) {
            try {
                val sticker =
                    store.api.request(
                        "/api/trips/${JourneyApi.encode(itemTripId)}/assets/${JourneyApi.encode(assetId)}/to-stickers?w=$w&h=$h",
                        "POST",
                    )
                withContext(Dispatchers.Main) {
                    if (sticker.optBoolean("duplicate", false)) {
                        showToast("已经在我的表情里了")
                    } else {
                        val sid = sticker.s("id")
                        store.updateLocalStickers(listOf(sticker) + store.accountStickers().filter { it.s("id") != sid })
                        showToast("已收藏到我的表情，所有旅程都能用")
                    }
                }
            } catch (err: Exception) {
                withContext(Dispatchers.Main) {
                    showToast(err.message ?: "收藏失败，请稍后重试")
                }
            }
        }
    }

    val imageAlbumLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.PickMultipleVisualMedia(BOARD_IMAGE_MAX_BATCH)
        ) { uris: List<Uri> ->
            val at = pendingUploadAt
            pendingUploadAt = null
            if (uris.isEmpty()) return@rememberLauncherForActivityResult
            scope.launch(Dispatchers.IO) {
                val picked = uris.mapNotNull { readPickedImageFromUri(context.contentResolver, it) }
                withContext(Dispatchers.Main) { onPickedImagesForBoard(picked, at) }
            }
        }

    val galleryAlbumLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.PickMultipleVisualMedia(BOARD_GALLERY_MAX_IMAGES)
        ) { uris: List<Uri> ->
            val targetId = pendingGalleryTargetId
            val at = pendingGalleryAt
            pendingGalleryTargetId = null
            pendingGalleryAt = null
            if (uris.isEmpty()) return@rememberLauncherForActivityResult
            scope.launch(Dispatchers.IO) {
                val picked = uris.mapNotNull { readPickedImageFromUri(context.contentResolver, it) }
                withContext(Dispatchers.Main) { onGalleryPicked(picked, targetId, at) }
            }
        }

    val stickerAlbumLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.PickMultipleVisualMedia(BOARD_IMAGE_MAX_BATCH)
        ) { uris: List<Uri> ->
            if (uris.isEmpty()) return@rememberLauncherForActivityResult
            scope.launch(Dispatchers.IO) {
                val picked = uris.mapNotNull { readPickedImageFromUri(context.contentResolver, it) }
                withContext(Dispatchers.Main) { uploadCustomStickers(picked) }
            }
        }

    val takePictureLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
            val file = pendingCameraFile
            val at = pendingUploadAt
            pendingCameraFile = null
            pendingUploadAt = null
            if (!success || file == null || !file.exists()) return@rememberLauncherForActivityResult
            scope.launch(Dispatchers.IO) {
                val bytes = runCatching { file.readBytes() }.getOrNull()
                runCatching { file.delete() }
                if (bytes != null && bytes.isNotEmpty()) {
                    val mime = sniffImageMime(bytes) ?: "image/jpeg"
                    val picked = BoardPickedImage(bytes, mime, "camera.jpg")
                    withContext(Dispatchers.Main) { startImageUpload(picked, null, at) }
                }
            }
        }

    fun startCameraCapture() {
        val dir = File(context.cacheDir, "camera").apply { mkdirs() }
        val file = File(dir, "capture-${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        pendingCameraFile = file
        takePictureLauncher.launch(uri)
    }

    val cameraPermLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                startCameraCapture()
            } else {
                pendingUploadAt = null
                showToast("需要相机权限才能拍照")
            }
        }

    fun launchImagePicker(at: BoardPoint? = null) {
        val hooked = BoardMediaTestHooks.pickHandler?.invoke("image", BOARD_IMAGE_MAX_BATCH)
        if (hooked != null) {
            onPickedImagesForBoard(hooked, at)
            return
        }
        pendingUploadAt = at
        showImageSourceSheet = true
    }

    fun launchGalleryPicker(targetItemId: String? = null, at: BoardPoint? = null) {
        val hooked = BoardMediaTestHooks.pickHandler?.invoke("gallery", BOARD_GALLERY_MAX_IMAGES)
        if (hooked != null) {
            onGalleryPicked(hooked, targetItemId, at)
            return
        }
        pendingGalleryTargetId = targetItemId
        pendingGalleryAt = at
        galleryAlbumLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    fun launchStickerUploadPicker() {
        val hooked = BoardMediaTestHooks.pickHandler?.invoke("sticker", BOARD_IMAGE_MAX_BATCH)
        if (hooked != null) {
            uploadCustomStickers(hooked)
            return
        }
        stickerAlbumLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    fun openEditor(item: JSONObject) {
        val content = itemContentObj(item)
        val type = content.s("type")
        if (type == "widget") {
            if (!itemLocked(item)) openWidgetTarget(item)
            return
        }
        if (itemLocked(item)) return
        if (type in setOf("note", "text", "todo", "gallery", "section")) {
            menuJob?.cancel()
            actionsOpen = false
            actionsPop = null
            selectedIds = setOf(item.s("id"))
            editingId = item.s("id")
        }
    }

    fun createFromSpec(spec: BoardCreateSpec, at: BoardPoint? = null) {
        tool = BoardTool.SELECT
        panelOpen = false
        actionsOpen = false
        actionsPop = null
        when (spec) {
            is BoardCreateSpec.Gallery -> {
                launchGalleryPicker(targetItemId = null, at = at)
                return
            }
            is BoardCreateSpec.Sticker -> {
                placeCustomSticker(spec.sticker, at)
                return
            }
            is BoardCreateSpec.Emoji -> {
                recentEmoji = recordRecentEmoji(recentEmoji, spec.char)
                BoardLocalPrefs.saveRecentEmoji(context, recentEmoji)
            }
            else -> Unit
        }
        val data = buildCreateItemData(spec, at, stageSize, BoardInsets(), view, allActiveItems)
        val template = specTemplate(spec)
        store.launch {
            val created = store.boardSync.addBoardItem(data)
            val newId = created.s("id")
            history.push(BoardHistoryEntry.Add(listOf(newId)))
            historyVersion += 1
            selectedIds = setOf(newId)
            if (template.autoEdit) {
                editingId = newId
            }
        }
    }

    fun createTextAt(worldPt: BoardPoint) {
        val frame = textSpawnFrame(worldPt, view.k)
        val data =
            obj(
                "content" to obj("type" to "text", "text" to ""),
                "style" to obj("size" to "body", "autoWidth" to true),
                "frame" to frame.toJson(),
                "z" to topZ(allActiveItems),
            )
        tool = BoardTool.SELECT
        panelOpen = false
        actionsOpen = false
        actionsPop = null
        store.launch {
            val created = store.boardSync.addBoardItem(data)
            val newId = created.s("id")
            history.push(BoardHistoryEntry.Add(listOf(newId)))
            historyVersion += 1
            selectedIds = setOf(newId)
            editingId = newId
        }
    }

    fun commitStroke(
        rawPoints: List<Pair<Double, Double>>,
        strokeTool: String,
        strokeColor: String,
        strokeSize: Int,
    ) {
        val data = buildStrokeItemData(rawPoints, strokeTool, strokeColor, strokeSize, latestActiveItems)
        if (data == null) {
            draftStroke = null
            return
        }
        panelOpen = false
        actionsOpen = false
        actionsPop = null
        store.launch {
            val created = runCatching { store.boardSync.addBoardItem(data) }.getOrNull()
            withContext(Dispatchers.Main) {
                draftStroke = null
                if (created != null) {
                    history.push(BoardHistoryEntry.Add(listOf(created.s("id"))))
                    historyVersion += 1
                }
            }
        }
    }

    fun recordErasedStrokeHistory(ids: List<String>) {
        if (ids.isEmpty()) return
        history.push(BoardHistoryEntry.Delete(ids))
        historyVersion += 1
    }

    fun eraseStrokeDirect(id: String) {
        store.launch {
            runCatching { store.boardSync.deleteBoardItem(id) }
        }
    }

    fun duplicateItems(list: List<JSONObject>) {
        if (list.isEmpty()) return
        val specs = duplicateSpecs(list, allActiveItems)
        actionsOpen = false
        actionsPop = null
        store.launch {
            val newIds = mutableListOf<String>()
            for (spec in specs) {
                val created = store.boardSync.addBoardItem(spec)
                newIds.add(created.s("id"))
            }
            if (newIds.isNotEmpty()) {
                history.push(BoardHistoryEntry.Add(newIds))
                historyVersion += 1
                selectedIds = newIds.toSet()
            }
        }
    }

    fun wrapInSection(list: List<JSONObject>) {
        val spec = wrapInSectionSpec(list, allActiveItems) ?: return
        actionsOpen = false
        actionsPop = null
        store.launch {
            val created = store.boardSync.addBoardItem(spec)
            val newId = created.s("id")
            history.push(BoardHistoryEntry.Add(listOf(newId)))
            historyVersion += 1
            selectedIds = setOf(newId)
            editingId = newId
        }
    }

    fun selectAllItems() {
        val ids = allActiveItems.filter { boardItemRenderKind(it) != BoardItemRenderKind.SKIP }.mapTo(LinkedHashSet()) { it.s("id") }
        selectedIds = ids
        actionsOpen = false
        actionsPop = null
    }

    fun zoomCenter(): Pair<Double, Double> =
        if (stageSize.w > 0.0 && stageSize.h > 0.0) (stageSize.w / 2.0) to (stageSize.h / 2.0)
        else 200.0 to 200.0

    fun zoomBy(factor: Double) {
        initializedView = true
        val (cx, cy) = zoomCenter()
        view = zoomAround(view, factor, cx, cy)
    }

    fun fitContent() {
        if (stageSize.w <= 0.0 || stageSize.h <= 0.0) return
        initializedView = true
        view = center(allActiveItems, stageSize, maxK = DEFAULT_ZOOM)
    }

    fun zoomTo100() {
        initializedView = true
        val (cx, cy) = zoomCenter()
        view = zoomTo(view, 1.0, cx, cy)
    }

    fun toggleZoom() {
        if (abs(view.k - DEFAULT_ZOOM) < 0.01) fitContent()
        else {
            initializedView = true
            val (cx, cy) = zoomCenter()
            view = zoomTo(view, DEFAULT_ZOOM, cx, cy)
        }
    }

    fun toggleSnap() {
        val next = !snapOn
        snapOn = next
        BoardLocalPrefs.setSnapEnabled(context, next)
    }

    val sortedRenderItems = remember(store.boardSync.items) { renderableBoardItems(store.boardSync.items) }
    var lastCommittedFrames by remember(tripId, boardId) { mutableStateOf<Map<String, String>>(emptyMap()) }
    LaunchedEffect(sortedRenderItems) {
        val nextMap = HashMap<String, String>(sortedRenderItems.size)
        val changedIds = mutableListOf<String>()
        for (it in sortedRenderItems) {
            val id = it.s("id")
            val fStr = itemFrameObj(it)?.toString().orEmpty()
            nextMap[id] = fStr
            val prevStr = lastCommittedFrames[id]
            if (prevStr != null && prevStr != fStr) {
                changedIds.add(id)
            }
        }
        lastCommittedFrames = nextMap
        if (changedIds.isNotEmpty()) {
            presenceController.clearRemoteLiveForCommittedFrames(changedIds)
        }
    }
    val displayItems =
        remember(sortedRenderItems, liveFrames, remoteLive, liveSizes, handleGesture) {
            if (liveFrames.isEmpty() && remoteLive.isEmpty() && liveSizes.isEmpty()) {
                sortedRenderItems
            } else {
                val sideResizingTextId =
                    (handleGesture as? HandleGesture.SingleSide)?.let { g ->
                        if (itemContentObj(g.item).s("type") == "text") g.item.s("id") else null
                    }
                sortedRenderItems.map { it ->
                    val id = it.s("id")
                    val lf = liveFrames[id] ?: remoteLive[id]
                    val ls = liveSizes[id]
                    if (lf == null && ls == null) return@map it
                    val oldFrame = itemBoardFrame(it)
                    val content = itemContentObj(it)
                    val isResizedStroke =
                        lf != null &&
                            content.s("type") == "stroke" &&
                            itemFrameObj(it) != null &&
                            (lf.w != oldFrame.w || lf.h != oldFrame.h)
                    it.copyJson().apply {
                        if (lf != null) put("frame", lf.toJson())
                        if (id == sideResizingTextId || ls != null) {
                            val nextStyle = itemStyleObj(it).copyJson()
                            if (id == sideResizingTextId) nextStyle.put("autoWidth", false)
                            if (ls != null) nextStyle.put("size", ls)
                            put("style", nextStyle)
                        }
                        if (isResizedStroke && lf != null) {
                            val pts = content.optJSONArray("points")
                            if (pts != null) {
                                put("content", content.copyJson().apply {
                                    put("points", scaleStrokePointsArray(pts, oldFrame, lf))
                                })
                            }
                        }
                    }
                }
            }
        }
    val visibleItems =
        remember(displayItems, view, stageSize) {
            filterVisibleItems(displayItems, view, stageSize)
        }
    val eligibleGifIds =
        remember(visibleItems, view, stageSize, galleryIndices) {
            selectEligibleGifIds(
                visibleItems = visibleItems,
                view = view,
                stage = stageSize,
                galleryIndices = galleryIndices,
            )
        }
    val playingGifIds =
        remember(visibleItems, view, stageSize, palette.reducedMotion, manualPlayGifs, galleryIndices) {
            selectPlayingGifIds(
                visibleItems = visibleItems,
                view = view,
                stage = stageSize,
                reducedMotion = palette.reducedMotion,
                manualPlayIds = manualPlayGifs,
                galleryIndices = galleryIndices,
            )
        }

    val selectedItems = remember(displayItems, selectedIds) { displayItems.filter { it.s("id") in selectedIds } }
    val unlockedSelected = remember(selectedItems) { selectedItems.filter { !itemLocked(it) } }
    val sectionHints =
        remember(selectedItems, allActiveItems, liveFrames) {
            computeSectionHints(selectedItems, allActiveItems, liveFrames)
        }
    val selectedFrames =
        remember(selectedItems, liveFrames, measuredTextSizes) {
            selectedItems.map { resolvedFrameForDisplay(it, liveFrames, measuredTextSizes) }
        }
    val selectionBounds = remember(selectedFrames) { groupBounds(selectedFrames) }

    val dimLabel =
        remember(selectedItems, liveFrames, liveSizes, liveRatios, liveAngleLabel, gestureActive) {
            if (!gestureActive || selectedItems.size != 1) null
            else {
                val one = selectedItems.first()
                val id = one.s("id")
                val lf = liveFrames[id] ?: itemBoardFrameWithRotation(one)
                transformDimLabel(
                    item = one,
                    liveFrame = lf,
                    angleLabel = liveAngleLabel,
                    reshapeSize = liveSizes[id],
                    galleryRatio = liveRatios[id],
                )
            }
        }

    // Persist wrapped height for fixed-width text after layout settles (Board.jsx:314-328)
    LaunchedEffect(measuredTextSizes, gestureActive, editingId, allActiveItems, stageSize) {
        if (gestureActive || editingId != null || stageSize.w <= 0.0) return@LaunchedEffect
        val changes = mutableListOf<Pair<String, JSONObject>>()
        for (it in allActiveItems) {
            val id = it.s("id")
            if (itemContentObj(it).s("type") != "text") continue
            if (itemStyleObj(it).opt("autoWidth") != false) continue
            val m = measuredTextSizes[id] ?: continue
            val f = itemBoardFrame(it)
            if (abs(f.h - m.h) > 1.0) {
                changes.add(id to obj("frame" to f.copy(h = m.h).toJson()))
            }
        }
        if (changes.isNotEmpty()) {
            applyPatches(changes, record = false)
        }
    }

    // Updated states for pointer gestures
    val latestVisibleItems by rememberUpdatedState(visibleItems)
    val latestSelectedIds by rememberUpdatedState(selectedIds)

    var sentFirstPresence by remember(tripId, boardId) { mutableStateOf(false) }
    LaunchedEffect(selectedIds, editingId) {
        if (!sentFirstPresence && selectedIds.isEmpty() && editingId == null) {
            sentFirstPresence = true
            return@LaunchedEffect
        }
        sentFirstPresence = true
        val activeSet = latestActiveItems.mapTo(HashSet()) { it.s("id") }
        val validSelected = selectedIds.filter { it in activeSet }
        val validEditing = editingId?.takeIf { it in activeSet }
        val clearingAll = validSelected.isEmpty() && validEditing == null
        presenceController.sendPresence(
            PresenceUpdate(
                selected = PresenceField.Set(validSelected),
                editing = PresenceField.Set(validEditing),
            ),
            immediate = clearingAll,
        )
    }

    LaunchedEffect(store.boardSync.cursor) {
        if (selectedIds.isNotEmpty() || editingId != null) {
            val activeSet = latestActiveItems.mapTo(HashSet()) { it.s("id") }
            val validSelected = selectedIds.filter { it in activeSet }
            val validEditing = editingId?.takeIf { it in activeSet }
            if (validSelected.isNotEmpty() || validEditing != null) {
                presenceController.sendPresence(
                    PresenceUpdate(
                        selected = PresenceField.Set(validSelected),
                        editing = PresenceField.Set(validEditing),
                    ),
                )
            }
        }
    }

    LaunchedEffect(liveFrames) {
        if (liveFrames.isNotEmpty()) {
            val activeSet = latestActiveItems.mapTo(HashSet()) { it.s("id") }
            val validLive = liveFrames.filterKeys { it in activeSet }
            val validSel = latestSelectedIds.filter { it in activeSet }
            presenceController.sendPresence(
                PresenceUpdate(
                    selected = PresenceField.Set(validSel),
                    live = PresenceField.Set(validLive),
                ),
            )
        }
    }
    val latestSnapOn by rememberUpdatedState(snapOn)
    val latestStageSize by rememberUpdatedState(stageSize)
    val latestTool by rememberUpdatedState(tool)
    val latestPenColor by rememberUpdatedState(penColor)
    val latestPenSize by rememberUpdatedState(penSize)
    val latestHlColor by rememberUpdatedState(hlColor)
    val latestApplyPatches by rememberUpdatedState(::applyPatches)
    val latestOpenEditor by rememberUpdatedState(::openEditor)
    val latestCreateTextAt by rememberUpdatedState(::createTextAt)
    val latestCommitStroke by rememberUpdatedState(::commitStroke)
    val latestEraseStrokeDirect by rememberUpdatedState(::eraseStrokeDirect)
    val latestRecordErasedHistory by rememberUpdatedState(::recordErasedStrokeHistory)

    fun startSingleHandleGesture(itemId: String, anchor: String) {
        val it = latestItemsById[itemId] ?: return
        if (itemLocked(it)) return
        menuJob?.cancel()
        gestureActive = true
        val f0 = resolvedFrameForDisplay(it, emptyMap(), latestMeasuredTextSizes)
        handleGesture =
            when {
                anchor == "rotate" ->
                    HandleGesture.SingleRotate(
                        item = it,
                        frame0 = f0,
                        center = frameCenter(f0),
                        baseAngle = f0.rotation,
                    )
                anchor.startsWith("side-") ->
                    HandleGesture.SingleSide(
                        item = it,
                        side = anchor.removePrefix("side-"),
                        frame0 = f0,
                    )
                anchor.startsWith("edge-") -> {
                    val edge = anchor.removePrefix("edge-")
                    HandleGesture.WidgetReshape(
                        item = it,
                        edge = edge,
                        axis = if (edge == "s") "y" else "x",
                        kind = itemContentObj(it).s("kind"),
                        sizeCode = widgetSize(it),
                        wk = widgetScale(it),
                        frame0 = f0,
                    )
                }
                else ->
                    HandleGesture.SingleResize(
                        item = it,
                        anchor = anchor,
                        frame0 = f0,
                        bbox0 = BoardSize(f0.w, f0.h),
                    )
            }
    }

    fun startGroupHandleGesture(anchor: String) {
        val list = unlockedSelected
        if (list.isEmpty()) return
        menuJob?.cancel()
        gestureActive = true
        val frames0 = list.associate { it.s("id") to resolvedFrameForDisplay(it, emptyMap(), latestMeasuredTextSizes) }
        val box0 = groupBounds(frames0.values.toList()) ?: return
        handleGesture =
            if (anchor == "rotate") {
                HandleGesture.GroupRotate(
                    frames0 = frames0,
                    center = BoardPoint(box0.x + box0.w / 2.0, box0.y + box0.h / 2.0),
                )
            } else {
                HandleGesture.GroupResize(
                    itemsById = list.associateBy { it.s("id") },
                    frames0 = frames0,
                    box0 = box0,
                    anchor = anchor,
                )
            }
    }

    fun updateHandleGesture(worldPt: BoardPoint) {
        when (val g = handleGesture) {
            is HandleGesture.SingleResize -> {
                val cur = toLocal(worldPt, g.frame0)
                val f0 = g.frame0
                val bbox0 = g.bbox0
                var sx = 1.0
                var sy = 1.0
                val bw = if (bbox0.w != 0.0) bbox0.w else 1.0
                val bh = if (bbox0.h != 0.0) bbox0.h else 1.0
                if ('e' in g.anchor) sx = max(0.1, (cur.x - f0.x) / bw)
                if ('w' in g.anchor) sx = max(0.1, (f0.x + bbox0.w - cur.x) / bw)
                if ('s' in g.anchor) sy = max(0.1, (cur.y - f0.y) / bh)
                if ('n' in g.anchor) sy = max(0.1, (f0.y + bbox0.h - cur.y) / bh)
                val next = keepAnchor(f0, scaled(g.item, f0, bbox0, sx, sy, g.anchor), g.anchor)
                liveFrames = mapOf(g.item.s("id") to next)
                liveAngleLabel = null
            }
            is HandleGesture.SingleSide -> {
                val cur = toLocal(worldPt, g.frame0)
                val res = sideResizeResult(g.item, g.frame0, g.side, cur)
                g.ratio = res.ratio
                val gid = g.item.s("id")
                liveFrames = mapOf(gid to res.frame)
                liveRatios = if (res.ratio != null) mapOf(gid to res.ratio) else emptyMap()
                liveAngleLabel = null
            }
            is HandleGesture.WidgetReshape -> {
                val cur = toLocal(worldPt, g.frame0)
                val f0 = g.frame0
                val liveW =
                    when (g.edge) {
                        "e" -> max(40.0, cur.x - f0.x)
                        "w" -> max(40.0, f0.x + f0.w - cur.x)
                        else -> f0.w
                    }
                val liveH =
                    if (g.edge == "s") max(40.0, cur.y - f0.y)
                    else f0.h
                val nextSize = pickWidgetSize(g.kind, liveW, liveH, g.sizeCode, g.axis)
                g.sizeCode = nextSize
                val base = WIDGET_SIZES[nextSize] ?: (168 to 168)
                val w = boardJsRound(base.first * g.wk)
                val h = boardJsRound(base.second * g.wk)
                val nextFrame =
                    keepAnchor(
                        f0,
                        f0.copy(w = w, h = h, x = if (g.edge == "w") f0.x + f0.w - w else f0.x),
                        g.edge,
                    )
                liveFrames = mapOf(g.item.s("id") to nextFrame)
                liveSizes = mapOf(g.item.s("id") to nextSize)
                liveAngleLabel = null
            }
            is HandleGesture.SingleRotate -> {
                val curAngle = handleAngle(g.center, worldPt)
                val startA = g.startAngle ?: curAngle.also { g.startAngle = it }
                val angle = snapAngle(g.baseAngle + curAngle - startA, step = false)
                liveFrames = mapOf(g.item.s("id") to g.frame0.copy(rotation = angle))
                liveAngleLabel = "${boardJsRound(angle).toInt()}°"
            }
            is HandleGesture.GroupResize -> {
                liveFrames = groupResizeFrames(g.itemsById, g.frames0, g.box0, g.anchor, worldPt)
                liveGroupAngleLabel = null
            }
            is HandleGesture.GroupRotate -> {
                val curAngle = handleAngle(g.center, worldPt)
                val startA = g.startAngle ?: curAngle.also { g.startAngle = it }
                val delta = snapAngle(curAngle - startA, step = false)
                liveFrames = rotateFrames(g.frames0, g.center, delta)
                liveGroupAngleLabel = "${boardJsRound(delta).toInt()}°"
            }
            null -> Unit
        }
    }

    fun endHandleGesture() {
        val g = handleGesture
        handleGesture = null
        val pending = liveFrames
        val curById = latestItemsById
        if (g != null && pending.isNotEmpty()) {
            val changes =
                pending.entries.mapNotNull { (id, newFrame) ->
                    val it = curById[id] ?: return@mapNotNull null
                    val isTextSide = g is HandleGesture.SingleSide && itemContentObj(it).s("type") == "text"
                    val measuredH = latestMeasuredTextSizes[id]?.h
                    val patch = buildTransformPatch(it, newFrame, isTextSideResize = isTextSide, measuredTextH = measuredH)
                    if (g is HandleGesture.WidgetReshape) {
                        val nextStyle =
                            (patch.optJSONObject("style") ?: itemStyleObj(it).copyJson()).apply {
                                put("size", g.sizeCode)
                            }
                        patch.put("style", nextStyle)
                    } else if (g is HandleGesture.SingleSide && g.ratio != null) {
                        val nextStyle =
                            (patch.optJSONObject("style") ?: itemStyleObj(it).copyJson()).apply {
                                put("ratio", g.ratio)
                            }
                        patch.put("style", nextStyle)
                    }
                    id to patch
                }
            latestApplyPatches(changes, true)
        }
        liveFrames = emptyMap()
        liveSizes = emptyMap()
        liveRatios = emptyMap()
        liveAngleLabel = null
        liveGroupAngleLabel = null
        gestureActive = false
        presenceController.sendPresence(
            PresenceUpdate(
                selected = PresenceField.Set(latestSelectedIds.filter { it in latestItemsById }),
                live = PresenceField.Set(null),
            ),
            immediate = true,
        )
    }

    fun cancelHandleGesture() {
        handleGesture = null
        liveFrames = emptyMap()
        liveSizes = emptyMap()
        liveRatios = emptyMap()
        liveAngleLabel = null
        liveGroupAngleLabel = null
        gestureActive = false
        presenceController.sendPresence(
            PresenceUpdate(
                selected = PresenceField.Set(latestSelectedIds.filter { it in latestItemsById }),
                live = PresenceField.Set(null),
            ),
            immediate = true,
        )
    }

    fun buildA11yActions(item: JSONObject): List<CustomAccessibilityAction> {
        val id = item.s("id")
        val content = itemContentObj(item)
        val type = content.s("type")
        val kind = content.s("kind")
        val locked = itemLocked(item)
        fun cur() = latestItemsById[id] ?: item
        val actions = mutableListOf<CustomAccessibilityAction>()
        if (type == "widget" && kind in WIDGET_OPEN_LABELS) {
            actions.add(CustomAccessibilityAction("打开") { openWidgetTarget(cur()); true })
        }
        if (!locked) {
            if (type in setOf("note", "text", "todo", "section")) {
                actions.add(CustomAccessibilityAction("编辑") { openEditor(cur()); true })
            }
            if (type == "gallery") {
                actions.add(CustomAccessibilityAction("调整显示") { openEditor(cur()); true })
                actions.add(CustomAccessibilityAction("添加图片") { launchGalleryPicker(targetItemId = id); true })
                val gImages = content.a("images").rows()
                if (gImages.size > 1) {
                    actions.add(
                        CustomAccessibilityAction("上一张") {
                            val idx = galleryIndices[id] ?: 0
                            galleryIndices = galleryIndices + (id to ((idx - 1 + gImages.size) % gImages.size))
                            true
                        }
                    )
                    actions.add(
                        CustomAccessibilityAction("下一张") {
                            val idx = galleryIndices[id] ?: 0
                            galleryIndices = galleryIndices + (id to ((idx + 1) % gImages.size))
                            true
                        }
                    )
                }
                val curRatio = itemStyleObj(item).s("ratio").ifBlank { "4:3" }
                val rIdx = GALLERY_SNAP_RATIOS.indexOf(curRatio)
                val nextRatio = GALLERY_SNAP_RATIOS[(rIdx + 1) % GALLERY_SNAP_RATIOS.size]
                actions.add(
                    CustomAccessibilityAction("切换比例为 $nextRatio") {
                        val latest = cur()
                        val f0 = itemBoardFrameWithRotation(latest)
                        val st0 = itemStyleObj(latest)
                        val fs = st0.s("frameStyle").ifBlank { "none" }
                        val sz = galleryFrameSize(f0.w, nextRatio, fs)
                        applyPatches(
                            listOf(
                                id to
                                    obj(
                                        "style" to st0.copyJson().apply { put("ratio", nextRatio) },
                                        "frame" to f0.copy(w = sz.w, h = sz.h).toJson(),
                                    )
                            )
                        )
                        true
                    }
                )
            }
            if (type == "image" && content.s("assetId").isNotEmpty()) {
                actions.add(CustomAccessibilityAction("收藏到我的表情") { saveImageToStickers(cur()); true })
            }
            val lookPop = boardLookPopFor(listOf(item))
            if (lookPop != null) {
                actions.add(
                    CustomAccessibilityAction("外观与样式") {
                        selectedIds = setOf(id)
                        actionsPop = lookPop
                        actionsOpen = true
                        true
                    }
                )
            }
            if (type == "widget" && kind == "place" && cur().s("linkedActivityId").isEmpty()) {
                actions.add(CustomAccessibilityAction("加入行程") { schedulePlaceDialogItem = cur(); true })
            }
            if (type == "widget") {
                val curSize = widgetSize(cur())
                val allowed = WIDGET_KINDS[kind] ?: emptyList()
                for (targetSize in allowed) {
                    if (targetSize == curSize) continue
                    val sizeName = BOARD_WIDGET_SIZE_NAMES[targetSize] ?: targetSize
                    actions.add(
                        CustomAccessibilityAction("切换为${sizeName}号") {
                            val latest = cur()
                            val f0 = itemBoardFrameWithRotation(latest)
                            val wk = widgetScale(latest)
                            val base = WIDGET_SIZES[targetSize] ?: (168 to 168)
                            val nextFrame = f0.copy(w = boardJsRound(base.first * wk), h = boardJsRound(base.second * wk))
                            val nextStyle = itemStyleObj(latest).copyJson().apply { put("size", targetSize) }
                            applyPatches(listOf(id to obj("frame" to nextFrame.toJson(), "style" to nextStyle)))
                            true
                        }
                    )
                }
            }
            actions.add(CustomAccessibilityAction("向上移动") { applyPatches(nudgeChanges(listOf(cur()), 0.0, -10.0)); true })
            actions.add(CustomAccessibilityAction("向下移动") { applyPatches(nudgeChanges(listOf(cur()), 0.0, 10.0)); true })
            actions.add(CustomAccessibilityAction("向左移动") { applyPatches(nudgeChanges(listOf(cur()), -10.0, 0.0)); true })
            actions.add(CustomAccessibilityAction("向右移动") { applyPatches(nudgeChanges(listOf(cur()), 10.0, 0.0)); true })
            actions.add(CustomAccessibilityAction("放大") { applyPatches(listOf(id to a11yScalePatch(cur(), 1.1))); true })
            actions.add(CustomAccessibilityAction("缩小") { applyPatches(listOf(id to a11yScalePatch(cur(), 1.0 / 1.1))); true })
            if (type != "section") {
                actions.add(CustomAccessibilityAction("顺时针旋转 15 度") { applyPatches(listOf(id to a11yRotatePatch(cur(), 15.0))); true })
                actions.add(CustomAccessibilityAction("逆时针旋转 15 度") { applyPatches(listOf(id to a11yRotatePatch(cur(), -15.0))); true })
            }
        }
        actions.add(CustomAccessibilityAction("置于顶层") { applyPatches(bringToFrontChanges(listOf(cur()), latestActiveItems)); true })
        actions.add(CustomAccessibilityAction("置于底层") { applyPatches(sendToBackChanges(listOf(cur()), latestActiveItems)); true })
        actions.add(CustomAccessibilityAction("复制一份") { duplicateItems(listOf(cur())); true })
        actions.add(
            CustomAccessibilityAction(if (locked) "解锁" else "锁定") {
                applyPatches(toggleLockChanges(listOf(cur())))
                true
            }
        )
        actions.add(CustomAccessibilityAction("删除") { deleteItems(listOf(id)); true })
        return actions
    }

    Box(
        modifier =
            Modifier.fillMaxSize()
                .clipToBounds()
                .onGloballyPositioned { stageCoords = it }
                .onSizeChanged { sz ->
                    stageSize = BoardSize((sz.width / density).toDouble(), (sz.height / density).toDouble())
                }
                .semantics {
                    testTag = "board-stage"
                    val stageActions = mutableListOf<CustomAccessibilityAction>()
                    if (tool == BoardTool.PEN || tool == BoardTool.HIGHLIGHTER) {
                        val isHl = tool == BoardTool.HIGHLIGHTER
                        val actionLabel = if (isHl) "在画布中央用荧光笔画一笔" else "在画布中央用画笔画一笔"
                        stageActions.add(
                            CustomAccessibilityAction(actionLabel) {
                                val centerWorld =
                                    toWorld(
                                        BoardPoint(stageSize.w / 2.0, stageSize.h / 2.0),
                                        latestView,
                                    )
                                val pts = buildQuickA11yStrokePoints(centerWorld, latestView.k, a11yStrokeSeq)
                                a11yStrokeSeq += 1
                                commitStroke(
                                    pts,
                                    if (isHl) "highlighter" else "pen",
                                    if (isHl) hlColor else penColor,
                                    if (isHl) HL_WIDTH.toInt() else penSize,
                                )
                                true
                            }
                        )
                    } else if (tool == BoardTool.ERASER) {
                        stageActions.add(
                            CustomAccessibilityAction("擦除最上层笔迹") {
                                val target =
                                    latestActiveItems.lastOrNull {
                                        itemContentObj(it).s("type") == "stroke" && !itemLocked(it)
                                    }
                                if (target != null) {
                                    deleteItems(listOf(target.s("id")), showDeleteToast = false, record = true)
                                    true
                                } else {
                                    false
                                }
                            }
                        )
                    }
                    if (stageActions.isNotEmpty()) {
                        customActions = stageActions
                    }
                }
    ) {
        Box(
            modifier =
                Modifier.fillMaxSize()
                    .pointerInput(boardId, density) {
                        awaitEachGesture {
                            val firstDown = awaitFirstDown(requireUnconsumed = true)
                            val startScreen =
                                BoardPoint(
                                    firstDown.position.x / density.toDouble(),
                                    firstDown.position.y / density.toDouble(),
                                )
                            val startWorld = toWorld(startScreen, latestView)
                            val downTimeMs = SystemClock.uptimeMillis()

                            if (latestTool == BoardTool.PEN || latestTool == BoardTool.HIGHLIGHTER) {
                                val strokeTool = if (latestTool == BoardTool.HIGHLIGHTER) "highlighter" else "pen"
                                val strokeColor = if (latestTool == BoardTool.HIGHLIGHTER) latestHlColor else latestPenColor
                                val strokeSize = if (latestTool == BoardTool.HIGHLIGHTER) HL_WIDTH.toInt() else latestPenSize
                                val drawPoints = mutableListOf(startWorld.x to startWorld.y)
                                var multiTouch = false
                                gestureActive = true
                                draftStroke = BoardDraftStroke(strokeTool, strokeColor, strokeSize, drawPoints.toList())
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Main)
                                    val pressed = event.changes.filter { it.pressed }
                                    if (pressed.size >= 2) {
                                        multiTouch = true
                                        draftStroke = null
                                        drawPoints.clear()
                                        gestureActive = false
                                        initializedView = true
                                        val c = event.calculateCentroid(useCurrent = false)
                                        val pan = event.calculatePan()
                                        val zoom = event.calculateZoom()
                                        view =
                                            applyTransformGesture(
                                                view = latestView,
                                                centroid = BoardPoint(c.x / density.toDouble(), c.y / density.toDouble()),
                                                pan = BoardPoint(pan.x / density.toDouble(), pan.y / density.toDouble()),
                                                zoomFactor = zoom.toDouble(),
                                            )
                                        event.changes.forEach { it.consume() }
                                    } else if (pressed.isEmpty()) {
                                        if (!multiTouch && drawPoints.size >= 2) {
                                            latestCommitStroke(drawPoints.toList(), strokeTool, strokeColor, strokeSize)
                                        } else {
                                            draftStroke = null
                                        }
                                        gestureActive = false
                                        break
                                    } else if (!multiTouch) {
                                        val p = pressed.first()
                                        if (p.isConsumed) continue
                                        p.historical.forEach { hist ->
                                            val hpScreen =
                                                BoardPoint(
                                                    hist.position.x / density.toDouble(),
                                                    hist.position.y / density.toDouble(),
                                                )
                                            val hpWorld = toWorld(hpScreen, latestView)
                                            drawPoints.add(hpWorld.x to hpWorld.y)
                                        }
                                        val curScreen =
                                            BoardPoint(
                                                p.position.x / density.toDouble(),
                                                p.position.y / density.toDouble(),
                                            )
                                        val curWorld = toWorld(curScreen, latestView)
                                        drawPoints.add(curWorld.x to curWorld.y)
                                        p.consume()
                                        draftStroke = BoardDraftStroke(strokeTool, strokeColor, strokeSize, drawPoints.toList())
                                    }
                                }
                                return@awaitEachGesture
                            }

                            if (latestTool == BoardTool.ERASER) {
                                var multiTouch = false
                                var lastWorld = startWorld
                                val erasedIds = LinkedHashSet<String>()
                                fun sweepSegment(from: BoardPoint, to: BoardPoint) {
                                    val hits =
                                        findErasedStrokeIds(
                                            activeItems = latestActiveItems,
                                            fromWorld = from,
                                            toWorld = to,
                                            viewK = latestView.k,
                                            alreadyErased = erasedIds,
                                        )
                                    for (id in hits) {
                                        erasedIds.add(id)
                                        latestEraseStrokeDirect(id)
                                    }
                                }
                                gestureActive = true
                                eraserRing = BoardEraserRingState(startScreen.x, startScreen.y)
                                sweepSegment(startWorld, startWorld)
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Main)
                                    val pressed = event.changes.filter { it.pressed }
                                    if (pressed.size >= 2) {
                                        multiTouch = true
                                        eraserRing = null
                                        gestureActive = false
                                        initializedView = true
                                        val c = event.calculateCentroid(useCurrent = false)
                                        val pan = event.calculatePan()
                                        val zoom = event.calculateZoom()
                                        view =
                                            applyTransformGesture(
                                                view = latestView,
                                                centroid = BoardPoint(c.x / density.toDouble(), c.y / density.toDouble()),
                                                pan = BoardPoint(pan.x / density.toDouble(), pan.y / density.toDouble()),
                                                zoomFactor = zoom.toDouble(),
                                            )
                                        event.changes.forEach { it.consume() }
                                    } else if (pressed.isEmpty()) {
                                        eraserRing = null
                                        gestureActive = false
                                        if (erasedIds.isNotEmpty()) {
                                            latestRecordErasedHistory(erasedIds.toList())
                                        }
                                        break
                                    } else if (!multiTouch) {
                                        val p = pressed.first()
                                        if (p.isConsumed) continue
                                        p.historical.forEach { hist ->
                                            val hpScreen =
                                                BoardPoint(
                                                    hist.position.x / density.toDouble(),
                                                    hist.position.y / density.toDouble(),
                                                )
                                            val hpWorld = toWorld(hpScreen, latestView)
                                            sweepSegment(lastWorld, hpWorld)
                                            lastWorld = hpWorld
                                        }
                                        val curScreen =
                                            BoardPoint(
                                                p.position.x / density.toDouble(),
                                                p.position.y / density.toDouble(),
                                            )
                                        val curWorld = toWorld(curScreen, latestView)
                                        sweepSegment(lastWorld, curWorld)
                                        lastWorld = curWorld
                                        p.consume()
                                        eraserRing = BoardEraserRingState(curScreen.x, curScreen.y)
                                    }
                                }
                                return@awaitEachGesture
                            }

                            if (latestTool == BoardTool.TEXT) {
                                var moved = false
                                var multiTouch = false
                                val curView0 = latestView
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Main)
                                    val pressed = event.changes.filter { it.pressed }
                                    if (pressed.size >= 2) {
                                        multiTouch = true
                                        initializedView = true
                                        val c = event.calculateCentroid(useCurrent = false)
                                        val pan = event.calculatePan()
                                        val zoom = event.calculateZoom()
                                        view =
                                            applyTransformGesture(
                                                view = latestView,
                                                centroid = BoardPoint(c.x / density.toDouble(), c.y / density.toDouble()),
                                                pan = BoardPoint(pan.x / density.toDouble(), pan.y / density.toDouble()),
                                                zoomFactor = zoom.toDouble(),
                                            )
                                        event.changes.forEach { it.consume() }
                                    } else if (pressed.isEmpty()) {
                                        if (!moved && !multiTouch && !event.changes.any { it.isConsumed }) {
                                            latestCreateTextAt(startWorld)
                                        }
                                        break
                                    } else if (!multiTouch) {
                                        val p = pressed.first()
                                        if (p.isConsumed) continue
                                        val dx = (p.position.x / density.toDouble()) - startScreen.x
                                        val dy = (p.position.y / density.toDouble()) - startScreen.y
                                        if (hypot(dx, dy) >= BOARD_DRAG_THRESHOLD_DP) {
                                            moved = true
                                            initializedView = true
                                            view = curView0.copy(x = curView0.x + dx, y = curView0.y + dy)
                                        }
                                    }
                                }
                                return@awaitEachGesture
                            }

                            if (latestTool == BoardTool.MARQUEE) {
                                var moved = false
                                var multiTouch = false
                                val baseSelection = emptySet<String>()
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Main)
                                    val pressed = event.changes.filter { it.pressed }
                                    if (pressed.size >= 2) {
                                        multiTouch = true
                                        marqueeRect = null
                                        initializedView = true
                                        val c = event.calculateCentroid(useCurrent = false)
                                        val pan = event.calculatePan()
                                        val zoom = event.calculateZoom()
                                        view =
                                            applyTransformGesture(
                                                view = latestView,
                                                centroid = BoardPoint(c.x / density.toDouble(), c.y / density.toDouble()),
                                                pan = BoardPoint(pan.x / density.toDouble(), pan.y / density.toDouble()),
                                                zoomFactor = zoom.toDouble(),
                                            )
                                        event.changes.forEach { it.consume() }
                                    } else if (pressed.isEmpty()) {
                                        if (moved && !multiTouch) {
                                            marqueeRect = null
                                            if (latestSelectedIds.isNotEmpty()) {
                                                tool = BoardTool.SELECT
                                            }
                                        }
                                        break
                                    } else if (!multiTouch) {
                                        val p = pressed.first()
                                        if (p.isConsumed) continue
                                        val curScreen =
                                            BoardPoint(
                                                p.position.x / density.toDouble(),
                                                p.position.y / density.toDouble(),
                                            )
                                        val dist = hypot(curScreen.x - startScreen.x, curScreen.y - startScreen.y)
                                        if (!moved && dist >= BOARD_DRAG_THRESHOLD_DP) {
                                            moved = true
                                            actionsOpen = false
                                            actionsPop = null
                                        }
                                        if (moved) {
                                            p.consume()
                                            val rect = rectFrom(startWorld, toWorld(curScreen, latestView))
                                            marqueeRect = rect
                                            selectedIds = marqueeHits(rect, latestActiveItems, baseSelection)
                                        }
                                    }
                                }
                                return@awaitEachGesture
                            }

                            // SELECT tool gesture handling
                            val hitItem =
                                hitTestBoardItem(
                                    worldPt = startWorld,
                                    view = latestView,
                                    visibleItems = latestVisibleItems,
                                    measuredTextSizes = latestMeasuredTextSizes,
                                )
                            val hitId = hitItem?.s("id")
                            val wasAlreadySelected = hitId != null && hitId in latestSelectedIds
                            val view0 = latestView

                            var multiTouch = false
                            var dragMode = 0 // 0=none, 1=itemDrag, 2=canvasPan
                            var longPressed = false
                            var dragFrames0: Map<String, BoardFrame> = emptyMap()
                            var dragBox0: BoardRect? = null
                            var dragOthers: List<BoardRect> = emptyList()

                            while (true) {
                                val remainingMs = (450L - (SystemClock.uptimeMillis() - downTimeMs)).coerceAtLeast(1L)
                                val event =
                                    if (dragMode == 0 && !multiTouch && !longPressed) {
                                        withTimeoutOrNull(remainingMs) { awaitPointerEvent(PointerEventPass.Main) }
                                    } else {
                                        awaitPointerEvent(PointerEventPass.Main)
                                    }

                                if (event == null) {
                                    // Long-press fired while finger stayed stationary
                                    longPressed = true
                                    menuJob?.cancel()
                                    actionsOpen = false
                                    actionsPop = null
                                    if (hitItem != null && hitId != null) {
                                        if (hitId !in latestSelectedIds) {
                                            selectedIds = setOf(hitId)
                                        }
                                        contextMenu = BoardContextMenuState("item", startWorld)
                                    } else {
                                        selectedIds = emptySet()
                                        contextMenu = BoardContextMenuState("canvas", startWorld)
                                    }
                                    continue
                                }

                                val pressed = event.changes.filter { it.pressed }
                                if (pressed.size >= 2) {
                                    multiTouch = true
                                    if (dragMode == 1) {
                                        dragMode = 0
                                        liveFrames = emptyMap()
                                        liveGuides = emptyList()
                                        gestureActive = false
                                        presenceController.sendPresence(
                                            PresenceUpdate(
                                                selected = PresenceField.Set(latestSelectedIds.filter { it in latestItemsById }),
                                                live = PresenceField.Set(null),
                                            ),
                                            immediate = true,
                                        )
                                    }
                                    initializedView = true
                                    val c = event.calculateCentroid(useCurrent = false)
                                    val pan = event.calculatePan()
                                    val zoom = event.calculateZoom()
                                    view =
                                        applyTransformGesture(
                                            view = latestView,
                                            centroid = BoardPoint(c.x / density.toDouble(), c.y / density.toDouble()),
                                            pan = BoardPoint(pan.x / density.toDouble(), pan.y / density.toDouble()),
                                            zoomFactor = zoom.toDouble(),
                                        )
                                    event.changes.forEach { it.consume() }
                                    continue
                                }

                                if (pressed.isEmpty()) {
                                    val anyConsumed = event.changes.any { it.isConsumed }
                                    if (dragMode == 1) {
                                        val pending = liveFrames
                                        if (pending.isNotEmpty()) {
                                            val curById = latestItemsById
                                            val changes =
                                                pending.entries.mapNotNull { (id, newFrame) ->
                                                    val it = curById[id] ?: return@mapNotNull null
                                                    id to buildTransformPatch(it, newFrame)
                                                }
                                            latestApplyPatches(changes, true)
                                        }
                                        liveFrames = emptyMap()
                                        liveGuides = emptyList()
                                        gestureActive = false
                                        presenceController.sendPresence(
                                            PresenceUpdate(
                                                selected = PresenceField.Set(latestSelectedIds.filter { it in latestItemsById }),
                                                live = PresenceField.Set(null),
                                            ),
                                            immediate = true,
                                        )
                                    } else if (dragMode == 0 && !multiTouch && !longPressed && !anyConsumed) {
                                        val nowMs = SystemClock.uptimeMillis()
                                        if (hitItem != null && hitId != null) {
                                            if (wasAlreadySelected && lastTapItemId == hitId && (nowMs - lastTapAtMs) <= 280L) {
                                                menuJob?.cancel()
                                                lastTapItemId = null
                                                actionsOpen = false
                                                latestOpenEditor(hitItem)
                                            } else if (wasAlreadySelected) {
                                                lastTapItemId = hitId
                                                lastTapAtMs = nowMs
                                                menuJob?.cancel()
                                                menuJob =
                                                    scope.launch {
                                                        delay(260)
                                                        actionsPop = null
                                                        actionsOpen = !actionsOpen
                                                    }
                                            } else {
                                                menuJob?.cancel()
                                                selectedIds = setOf(hitId)
                                                actionsOpen = false
                                                actionsPop = null
                                                lastTapItemId = hitId
                                                lastTapAtMs = nowMs
                                            }
                                        } else {
                                            menuJob?.cancel()
                                            selectedIds = emptySet()
                                            actionsOpen = false
                                            actionsPop = null
                                            editingId = null
                                            contextMenu = null
                                        }
                                    }
                                    break
                                }

                                if (multiTouch || longPressed) continue

                                val p = pressed.first()
                                if (p.isConsumed && dragMode == 0) continue
                                val curScreen =
                                    BoardPoint(
                                        p.position.x / density.toDouble(),
                                        p.position.y / density.toDouble(),
                                    )
                                val dxScreen = curScreen.x - startScreen.x
                                val dyScreen = curScreen.y - startScreen.y

                                if (dragMode == 0 && hypot(dxScreen, dyScreen) >= BOARD_DRAG_THRESHOLD_DP) {
                                    if (hitItem != null && hitId != null) {
                                        val effectiveSelectedIds =
                                            if (hitId !in latestSelectedIds) {
                                                selectedIds = setOf(hitId)
                                                actionsOpen = false
                                                setOf(hitId)
                                            } else {
                                                latestSelectedIds
                                            }
                                        if (itemLocked(hitItem)) {
                                            continue
                                        }
                                        val curById = latestItemsById
                                        val unlockedIds =
                                            effectiveSelectedIds.filter { id ->
                                                val it = curById[id]
                                                it != null && !itemLocked(it)
                                            }
                                        if (unlockedIds.isEmpty()) continue
                                        val movingIds = withSectionContents(unlockedIds, latestActiveItems)
                                        val movingSet = movingIds.toSet()
                                        dragFrames0 =
                                            movingIds.mapNotNull { id ->
                                                curById[id]?.let { id to resolvedFrameForDisplay(it, emptyMap(), latestMeasuredTextSizes) }
                                            }.toMap()
                                        dragBox0 = groupBounds(dragFrames0.values.toList())
                                        dragOthers =
                                            latestVisibleItems
                                                .filter { it.s("id") !in movingSet && itemContentObj(it).s("type") != "stroke" }
                                                .map { frameBounds(resolvedFrameForDisplay(it, emptyMap(), latestMeasuredTextSizes)) }
                                        menuJob?.cancel()
                                        gestureActive = true
                                        dragMode = 1
                                    } else {
                                        menuJob?.cancel()
                                        selectedIds = emptySet()
                                        actionsOpen = false
                                        actionsPop = null
                                        dragMode = 2
                                    }
                                }

                                if (dragMode == 1) {
                                    p.consume()
                                    val curWorld = toWorld(curScreen, latestView)
                                    var dx = curWorld.x - startWorld.x
                                    var dy = curWorld.y - startWorld.y
                                    var guides = emptyList<SnapGuide>()
                                    val box0 = dragBox0
                                    if (latestSnapOn && dragOthers.isNotEmpty() && box0 != null) {
                                        val movedBox = box0.copy(x = box0.x + dx, y = box0.y + dy)
                                        val snap = snapToGuides(movedBox, dragOthers, 6.0 / latestView.k, 240.0 / latestView.k)
                                        dx += snap.dx
                                        dy += snap.dy
                                        guides = snap.guides
                                    }
                                    val nextFrames = LinkedHashMap<String, BoardFrame>(dragFrames0.size)
                                    for ((id, f0) in dragFrames0) {
                                        nextFrames[id] = f0.copy(x = boardJsRound(f0.x + dx), y = boardJsRound(f0.y + dy))
                                    }
                                    liveFrames = nextFrames
                                    liveGuides = guides
                                } else if (dragMode == 2) {
                                    p.consume()
                                    initializedView = true
                                    view = view0.copy(x = view0.x + dxScreen, y = view0.y + dyScreen)
                                }
                            }
                        }
                    }
        ) {
            BoardCanvasBackground(
                view = view,
                palette = palette,
                modifier = Modifier.fillMaxSize(),
            )

            CompositionLocalProvider(
                LocalDensity provides remember(density) { boardWorldDensity(density) },
                LocalBoardMapDetail provides (view.k >= 0.4),
            ) {
                Box(
                    modifier =
                        Modifier.fillMaxSize()
                            .graphicsLayer {
                                transformOrigin = TransformOrigin(0f, 0f)
                                translationX = (view.x * density).toFloat()
                                translationY = (view.y * density).toFloat()
                                scaleX = view.k.toFloat()
                                scaleY = view.k.toFloat()
                            }
                ) {
                    Layout(
                        content = {
                            visibleItems.forEachIndexed { index, item ->
                                val itemId = item.s("id")
                                key(itemId) {
                                    Box(modifier = Modifier.zIndex(index.toFloat())) {
                                        BoardItemView(
                                            item = item,
                                            store = store,
                                            snapshot = store.snapshot,
                                            tripId = tripId,
                                            zoom = view.k.toFloat(),
                                            designColors = designColors,
                                            playingGifIds = playingGifIds,
                                            eligibleGifIds = eligibleGifIds,
                                            reducedMotion = palette.reducedMotion,
                                            onManualPlayGif = { id -> manualPlayGifs = manualPlayGifs + id },
                                            onOneShotGifComplete = { id -> manualPlayGifs = manualPlayGifs - id },
                                            galleryIndex = galleryIndices[itemId] ?: 0,
                                            onGalleryIndexChange = { nextIdx ->
                                                galleryIndices = galleryIndices + (itemId to nextIdx)
                                            },
                                            onGalleryAddImages = { launchGalleryPicker(targetItemId = itemId) },
                                            selected = itemId in selectedIds,
                                            peerSelection = peerSelections[itemId],
                                            marqueeActive = tool != BoardTool.SELECT,
                                            onTodoToggle = { nextContent ->
                                                applyPatches(listOf(itemId to obj("content" to nextContent)))
                                            },
                                            onNoteChecklistToggle = { blockIdx ->
                                                val latest = itemsById[itemId] ?: item
                                                val nextContent = toggleNoteChecklistBlock(itemContentObj(latest), blockIdx)
                                                if (nextContent != null) {
                                                    applyPatches(listOf(itemId to obj("content" to nextContent)))
                                                }
                                            },
                                            onTextMeasure = { measured ->
                                                val prev = measuredTextSizes[itemId]
                                                if (prev == null || abs(prev.w - measured.w) > 0.5 || abs(prev.h - measured.h) > 0.5) {
                                                    measuredTextSizes = measuredTextSizes + (itemId to measured)
                                                }
                                            },
                                            a11yActions = buildA11yActions(item),
                                            onA11yClick = {
                                                if (tool == BoardTool.ERASER &&
                                                    itemContentObj(item).s("type") == "stroke" &&
                                                    !itemLocked(item)
                                                ) {
                                                    deleteItems(listOf(itemId), showDeleteToast = false, record = true)
                                                } else if (itemId in selectedIds) {
                                                    actionsPop = null
                                                    actionsOpen = !actionsOpen
                                                } else {
                                                    selectedIds = setOf(itemId)
                                                    actionsOpen = false
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                        },
                    ) { measurables, _ ->
                        val unconstrained = Constraints()
                        val placeables = measurables.map { it.measure(unconstrained) }
                        layout(1, 1) {
                            placeables.forEachIndexed { index, placeable ->
                                val f = itemFrameRect(visibleItems[index])
                                placeable.place(
                                    x = (f.x * density).roundToInt(),
                                    y = (f.y * density).roundToInt(),
                                    zIndex = index.toFloat(),
                                )
                            }
                        }
                    }

                    uploads.forEach { u ->
                        key(u.id) {
                            val uFrame = u.frame
                            val isFailed = u.status == "failed"
                            val bgColor =
                                if (palette.reducedTransparency) designColors.surface
                                else designColors.surface.copy(alpha = 0.88f)
                            val borderColor = if (isFailed) palette.danger else palette.border
                            Box(
                                modifier =
                                    Modifier.zIndex(99990f)
                                        .layout { measurable, _ ->
                                            val wPx = max(1, (uFrame.w * density).roundToInt())
                                            val hPx = max(1, (uFrame.h * density).roundToInt())
                                            val placeable = measurable.measure(Constraints.fixed(wPx, hPx))
                                            layout(1, 1) {
                                                placeable.place(
                                                    x = (uFrame.x * density).roundToInt(),
                                                    y = (uFrame.y * density).roundToInt(),
                                                )
                                            }
                                        }
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(bgColor, RoundedCornerShape(12.dp))
                                        .border(1.5.dp, borderColor, RoundedCornerShape(12.dp))
                                        .padding(10.dp)
                                        .semantics {
                                            testTag =
                                                if (isFailed) "board-upload-placeholder-failed"
                                                else "board-upload-placeholder"
                                        },
                                contentAlignment = Alignment.Center,
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    if (!isFailed) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(26.dp),
                                            strokeWidth = 2.5.dp,
                                            color = palette.primary,
                                        )
                                        Text(
                                            text = u.message.ifBlank { "正在上传…" },
                                            color = palette.muted,
                                            fontSize = 12.sp,
                                        )
                                    } else {
                                        Text(
                                            text = "上传失败 · ${u.message}",
                                            color = palette.danger,
                                            fontSize = 12.sp,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            if (u.retrySource != null) {
                                                OutlinedButton(
                                                    onClick = { startImageUpload(u.retrySource, u, null) },
                                                    modifier = Modifier.height(30.dp).semantics { testTag = "board-upload-retry" },
                                                ) {
                                                    Text("重试", fontSize = 12.sp)
                                                }
                                            }
                                            OutlinedButton(
                                                onClick = { uploads = uploads.filterNot { it.id == u.id } },
                                                colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.danger),
                                                modifier = Modifier.height(30.dp).semantics { testTag = "board-upload-remove" },
                                            ) {
                                                Text("移除", fontSize = 12.sp)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    val activeDraft = draftStroke
                    if (activeDraft != null) {
                        BoardDraftStrokeLayer(
                            draft = activeDraft,
                            designColors = designColors,
                            dark = palette.dark,
                        )
                    }
                }
            }
        }

        // Selection boxes, handles, marquee, and snap guides in screen coordinates
        BoardOverlays(
            view = view,
            selectedItems = selectedItems,
            activeItems = allActiveItems,
            liveFrames = liveFrames,
            measuredTextSizes = measuredTextSizes,
            sectionHints = sectionHints,
            marqueeRect = marqueeRect,
            guides = liveGuides,
            dimLabel = dimLabel,
            groupAngleLabel = liveGroupAngleLabel,
            editingId = editingId,
            gestureActive = gestureActive,
            handlesEnabled = tool == BoardTool.SELECT,
            designColors = designColors,
            palette = palette,
            stageCoordsProvider = { stageCoords },
            onSingleHandleDragStart = { itemId, anchor -> startSingleHandleGesture(itemId, anchor) },
            onGroupHandleDragStart = { anchor -> startGroupHandleGesture(anchor) },
            onHandleDragMove = { worldPt -> updateHandleGesture(worldPt) },
            onHandleDragEnd = { endHandleGesture() },
            onHandleDragCancel = { cancelHandleGesture() },
        )

        val activeRing = eraserRing
        if (activeRing != null && tool == BoardTool.ERASER) {
            BoardEraserRingOverlay(
                ring = activeRing,
                palette = palette,
            )
        }

        if (loading && allActiveItems.isEmpty()) {
            CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center),
                color = palette.primary,
            )
        } else if (!loading && sortedRenderItems.isEmpty()) {
            Surface(
                modifier = Modifier.align(Alignment.Center).padding(24.dp),
                shape = RoundedCornerShape(16.dp),
                color = palette.elevated.copy(alpha = 0.9f),
                border = BorderStroke(1.dp, palette.border),
            ) {
                Text(
                    text = "点下方「贴纸」或「文字」开始创作",
                    color = palette.muted,
                    fontSize = 14.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }
        }

        // Action Bar + Pop-up + Arrange Rail (shown when selected item is tapped again)
        if (selectedItems.isNotEmpty() && actionsOpen && !gestureActive && editingId == null && selectionBounds != null) {
            BoardActionsOverlay(
                items = selectedItems,
                selectionBoundsWorld = selectionBounds,
                view = view,
                stageSize = stageSize,
                activePop = actionsPop,
                onTogglePop = { pop -> actionsPop = pop },
                onEdit = { item -> openEditor(item) },
                onOpenTarget = { item -> openWidgetTarget(item) },
                onSchedulePlace = { item -> schedulePlaceDialogItem = item },
                onGalleryAdd = { item -> launchGalleryPicker(targetItemId = item.s("id")) },
                onSaveSticker = { item -> saveImageToStickers(item) },
                onColor = { colorId ->
                    val changes =
                        unlockedSelected
                            .filter { itemContentObj(it).s("type") in COLORABLE_TYPES }
                            .map { it ->
                                it.s("id") to obj("style" to itemStyleObj(it).copyJson().apply { put("color", colorId) })
                            }
                    applyPatches(changes)
                },
                onStyleVariant = { variantId ->
                    val changes =
                        unlockedSelected
                            .filter { boardVariantsFor(it) != null }
                            .map { it ->
                                it.s("id") to obj("style" to itemStyleObj(it).copyJson().apply { put("variant", variantId) })
                            }
                    applyPatches(changes)
                },
                onFrameStyle = { frameStyleId ->
                    val changes =
                        unlockedSelected
                            .filter { framesFor(it) != null }
                            .map { it ->
                                val st = itemStyleObj(it).copyJson().apply { put("frameStyle", frameStyleId) }
                                val patch = obj("style" to st)
                                if (itemContentObj(it).s("type") == "gallery") {
                                    val f0 = itemBoardFrameWithRotation(it)
                                    val sz = galleryFrameSize(f0.w, st.s("ratio").ifBlank { "4:3" }, frameStyleId)
                                    patch.put("frame", f0.copy(w = sz.w, h = sz.h).toJson())
                                }
                                it.s("id") to patch
                            }
                    applyPatches(changes)
                },
                onMapStyle = { lookId ->
                    val changes =
                        unlockedSelected
                            .filter(::isMapWidget)
                            .map { it ->
                                it.s("id") to obj("style" to itemStyleObj(it).copyJson().apply { put("mapStyle", lookId) })
                            }
                    applyPatches(changes)
                },
                onAlign = { mode ->
                    val frames =
                        unlockedSelected.associate {
                            it.s("id") to resolvedFrameForDisplay(it, emptyMap(), measuredTextSizes)
                        }
                    val aligned = alignFrames(frames, mode)
                    applyPatches(aligned.entries.map { (id, f) -> id to obj("frame" to f.toJson()) })
                },
                onWrapSection = { wrapInSection(selectedItems) },
                onFront = { applyPatches(bringToFrontChanges(selectedItems, allActiveItems)) },
                onBack = { applyPatches(sendToBackChanges(selectedItems, allActiveItems)) },
                onDuplicate = { duplicateItems(selectedItems) },
                onToggleLock = { applyPatches(toggleLockChanges(selectedItems)) },
                onDelete = { deleteItems(selectedItems.map { it.s("id") }) },
                designColors = designColors,
                palette = palette,
            )
        }

        // Top-left board title chip -> BoardSwitcherSheet
        Surface(
            modifier =
                Modifier.align(Alignment.TopStart)
                    .padding(start = 14.dp, top = 10.dp)
                    .clickable {
                        switcherRenamingBoardId = null
                        switcherOpen = true
                    }
                    .semantics {
                        testTag = "board-title-chip"
                        contentDescription = "当前白板：$boardTitle，切换或管理白板"
                    },
            shape = RoundedCornerShape(999.dp),
            color = palette.elevated.copy(alpha = if (palette.reducedTransparency) 1f else 0.92f),
            border = BorderStroke(1.dp, palette.border),
            shadowElevation = if (palette.reducedTransparency) 0.dp else 3.dp,
        ) {
            Row(
                modifier = Modifier.height(40.dp).padding(start = 14.dp, end = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    Icons.AutoMirrored.Outlined.StickyNote2,
                    contentDescription = null,
                    tint = palette.primary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = boardTitle,
                    color = palette.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(
                    Icons.Outlined.KeyboardArrowDown,
                    contentDescription = null,
                    tint = palette.muted,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        // Top-right more menu (全选 / 适应全板; 最近删除已合并至白板切换菜单)
        Box(
            modifier =
                Modifier.align(Alignment.TopEnd)
                    .padding(end = 14.dp, top = 10.dp),
        ) {
            Surface(
                modifier = Modifier.semantics { testTag = "board-more-btn" },
                shape = RoundedCornerShape(999.dp),
                color = palette.elevated.copy(alpha = if (palette.reducedTransparency) 1f else 0.92f),
                border = BorderStroke(1.dp, palette.border),
                shadowElevation = if (palette.reducedTransparency) 0.dp else 3.dp,
            ) {
                IconButton(
                    onClick = { moreMenuOpen = true },
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(Icons.Outlined.MoreHoriz, contentDescription = "白板更多操作", tint = palette.text)
                }
            }
            DropdownMenu(
                expanded = moreMenuOpen,
                onDismissRequest = { moreMenuOpen = false },
            ) {
                DropdownMenuItem(
                    text = { Text("全选") },
                    enabled = allActiveItems.isNotEmpty(),
                    onClick = {
                        moreMenuOpen = false
                        selectAllItems()
                    },
                    modifier = Modifier.semantics { testTag = "board-more-select-all" },
                )
                DropdownMenuItem(
                    text = { Text("适应全板") },
                    enabled = allActiveItems.isNotEmpty(),
                    onClick = {
                        moreMenuOpen = false
                        fitContent()
                    },
                    modifier = Modifier.semantics { testTag = "board-more-fit" },
                )
            }
        }

        // Toast banner (5s delete undo + info notices)
        val activeToast = toast
        if (activeToast != null) {
            Surface(
                modifier =
                    Modifier.align(Alignment.BottomCenter)
                        .padding(bottom = 112.dp, start = 16.dp, end = 16.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                        )
                        .semantics { testTag = "board-toast-banner" },
                shape = RoundedCornerShape(999.dp),
                color = palette.text,
                shadowElevation = 6.dp,
            ) {
                Row(
                    modifier = Modifier.padding(start = 16.dp, end = if (activeToast.undoIds.isNotEmpty()) 6.dp else 16.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = activeToast.message,
                        color = palette.page,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    if (activeToast.undoIds.isNotEmpty()) {
                        TextButton(
                            onClick = {
                                val idsToRestore = activeToast.undoIds
                                toast = null
                                restoreItems(idsToRestore)
                            },
                            modifier = Modifier.height(32.dp).semantics { testTag = "board-toast-undo" },
                        ) {
                            Text("撤销", color = designColors.noteYellow, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                    }
                }
            }
        }

        // Bottom HUD: Zoom + Snap pill, draw options pill, and Editing Toolbar
        Column(
            modifier =
                Modifier.align(Alignment.BottomCenter)
                    .padding(bottom = 10.dp, start = 10.dp, end = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BoardZoomAndSnapPill(
                zoomK = view.k,
                snapOn = snapOn,
                onZoomOut = { zoomBy(1.0 / BOARD_ZOOM_STEP) },
                onToggleZoom = ::toggleZoom,
                onZoomIn = { zoomBy(BOARD_ZOOM_STEP) },
                onZoom100 = ::zoomTo100,
                onToggleSnap = ::toggleSnap,
                onFitContent = ::fitContent,
                palette = palette,
            )
            BoardDrawOptionsPill(
                activeTool = tool,
                penColor = penColor,
                penSize = penSize,
                hlColor = hlColor,
                onChangePenColor = { penColor = it },
                onChangePenSize = { penSize = it },
                onChangeHlColor = { hlColor = it },
                designColors = designColors,
                palette = palette,
            )
            BoardToolbar(
                activeTool = tool,
                panelOpen = panelOpen,
                canUndo = historyVersion >= 0 && history.canUndo,
                canRedo = historyVersion >= 0 && history.canRedo,
                onSelectTool = { nextTool ->
                    tool = nextTool
                    if (nextTool != BoardTool.SELECT && nextTool != BoardTool.MARQUEE) {
                        selectedIds = emptySet()
                        actionsOpen = false
                        actionsPop = null
                    }
                },
                onTogglePanel = {
                    deletionsOpen = false
                    panelOpen = !panelOpen
                },
                onPickImages = { launchImagePicker(null) },
                onUndo = ::performUndo,
                onRedo = ::performRedo,
                palette = palette,
                penColor = penColor,
                hlColor = hlColor,
                designColors = designColors,
            )
        }
    }

    // Long-press context menu
    val activeContextMenu = contextMenu
    if (activeContextMenu != null) {
        BoardContextMenuSheet(
            state = activeContextMenu,
            selectedItems = selectedItems,
            hasActiveItems = allActiveItems.isNotEmpty(),
            onDismiss = { contextMenu = null },
            onAddSpecAt = { spec, worldPt -> createFromSpec(spec, worldPt) },
            onPickImagesAt = { worldPt -> launchImagePicker(worldPt) },
            onExportImage = ::startBoardExport,
            onSelectAll = ::selectAllItems,
            onFitContent = ::fitContent,
            onEdit = { item -> openEditor(item) },
            onGalleryAdd = { item -> launchGalleryPicker(targetItemId = item.s("id")) },
            onSaveSticker = { item -> saveImageToStickers(item) },
            onOpenTarget = { item -> openWidgetTarget(item) },
            onOpenLookPop = { pop ->
                menuJob?.cancel()
                actionsPop = pop
                actionsOpen = true
            },
            onDuplicate = { duplicateItems(selectedItems) },
            onFront = { applyPatches(bringToFrontChanges(selectedItems, allActiveItems)) },
            onBack = { applyPatches(sendToBackChanges(selectedItems, allActiveItems)) },
            onAlign = { mode ->
                val frames =
                    unlockedSelected.associate {
                        it.s("id") to resolvedFrameForDisplay(it, emptyMap(), measuredTextSizes)
                    }
                val aligned = alignFrames(frames, mode)
                applyPatches(aligned.entries.map { (id, f) -> id to obj("frame" to f.toJson()) })
            },
            onWrapSection = { wrapInSection(selectedItems) },
            onToggleLock = { applyPatches(toggleLockChanges(selectedItems)) },
            onDelete = { deleteItems(selectedItems.map { it.s("id") }) },
            palette = palette,
        )
    }

    // Sticker & Widget library sheet (Widget / Note / Emoji + My Stickers)
    if (panelOpen) {
        BoardStickerSheet(
            snapshot = store.snapshot,
            store = store,
            tripId = tripId,
            recentEmoji = recentEmoji,
            stickers = store.accountStickers(),
            stickerUploading = stickerUploadingCount > 0,
            onUploadSticker = ::launchStickerUploadPicker,
            onRemoveSticker = ::removeCustomSticker,
            onSelectSpec = { spec -> createFromSpec(spec, null) },
            onDismiss = { panelOpen = false },
            designColors = designColors,
            palette = palette,
        )
    }

    if (showImageSourceSheet) {
        BoardImageSourceSheet(
            onPickAlbum = {
                imageAlbumLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            onTakePhoto = {
                val granted =
                    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                        PackageManager.PERMISSION_GRANTED
                if (granted) startCameraCapture()
                else cameraPermLauncher.launch(Manifest.permission.CAMERA)
            },
            onDismiss = {
                showImageSourceSheet = false
            },
            palette = palette,
        )
    }

    // Place widget -> schedule to itinerary day picker dialog
    val schedulingPlaceItem = schedulePlaceDialogItem
    if (schedulingPlaceItem != null) {
        val snap = store.snapshot
        val selectableDays = widgetVisibleDays(snap) + widgetOutsideDays(snap)
        val placeModel = widgetModel(snap ?: JSONObject(), schedulingPlaceItem)
        BoardPlaceScheduleDayDialog(
            days = selectableDays,
            trip = snap?.optJSONObject("trip"),
            placeName = placeModel.s("name").ifEmpty { "地点" },
            onSelectDay = { dayId -> schedulePlaceToDay(schedulingPlaceItem, dayId) },
            onDismiss = { schedulePlaceDialogItem = null },
            palette = palette,
        )
    }

    // Recent deletions sheet (boards + items)
    if (deletionsOpen) {
        val currentUserId = store.user?.s("id")
        val allowRestoreBoard = canRestoreBoard(store.snapshot, currentUserId)
        BoardRecentDeletionsSheet(
            deletedItems = store.boardSync.deletedItems,
            onRestore = { id -> restoreItems(listOf(id)) },
            onDismiss = { deletionsOpen = false },
            palette = palette,
            deletedBoards = deletedBoardsList,
            canRestoreBoard = allowRestoreBoard,
            onRestoreBoard = { board ->
                val targetId = board.s("id")
                store.launch {
                    runCatching {
                        store.restoreBoard(targetId)
                        withContext(Dispatchers.Main) {
                            deletionsOpen = false
                            store.selectBoard(targetId)
                        }
                    }.onFailure { err ->
                        withContext(Dispatchers.Main) { showToast(err.message ?: "恢复白板失败，请稍后重试") }
                    }
                }
            },
        )
    }

    // Board switcher sheet
    if (switcherOpen) {
        val currentUserId = store.user?.s("id")
        val counts =
            remember(boards, boardId, allActiveItems.size) {
                boards.mapNotNull { b ->
                    val bid = b.s("id")
                    val cnt =
                        if (bid == boardId) allActiveItems.size
                        else store.boardSync.cachedActiveItemCount(tripId, bid)
                    cnt?.let { bid to it }
                }.toMap()
            }
        BoardSwitcherSheet(
            boards = boards,
            currentBoard = activeBoard,
            counts = counts,
            startRenaming = switcherRenamingBoardId == boardId,
            canCreate = canCreateBoard(store.objects()),
            canDelete = canDeleteBoard(store.snapshot, currentUserId),
            canExport = allActiveItems.isNotEmpty(),
            onDismiss = {
                switcherRenamingBoardId = null
                switcherOpen = false
            },
            onSwitch = { targetId ->
                switcherRenamingBoardId = null
                store.selectBoard(targetId)
            },
            onCreate = {
                if (!canCreateBoard(store.objects())) {
                    showToast(boardFullMessage("board"))
                    return@BoardSwitcherSheet
                }
                store.launch {
                    runCatching {
                        val newId = store.createBoard()
                        withContext(Dispatchers.Main) {
                            switcherRenamingBoardId = newId
                            switcherOpen = true
                            store.selectBoard(newId)
                        }
                    }.onFailure { err ->
                        withContext(Dispatchers.Main) { showToast(err.message ?: "新建白板失败，请稍后重试") }
                    }
                }
            },
            onRename = { board, newTitle ->
                store.launch {
                    runCatching {
                        store.patchBoard(board.s("id"), obj("title" to newTitle))
                    }.onFailure { err ->
                        withContext(Dispatchers.Main) { showToast(err.message ?: "重命名失败，请稍后重试") }
                    }
                }
            },
            onDelete = { board ->
                val deletingId = board.s("id")
                val deletingTitle = board.o("payload").s("title").ifBlank { DEFAULT_BOARD_TITLE }
                val neighbor = neighborBoardAfterDelete(boards, deletingId)
                store.launch {
                    runCatching {
                        store.deleteBoard(deletingId)
                        withContext(Dispatchers.Main) {
                            if (neighbor != null) store.selectBoard(neighbor.s("id"))
                            showToast("已删除白板「$deletingTitle」")
                        }
                    }.onFailure { err ->
                        withContext(Dispatchers.Main) { showToast(err.message ?: "删除白板失败，请稍后重试") }
                    }
                }
            },
            onOpenDeletions = {
                panelOpen = false
                deletionsOpen = true
            },
            onExport = ::startBoardExport,
            palette = palette,
        )
    }

    // Offscreen full-board host & progress / result dialogs for PNG export
    val activeExportPlan = exportPlan
    if (activeExportPlan != null) {
        BoardExportOffscreenHost(
            plan = activeExportPlan,
            store = store,
            snapshot = store.snapshot,
            tripId = tripId,
            designColors = designColors,
            palette = palette,
            galleryIndices = galleryIndices,
            graphicsLayer = exportGraphicsLayer,
        )
    }
    val activeExportProgress = exportProgress
    if (activeExportProgress != null) {
        BoardExportProgressDialog(
            progress = activeExportProgress.first,
            label = activeExportProgress.second,
            onCancel = { exportJob?.cancel() },
            palette = palette,
        )
    }
    val activeExportResult = exportResult
    if (activeExportResult != null) {
        BoardExportResultDialog(
            fileName = activeExportResult.fileName,
            width = activeExportResult.width,
            height = activeExportResult.height,
            onSaveToGallery = {
                scope.launch {
                    val saved =
                        withContext(Dispatchers.IO) {
                            savePngToGallery(context, activeExportResult.file, activeExportResult.fileName)
                        }
                    exportResult = null
                    showToast(if (saved.isSuccess) "已存入相册" else "存入相册失败：${saved.exceptionOrNull()?.message ?: "未知错误"}")
                }
            },
            onShare = {
                runCatching { shareExportedPng(context, activeExportResult.file) }
                    .onFailure { err -> showToast("分享失败：${err.message ?: "无可用分享应用"}") }
                exportResult = null
            },
            onDismiss = { exportResult = null },
            palette = palette,
        )
    }

    // Active object editor dialog / sheet
    val editingItem = editingId?.let { itemsById[it] }
    if (editingItem != null && editingItem.s("state") != "deleted") {
        val editId = editingItem.s("id")
        val editContent = itemContentObj(editingItem)
        when (editContent.s("type")) {
            "note" -> {
                BoardRichNoteEditDialog(
                    item = editingItem,
                    onCommit = { text, html, fontSize, tallerH ->
                        editingId = null
                        val patch = JSONObject()
                        if (text != editContent.s("text") || html != editContent.s("html")) {
                            patch.put("content", editContent.copyJson().apply {
                                put("text", text)
                                put("html", html)
                            })
                        }
                        val editStyle = itemStyleObj(editingItem)
                        val initialFontSize = editStyle.s("fontSize").ifBlank { "m" }
                        if (fontSize != initialFontSize) {
                            patch.put("style", editStyle.copyJson().apply { put("fontSize", fontSize) })
                        }
                        if (tallerH != null) {
                            patch.put("frame", itemBoardFrame(editingItem).copy(h = tallerH).toJson())
                        }
                        if (patch.length() > 0) applyPatches(listOf(editId to patch))
                    },
                    onDismiss = { editingId = null },
                    designColors = designColors,
                    palette = palette,
                )
            }
            "text" -> {
                BoardTextEditDialog(
                    item = editingItem,
                    onCommit = { text, newSize ->
                        editingId = null
                        if (text.trim().isEmpty()) {
                            history.popIfTopAdd(editId)
                            historyVersion += 1
                            deleteItems(listOf(editId), showDeleteToast = false, record = false)
                        } else {
                            val patch = JSONObject()
                            if (text != editContent.s("text")) {
                                patch.put("content", editContent.copyJson().apply { put("text", text) })
                            }
                            if (newSize != null) {
                                val f0 = itemBoardFrame(editingItem)
                                if (abs(f0.w - newSize.w) > 1.0 || abs(f0.h - newSize.h) > 1.0) {
                                    patch.put("frame", f0.copy(w = newSize.w, h = newSize.h).toJson())
                                }
                            }
                            if (patch.length() > 0) applyPatches(listOf(editId to patch))
                        }
                    },
                    onDismiss = { editingId = null },
                    palette = palette,
                )
            }
            "todo" -> {
                BoardTodoEditSheet(
                    item = editingItem,
                    onCommit = { nextContent, tallerH ->
                        editingId = null
                        val patch = JSONObject()
                        if (nextContent.toString() != editContent.toString()) {
                            patch.put("content", nextContent)
                        }
                        if (tallerH != null) {
                            patch.put("frame", itemBoardFrame(editingItem).copy(h = tallerH).toJson())
                        }
                        if (patch.length() > 0) applyPatches(listOf(editId to patch))
                    },
                    onDismiss = { editingId = null },
                    designColors = designColors,
                    palette = palette,
                )
            }
            "section" -> {
                BoardSectionRenameDialog(
                    item = editingItem,
                    onCommit = { title ->
                        editingId = null
                        if (title != editContent.s("title")) {
                            applyPatches(
                                listOf(
                                    editId to obj("content" to editContent.copyJson().apply { put("title", title) })
                                )
                            )
                        }
                    },
                    onDismiss = { editingId = null },
                    palette = palette,
                )
            }
            "gallery" -> {
                BoardGalleryEditSheet(
                    item = editingItem,
                    store = store,
                    tripId = tripId,
                    initialIndex = galleryIndices[editId] ?: 0,
                    onIndexChange = { nextIdx ->
                        galleryIndices = galleryIndices + (editId to nextIdx)
                    },
                    onCommitContent = { nextContent ->
                        applyPatches(listOf(editId to obj("content" to nextContent)))
                    },
                    onAddImages = { launchGalleryPicker(targetItemId = editId) },
                    onDismiss = { editingId = null },
                    designColors = designColors,
                    palette = palette,
                )
            }
        }
    }
}

@Composable
private fun BoardCanvasBackground(
    view: BoardViewport,
    palette: JourneyPalette,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val spec = boardDotGridSpec(view)
        val stepPx = (spec.stepDp * density).toFloat()
        if (stepPx <= 0.5f) return@Canvas
        val radius = (spec.radiusDp * density).toFloat()
        val dotColor = palette.text.copy(alpha = spec.alpha)
        val rawStartX = (spec.firstX * density).toFloat()
        val rawStartY = (spec.firstY * density).toFloat()
        val startX = if (rawStartX - stepPx >= -radius) rawStartX - stepPx else rawStartX
        val startY = if (rawStartY - stepPx >= -radius) rawStartY - stepPx else rawStartY
        var x = startX
        while (x <= size.width + radius) {
            var y = startY
            while (y <= size.height + radius) {
                drawCircle(dotColor, radius = radius, center = Offset(x, y))
                y += stepPx
            }
            x += stepPx
        }
    }
}
