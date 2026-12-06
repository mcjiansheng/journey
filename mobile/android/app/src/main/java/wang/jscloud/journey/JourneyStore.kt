package wang.jscloud.journey

import android.annotation.SuppressLint
import android.app.Application
import android.os.SystemClock
import android.util.AtomicFile
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

class JourneyStore(application: Application) : AndroidViewModel(application) {
    private val prefs =
        application.getSharedPreferences("journey-session-" + BuildConfig.BASE_URL.hashCode(), 0)
    private val cookies =
        SessionCookies(
            { prefs.getString("cookies", "[]")!! },
            { prefs.edit().putString("cookies", it).commit() },
        )
    val api = JourneyApi(BuildConfig.BASE_URL, cookies)
    private val mutex = Mutex()
    @Volatile private var foreground = true

    /** Live updates of the open trip (EventStream.kt); B1 and B8 subscribe here. */
    val events = TripEvents()
    private val changes = ChangeQueue()
    private val router =
        TripEventRouter(
            events,
            changes,
            openTrip = { tripId },
            schedule = this::launch,
            onChange = { _, change -> onRemoteTripChange(change.cursor, change.epoch) },
            log = ::trace,
        )
    private val stream =
        TripEventStream(
            api.client,
            BuildConfig.BASE_URL,
            viewModelScope,
            object : TripEventStream.Listener {
                override fun onEvent(tripId: String, event: ServerSentEvent) = router.dispatch(tripId, event)

                // Like sync.js, a refused stream or `revoked` re-reads the trip; refreshCurrent leaves it on 403/404/410.
                override fun onRefused(tripId: String, status: Int) = launch {
                    if (this@JourneyStore.tripId == tripId) reread()
                }
            },
            log = ::trace,
        )

    // Debug builds trace the live stream in logcat (tag JourneyEvents) for acceptance checks.
    @SuppressLint("LogNotTimber")
    private fun trace(message: String) {
        if (BuildConfig.DEBUG) android.util.Log.i("JourneyEvents", message)
    }

    fun setForeground(value: Boolean) {
        val resumed = !foreground && value
        foreground = value
        syncStream()
        if (!value) {
            launch { saveContext() }
        } else if (resumed && ready && user != null && !sessionExpired) {
            launch {
                ensureSession()
                sync()
                if (tripId == null) refreshTrips()
                else {
                    refreshCurrent()
                    if (boardSync.activeTripId == tripId && boardSync.activeBoardId != null) {
                        runCatching { boardSync.refreshActiveBoard() }
                    }
                }
            }
        }
    }

    var user by mutableStateOf<JSONObject?>(null)
        private set

    var ready by mutableStateOf(false)
        private set

    var sessionExpired by mutableStateOf(false)
        private set

    var trips by mutableStateOf<List<JSONObject>>(emptyList())
        private set

    var snapshot by mutableStateOf<JSONObject?>(null)
        private set

    var tripId by mutableStateOf<String?>(null)
        private set

    var status by mutableStateOf("正在连接")
        private set

    var error by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false)
        private set

    var page by mutableStateOf("行程")
    var highlightedActivity by mutableStateOf<String?>(null)
    var selectedDay by mutableStateOf<String?>(null)
    var focusedFavoriteId by mutableStateOf<String?>(null)
    var selectedBoardId by mutableStateOf<String?>(null)
    var boardNotice by mutableStateOf<String?>(null)
    var boardPeers by mutableStateOf<Map<String, Int>>(emptyMap())
    var staticMapAvailable by mutableStateOf(false)
        private set
    var pending by mutableStateOf<List<JSONObject>>(emptyList())
        private set

    val isForeground: Boolean
        get() = foreground

    fun presenceDeviceId(): String = deviceId

    private val cachedPresencesLock = Any()
    private val cachedTripPresences = LinkedHashMap<String, Pair<JSONObject, Long>>()

    init {
        events.onPresence { eventTripId, payload ->
            val currentTrip = tripId ?: return@onPresence
            if (eventTripId != currentTrip) return@onPresence
            val uid = payload.s("userId")
            val did = payload.s("deviceId")
            if (uid.isBlank() || did.isBlank()) return@onPresence
            val key = "$uid:$did"
            synchronized(cachedPresencesLock) {
                if (payload.optBoolean("leave", false)) {
                    cachedTripPresences.remove(key)
                } else {
                    cachedTripPresences[key] = payload.copyJson() to System.currentTimeMillis()
                }
            }
        }
    }

    fun cachedPresencesForBoard(boardId: String): List<Pair<JSONObject, Long>> {
        val cutoff = System.currentTimeMillis() - PRESENCE_TTL_MS
        synchronized(cachedPresencesLock) {
            cachedTripPresences.entries.removeIf { it.value.second < cutoff }
            return cachedTripPresences.values
                .filter { (payload, _) ->
                    val b = payload.s("boardId")
                    b.isBlank() || b == boardId
                }
        }
    }

    fun clearPresenceCache() {
        boardPeers = emptyMap()
        synchronized(cachedPresencesLock) { cachedTripPresences.clear() }
    }

    private var account = JSONObject()
    private val boardViewports = mutableMapOf<String, BoardViewport>()
    private var lease: JSONObject? = null
    private var leaseMono = 0L
    private var leaseWall = 0L
    private var uncertainty = 0L
    private var epoch = 0
    private val deviceId =
        prefs.getString("deviceId", null)
            ?: UUID.randomUUID().toString().also { prefs.edit().putString("deviceId", it).commit() }

    val boardSync =
        BoardSyncController(
            api = api,
            cache =
                FileBoardCacheStore {
                    val uid = user?.s("id")?.ifBlank { null } ?: "anon"
                    File(
                        getApplication<Application>().filesDir,
                        "board-cache-${BuildConfig.BASE_URL.hashCode()}-$uid",
                    )
                },
            enqueueMutation = { kind, objectId, objectType, patch, generation ->
                mutate(
                    kind = kind,
                    objectId = objectId,
                    objectType = objectType,
                    patch = patch,
                    generation = generation,
                )
            },
            currentUserId = { user?.s("id").orEmpty() },
        )

    init {
        launch {
            try {
                restore()
            } finally {
                ready = true
            }
        }
        viewModelScope.launch {
            while (true) {
                delay(12000)
                if (foreground && user != null && !sessionExpired)
                    this@JourneyStore.launch {
                        ensureSession()
                        sync()
                        val id = tripId
                        if (id == null) refreshTrips()
                        else {
                            // N2: the live stream re-reads the trip on every change; polling stays as
                            // its fallback, and also covers a notice whose re-read failed while the
                            // stream stayed up.
                            if (!stream.isLive(id) ||
                                changes.newest(id)?.isNewerThan(account.o("snapshots").optJSONObject(id)) == true
                            ) refreshCurrent()
                            // B1: the open board's items are not in the snapshot.
                            if (boardSync.activeTripId == id && boardSync.activeBoardId != null) {
                                runCatching { boardSync.refreshActiveBoard() }
                            }
                        }
                    }
            }
        }
    }

    private fun file(uid: String) =
        AtomicFile(
            File(
                getApplication<Application>().filesDir,
                "account-${BuildConfig.BASE_URL.hashCode()}-$uid.json",
            )
        )

    private fun readAccount(uid: String): JSONObject {
        val atomic = file(uid)
        if (!atomic.baseFile.exists() && !File(atomic.baseFile.path + ".bak").exists())
            return JSONObject()
        try {
            return JSONObject(atomic.openRead().bufferedReader().use { it.readText() })
        } catch (e: Exception) {
            throw IllegalStateException("本机旅程未能读取，原有修改已保留。请重新打开应用。", e)
        }
    }

    private fun persist() {
        val uid = user?.s("id") ?: return
        account.put("trips", JSONArray(trips))
        account.put("queue", JSONArray(pending))
        account.put("user", user)
        val atomic = file(uid)
        val output = atomic.startWrite()
        try {
            output.write(account.toString().toByteArray())
            atomic.finishWrite(output)
        } catch (e: Exception) {
            atomic.failWrite(output)
            throw e
        }
    }

    private fun installSession(s: JSONObject) {
        api.csrf = s.s("csrfToken")
        lease = null
        epoch++
        sessionExpired = false
        val nextUser = s.o("user")
        val nextAccount = readAccount(nextUser.s("id"))
        user = nextUser
        account = nextAccount
        trips = account.a("trips").rows()
        pending = account.a("queue").rows()
        tripId = null
        snapshot = null
        boardPeers = emptyMap()
        boardSync.resetActiveBoard()
        prefs.edit().putString("lastUser", user!!.s("id")).commit()
    }

    private suspend fun refreshConfig() {
        runCatching {
            val cfg = api.request("/api/config")
            staticMapAvailable = cfg.optBoolean("staticMap", false)
        }
    }

    private suspend fun restore() {
        refreshConfig()
        try {
            installSession(api.request("/api/session"))
            refreshTrips()
            acquireClock()
            sync()
            status = "已同步"
        } catch (e: ApiFailure) {
            if (e.status != 401) {
                prefs.getString("lastUser", null)?.let { uid ->
                    account = readAccount(uid)
                    if (account.has("user")) {
                        user = account.o("user")
                        trips = account.a("trips").rows()
                        pending = account.a("queue").rows()
                    }
                }
                status = "离线"
            } else status = "请登录"
        }
        ready = true
    }

    fun launch(task: suspend () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            mutex.withLock {
                try {
                    task()
                } catch (e: Exception) {
                    if (e is ApiFailure && e.status == 401) sessionExpired = true
                    error = e.message ?: "操作失败"
                    status = if (e is ApiFailure && e.code == "NETWORK") "离线" else "需要处理"
                } finally {
                    syncStream()
                }
            }
        }
    }

    fun action(task: suspend () -> Unit) {
        if (busy) return
        busy = true
        launch {
            try {
                task()
            } finally {
                busy = false
            }
        }
    }

    suspend fun login(identifier: String, password: String, name: String, register: Boolean) {
        val body =
            obj("identifier" to identifier, "password" to password).apply {
                if (register) put("displayName", name)
            }
        installSession(
            api.request(if (register) "/api/auth/register" else "/api/auth/login", "POST", body)
        )
        refreshConfig()
        persist()
        refreshTrips()
        acquireClock()
        sync()
    }

    suspend fun logout() {
        try {
            api.request("/api/auth/logout", "POST")
        } catch (e: ApiFailure) {
            if (e.status != 401) throw e
        }
        persist()
        epoch++
        user = null
        trips = emptyList()
        pending = emptyList()
        tripId = null
        snapshot = null
        boardPeers = emptyMap()
        boardSync.resetActiveBoard()
        lease = null
        api.csrf = ""
        cookies.clear()
        prefs.edit().remove("lastUser").commit()
    }

    suspend fun refreshTrips() {
        val r = api.request("/api/trips")
        trips = r.a("trips").rows()
        persist()
        status = "已同步"
    }

    suspend fun openTrip(id: String) {
        clearPresenceCache()
        tripId = id
        selectedDay = null
        val context = account.o("contexts").o(id)
        page =
            when (context.s("page", "itinerary")) {
                "map" -> "地图"
                "board" -> "白板"
                "ledger" -> "费用"
                "settings" -> "旅程设置"
                else -> "行程"
            }
        selectedDay = context.s("dayId").ifBlank { null }
        val boardCtx = context.o("board")
        selectedBoardId = boardCtx.s("boardId").ifBlank { null }
        boardViewports.clear()
        val savedViewports = boardCtx.o("viewports")
        savedViewports.keys().forEach { bid ->
            parseBoardViewport(savedViewports.optJSONObject(bid))?.let { vp ->
                boardViewports["$id:$bid"] = vp
            }
        }
        boardSync.resetActiveBoard()
        snapshot = account.o("snapshots").optJSONObject(id)?.let { overlay(it) }
        refreshCurrent()
        api.request("/api/navigation", "PUT", obj("lastTripId" to id))
    }

    fun home() {
        clearPresenceCache()
        launch {
            saveContext()
            boardSync.resetActiveBoard()
            selectedBoardId = null
            tripId = null
            snapshot = null
        }
    }

    private fun saveContext() {
        val id = tripId ?: return
        val c = account.o("contexts")
        val existing = c.optJSONObject(id)?.copyJson() ?: JSONObject()
        existing.put(
            "page",
            when (page) {
                "地图" -> "map"
                "白板" -> "board"
                "费用" -> "ledger"
                "旅程设置" -> "settings"
                else -> "itinerary"
            },
        )
        existing.put("dayId", selectedDay ?: JSONObject.NULL)
        val boardCtx = existing.optJSONObject("board")?.copyJson() ?: JSONObject()
        boardCtx.put("boardId", selectedBoardId ?: JSONObject.NULL)
        existing.put("board", boardCtx)
        c.put(id, existing)
        account.put("contexts", c)
        persist()
    }

    suspend fun refreshCurrent() {
        val id = tripId ?: return
        try {
            val s = api.request("/api/trips/$id")
            storeSnapshot(id, s)
            status = if (pending.isEmpty()) "已同步" else "有待上传修改"
        } catch (e: ApiFailure) {
            if (e.status == 401) status = "请重新登录"
            if (e.status == 403 || e.status == 404 || e.status == 410)
                closeTrip(id, purged = e.status == 410 || e.code == "TRIP_PURGED")
            throw e
        }
    }

    /**
     * Port of accessFailure in sync.js: a trip that can no longer be read leaves the list and, if
     * open, closes. Only a purged trip also drops its local copy and queued changes.
     */
    private fun closeTrip(id: String, purged: Boolean) {
        if (purged) {
            account.o("snapshots").remove(id)
            account.o("contexts").remove(id)
            account.o("drafts").remove(id)
            pending = pending.filter { it.s("tripId") != id }
            boardSync.clearTripCache(id)
        }
        trips = trips.filter { it.s("id") != id }
        if (tripId == id) {
            if (boardSync.activeTripId == id) boardSync.resetActiveBoard()
            tripId = null
            snapshot = null
        }
        persist()
    }

    /** Keeps one live stream for the open trip while the app is in the foreground. */
    private fun syncStream() {
        val id = tripId
        if (foreground && id != null && user != null && !sessionExpired) stream.connect(id)
        else stream.disconnect()
    }

    /** A stream-triggered re-read; as in sync.js a lost connection is a state, not an error. */
    private suspend fun reread() {
        try {
            refreshCurrent()
        } catch (e: ApiFailure) {
            if (e.code != "NETWORK") throw e
            status = "离线"
        }
    }

    override fun onCleared() {
        stream.disconnect()
        super.onCleared()
    }

    private fun storeSnapshot(id: String, s: JSONObject) {
        account.put("snapshots", account.o("snapshots").put(id, s))
        if (id == tripId) snapshot = overlay(s)
        persist()
    }

    fun objects(kind: String? = null) =
        snapshot?.a("objects")?.rows()?.filter { kind == null || it.s("kind") == kind }
            ?: emptyList()

    fun boards(): List<JSONObject> = activeBoards(objects())

    fun deletedBoards(): List<JSONObject> = deletedBoards(objects())

    fun boardViewport(boardId: String): BoardViewport? {
        val id = tripId ?: return null
        return boardViewports["$id:$boardId"]
    }

    fun saveBoardViewport(
        boardId: String,
        viewport: BoardViewport,
        targetTripId: String? = tripId,
    ) {
        val id = targetTripId ?: return
        val roundedK = kotlin.math.round(viewport.k * 1000.0) / 1000.0
        val normalized =
            BoardViewport(
                x = kotlin.math.round(viewport.x),
                y = kotlin.math.round(viewport.y),
                k = roundedK,
            )
        val key = "$id:$boardId"
        if (boardViewports[key] == normalized) return
        boardViewports[key] = normalized
        launch {
            val c = account.o("contexts")
            val tripCtx = c.o(id)
            val boardCtx = tripCtx.o("board")
            val viewports = boardCtx.o("viewports")
            viewports.put(
                boardId,
                obj(
                    "x" to normalized.x.toInt(),
                    "y" to normalized.y.toInt(),
                    "k" to normalized.k,
                ),
            )
            boardCtx.put("viewports", viewports)
            tripCtx.put("board", boardCtx)
            c.put(id, tripCtx)
            account.put("contexts", c)
            persist()
        }
    }

    suspend fun ensureDefaultBoard() {
        val s = snapshot ?: return
        if (boards().isNotEmpty()) return
        val hasDefault =
            s.a("objects").rows().any { it.s("kind") == "board" && it.s("id") == DEFAULT_BOARD_ID }
        if (hasDefault) return
        mutate(
            kind = "create",
            objectId = DEFAULT_BOARD_ID,
            objectType = "board",
            patch = obj("title" to DEFAULT_BOARD_TITLE),
        )
    }

    suspend fun openBoard(preferredBoardId: String? = null) {
        val id = tripId ?: return
        val targetBoardId = resolveBoardId(snapshot, preferredBoardId)
        boardSync.openBoard(id, targetBoardId)
    }

    suspend fun refreshBoard(forceFull: Boolean = false) {
        if (tripId == null) return
        boardSync.refreshActiveBoard(forceFull)
    }

    suspend fun createBoard(
        title: String? = null,
        background: String = DEFAULT_BOARD_BACKGROUND,
    ): String {
        val list = boards()
        val id = UUID.randomUUID().toString()
        val resolvedTitle = title?.trim()?.takeIf { it.isNotEmpty() } ?: "白板 ${list.size + 1}"
        val resolvedBg = if (background in BOARD_BACKGROUNDS) background else DEFAULT_BOARD_BACKGROUND
        mutate(
            kind = "create",
            objectId = id,
            objectType = "board",
            patch =
                obj(
                    "title" to resolvedTitle,
                    "order" to nextBoardOrder(objects()),
                    "background" to resolvedBg,
                ),
        )
        return id
    }

    suspend fun patchBoard(boardId: String, patch: JSONObject) {
        mutate(kind = "patch", objectId = boardId, objectType = "board", patch = patch)
    }

    suspend fun deleteBoard(boardId: String) {
        val target = boards().find { it.s("id") == boardId } ?: return
        mutate(
            kind = "delete",
            objectId = boardId,
            objectType = "board",
            generation = target.optInt("generation", 0),
        )
    }

    suspend fun restoreBoard(boardId: String) {
        val target = deletedBoards().find { it.s("id") == boardId } ?: return
        mutate(
            kind = "restore",
            objectId = boardId,
            objectType = "board",
            generation = target.optInt("generation", 0),
        )
    }

    fun selectBoard(boardId: String) {
        if (selectedBoardId == boardId) return
        selectedBoardId = boardId
        launch { saveContext() }
    }

    fun pinWidgetToBoard(content: JSONObject, size: String = "M") {
        val tid = tripId ?: return
        val currentBoards = boards()
        val (targetBoardId, patch) = buildPinnedWidgetPatch(currentBoards, content, size)
        selectedBoardId = targetBoardId
        boardNotice = "已贴到白板"
        page = "白板"
        val itemId = UUID.randomUUID().toString()
        launch {
            if (currentBoards.isEmpty()) {
                ensureDefaultBoard()
            }
            boardSync.appendPinnedItem(tid, targetBoardId, itemId, patch)
            saveContext()
        }
    }

    /**
     * The trip's `change` notice (N2 calls this through [TripEventRouter]): re-read the trip past
     * the stored snapshot and pull the open board's items on every notice ([applyTripChange]).
     * Without an epoch (a caller that only knows something changed) it always re-reads.
     */
    suspend fun onRemoteTripChange(noticeCursor: Long? = null, noticeEpoch: Long? = null) {
        val id = tripId ?: return
        val change = noticeEpoch?.let { TripChange(noticeCursor, it) }
        applyTripChange(
            change,
            account.o("snapshots").optJSONObject(id),
            reread = {
                trace("reread for ${change ?: "change"}")
                reread()
            },
            boardOpen = { tripId == id && boardSync.activeTripId == id && boardSync.activeBoardId != null },
            pullBoard = {
                val board = boardSync.activeBoardId
                val before = boardSync.cursor
                // Like the poll and resume (B1), a failed pull waits for the next notice or poll.
                runCatching { boardSync.refreshActiveBoard() }
                    .onSuccess { trace("board pull $board cursor $before→${boardSync.cursor}") }
                    .onFailure { trace("board pull $board failed: ${it.message}") }
            },
        )
    }

    private fun overlay(s: JSONObject): JSONObject =
        projectSnapshot(s, pending, user?.s("id").orEmpty())

    private suspend fun acquireClock() {
        val start = SystemClock.elapsedRealtime()
        val wall = System.currentTimeMillis()
        val r = api.request("/api/clock", "POST", obj("deviceId" to deviceId))
        val end = SystemClock.elapsedRealtime()
        lease = r
        leaseMono = (start + end) / 2
        leaseWall = wall + (end - start) / 2
        uncertainty = (end - start) / 2 + 2
    }

    private fun clock(): JSONObject {
        val l =
            lease
                ?: return obj(
                    "leaseId" to "unavailable",
                    "elapsedMs" to 0,
                    "uncertaintyMs" to 0,
                    "uncertain" to true,
                )
        val elapsed = (SystemClock.elapsedRealtime() - leaseMono).coerceAtLeast(0)
        val uncertain =
            kotlin.math.abs((System.currentTimeMillis() - leaseWall) - elapsed) > 2000 ||
                l.optLong("serverTime") + elapsed > l.optLong("expiresAt")
        return obj(
                "leaseId" to l.s("leaseId"),
                "elapsedMs" to elapsed,
                "uncertaintyMs" to (uncertainty + kotlin.math.ceil(elapsed * 0.00005).toLong()),
            )
            .apply { if (uncertain) put("uncertain", true) }
    }

    suspend fun mutate(
        kind: String,
        objectId: String = UUID.randomUUID().toString(),
        objectType: String? = null,
        patch: JSONObject? = null,
        generation: Int? = null,
        expression: JSONObject? = null,
        clearDraft: String? = null,
    ) {
        val id = tripId ?: throw IllegalStateException("请先打开旅程")
        val op =
            obj(
                    "id" to UUID.randomUUID().toString(),
                    "objectId" to objectId,
                    "kind" to kind,
                    "clock" to clock(),
                )
                .apply {
                    if (objectType != null) put("objectType", objectType)
                    if (patch != null) put("patch", patch)
                    if (generation != null) put("generation", generation)
                    if (expression != null) put("expression", expression)
                }
        val summary =
            when (objectType) {
                "board" -> patch?.s("title")?.ifBlank { null } ?: "白板修改"
                "boardItem" -> "白板贴纸"
                else -> patch?.s("title")?.ifBlank { null } ?: "旅程修改"
            }
        val candidate =
            pending +
                obj(
                    "tripId" to id,
                    "operation" to op,
                    "summary" to summary,
                )
        val previous = pending
        val previousAccount = account.copyJson()
        pending = candidate
        if (clearDraft != null) account.o("drafts").o(id).remove(clearDraft)
        try {
            persist()
        } catch (e: Exception) {
            pending = previous
            account = previousAccount
            throw e
        }
        account.o("snapshots").optJSONObject(id)?.let { snapshot = overlay(it) }
        status = "有待上传修改"
        launch { sync() }
    }

    private suspend fun sync() {
        if (user == null) return
        val paused = mutableSetOf<String>()
        val syncedBoardTrips = mutableSetOf<String>()
        for (q in pending.toList()) {
            val id = q.s("tripId")
            if (id in paused) continue
            if (q.s("blocked").isNotEmpty()) {
                paused.add(id)
                continue
            }
            if (q.o("operation").o("clock").optBoolean("uncertain") && !q.optBoolean("unknown")) {
                q.put("blocked", "CLOCK_UNCERTAIN")
                paused.add(id)
                persist()
                continue
            }
            try {
                val op = q.o("operation")
                val isBoardItemOp =
                    op.s("objectType") == "boardItem" || boardSync.hasItem(op.s("objectId"))
                val r = api.request("/api/trips/$id/operations", "POST", op)
                val receipt = r.o("receipt")
                if (receipt.s("operationId") != op.s("id") || (!isBoardItemOp && !r.has("snapshot")))
                    throw ApiFailure("RECEIPT_UNKNOWN", "修改结果待确认，请重试")
                pending = pending.filter { it !== q }
                if (r.has("snapshot")) {
                    storeSnapshot(id, r.o("snapshot"))
                } else {
                    persist()
                }
                if (isBoardItemOp) {
                    syncedBoardTrips.add(id)
                }
                status = if (pending.none { it.s("tripId") == id }) "已同步" else "有待上传修改"
            } catch (e: ApiFailure) {
                if (e.code == "NETWORK" || e.code == "RECEIPT_UNKNOWN" || e.status >= 500) {
                    q.put("unknown", true)
                    status = "修改结果待确认"
                } else {
                    val op = q.o("operation")
                    val isBoardLimit = e.code == "BOARD_FULL"
                    val failureMessage =
                        if (isBoardLimit) boardFullMessage(op.s("objectType").ifBlank { null }, e.message)
                        else e.message
                    q.remove("unknown")
                    q.put("blocked", e.code)
                    q.put("message", failureMessage)
                    if (isBoardLimit) {
                        error = failureMessage
                    }
                    if (op.s("objectType") == "boardItem") {
                        boardSync.onOperationRejected(id, op, e.code, failureMessage)
                    }
                    status = "有修改需要处理"
                    if (e.status == 401) {
                        status = "请重新登录"
                        sessionExpired = true
                    }
                    if (e.status == 403 || e.status == 404)
                        runCatching { storeSnapshot(id, api.request("/api/trips/$id")) }
                }
                paused.add(id)
                persist()
            }
        }
        pending = pending.toList()
        tripId?.let { id ->
            account.o("snapshots").optJSONObject(id)?.let { snapshot = overlay(it) }
            if (id in syncedBoardTrips && boardSync.activeTripId == id && boardSync.activeBoardId != null) {
                runCatching { boardSync.refreshActiveBoard() }
            }
        }
    }

    private suspend fun ensureSession() {
        val current = user?.s("id") ?: return
        val session = api.request("/api/session")
        if (session.o("user").s("id") != current)
            throw ApiFailure("SESSION_CHANGED", "账号已变化，请重新登录。未上传修改保留在原账号。", 401)
        api.csrf = session.s("csrfToken")
        if (lease == null || clock().optBoolean("uncertain")) acquireClock()
        pending
            .filter { it.s("blocked") == "CSRF_REJECTED" }
            .forEach {
                it.remove("blocked")
                it.remove("message")
            }
    }

    suspend fun retry() {
        ensureSession()
        acquireClock()
        pending.filter { it.s("blocked") != "CLOCK_UNCERTAIN" }.forEach { it.remove("blocked") }
        sync()
        refreshTrips()
        refreshCurrent()
    }

    suspend fun recover(id: String, reapply: Boolean, expected: List<String>) {
        val tripQueue = pending.filter { it.s("tripId") == id }
        require(tripQueue.map { it.o("operation").s("id") } == expected) { "修改列表已更新，请重新查看" }
        require(tripQueue.none { it.optBoolean("unknown") }) { "请先重试以确认修改结果" }
        val backup = pending.map { it.copyJson() }
        if (reapply) {
            require(
                tripQueue.firstOrNull()?.let {
                    it.s("blocked") == "CLOCK_UNCERTAIN" ||
                        it.o("operation").o("clock").optBoolean("uncertain")
                } == true
            ) {
                "这组修改无法重新应用"
            }
            acquireClock()
            val c = clock()
            require(!c.optBoolean("uncertain")) { "请联网后重试" }
            val prefix = UUID.randomUUID().toString()
            tripQueue.forEachIndexed { i, q ->
                q.o("operation")
                    .put("id", "$prefix-${i.toString().padStart(8,'0')}")
                    .put("clock", c.copyJson())
                q.remove("blocked")
                q.remove("message")
            }
        } else pending = pending.filter { it.s("tripId") != id }
        try {
            persist()
        } catch (e: Exception) {
            pending = backup
            throw e
        }
        sync()
        refreshCurrent()
    }

    suspend fun moveActivity(objectId: String, direction: Int) {
        val row = objects("activity").find { it.s("id") == objectId } ?: return
        val rows = orderedActivities(objects(), row.o("payload").s("dayId")).toMutableList()
        val from = rows.indexOfFirst { it.s("id") == objectId }
        val to = from + direction
        if (to !in rows.indices) return
        rows.add(to, rows.removeAt(from))
        rows.forEachIndexed { index, activity ->
            val rank = index * 1024.0
            if (activity.o("payload").optDouble("order") != rank)
                mutate("patch", activity.s("id"), patch = obj("order" to rank))
        }
    }

    suspend fun createTrip(form: JSONObject) {
        val response = api.request("/api/trips", "POST", form.copyJson().put("id", UUID.randomUUID().toString()))
        // The creation response already contains the trip, members and initial days.
        trips = tripsWithCreatedTrip(trips, response)
        tripId = response.o("trip").s("id")
        storeSnapshot(tripId!!, response)
        selectedDay = null
        page = "行程"
        status = "已同步"
    }

    suspend fun join(code: String) {
        val s = api.request("/api/invites/accept", "POST", obj("code" to code))
        refreshTrips()
        tripId = s.o("trip").s("id")
        storeSnapshot(tripId!!, s)
        page = "行程"
    }

    fun draft(key: String): JSONObject? =
        tripId?.let { account.o("drafts").o(it).optJSONObject(key)?.copyJson() }

    suspend fun clearEditorDraft(key: String) {
        tripId?.let { account.o("drafts").o(it).remove(key) }
        persist()
    }

    suspend fun saveDraft(
        key: String,
        value: JSONObject,
        id: String? = tripId,
        uid: String? = user?.s("id"),
    ) {
        if (uid != user?.s("id") || id == null) return
        val drafts = account.o("drafts")
        drafts.put(id, drafts.o(id).put(key, value))
        account.put("drafts", drafts)
        persist()
    }

    suspend fun profile(name: String, prefs: JSONObject) {
        user = api.request("/api/me", "PATCH", obj("displayName" to name, "preferences" to prefs))
        persist()
    }

    fun accountStickers(): List<JSONObject> =
        user?.optJSONObject("preferences")?.optJSONArray("stickers")?.rows().orEmpty()

    fun updateLocalStickers(next: List<JSONObject>) {
        val current = user ?: return
        val nextUser = current.copyJson()
        val prefs = (current.optJSONObject("preferences")?.copyJson() ?: JSONObject())
        prefs.put("stickers", JSONArray(next))
        nextUser.put("preferences", prefs)
        user = nextUser
        runCatching { persist() }
    }

    suspend fun refreshUserProfile() {
        val s = api.request("/api/session")
        val nextCsrf = s.s("csrfToken")
        if (nextCsrf.isNotEmpty()) api.csrf = nextCsrf
        val nextUser = s.optJSONObject("user") ?: return
        user = nextUser
        persist()
    }

    suspend fun management(
        path: String,
        method: String = "POST",
        body: JSONObject? = null,
    ): JSONObject {
        val r = api.request(path, method, body)
        refreshTrips()
        refreshCurrent()
        return r
    }

    suspend fun leave(confirm: Boolean) {
        val id = tripId ?: return
        require(pending.none { it.s("tripId") == id }) { "请先处理这段旅程的未上传修改，再退出" }
        api.request("/api/trips/$id/leave", "POST", obj("confirmPurge" to confirm))
        account.o("snapshots").remove(id)
        boardSync.clearTripCache(id)
        pending = pending.filter { it.s("tripId") != id }
        tripId = null
        snapshot = null
        refreshTrips()
    }
}
