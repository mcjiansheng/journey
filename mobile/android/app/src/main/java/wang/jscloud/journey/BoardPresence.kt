package wang.jscloud.journey

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import java.util.Timer
import java.util.TimerTask
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

const val PRESENCE_THROTTLE_MS = 80L
const val PRESENCE_HEARTBEAT_MS = 5_000L
const val PRESENCE_SWEEP_MS = 5_000L
const val PRESENCE_TTL_MS = 15_000L
const val PRESENCE_MAX_SELECTED = 20
const val PRESENCE_MAX_LIVE = 200
const val PRESENCE_OFFLINE_THRESHOLD = 3

interface BoardPresenceApi {
    fun postBoardPresence(tripId: String, boardId: String, body: JSONObject)
}

data class PeerPresenceEntry(
    val key: String,
    val boardId: String,
    val userId: String,
    val deviceId: String,
    val displayName: String,
    val colorIndex: Int,
    val selected: List<String>,
    val editing: String?,
    val live: Map<String, BoardFrame>,
    val receivedAtMs: Long,
)

data class PeerSelectionBadge(
    val userId: String,
    val name: String,
    val colorIndex: Int,
    val editing: Boolean,
)

sealed class PresenceField<out T> {
    data object Unchanged : PresenceField<Nothing>()

    data class Set<T>(val value: T) : PresenceField<T>()
}

data class PresenceUpdate(
    val selected: PresenceField<List<String>> = PresenceField.Unchanged,
    val editing: PresenceField<String?> = PresenceField.Unchanged,
    val live: PresenceField<Map<String, BoardFrame>?> = PresenceField.Unchanged,
    val leave: Boolean = false,
)

fun peerColor(designColors: DesignTokens.Colors, colorIndex: Int): Color =
    when (Math.floorMod(colorIndex, 4)) {
        0 -> designColors.peer1
        1 -> designColors.peer2
        2 -> designColors.peer3
        else -> designColors.peer4
    }

private fun finiteCoord(value: Double): Double =
    if (value.isFinite()) value.coerceIn(-1_000_000.0, 1_000_000.0) else 0.0

private fun sanitizeStrictPresenceFrame(f: BoardFrame): JSONObject =
    obj(
        "x" to finiteCoord(f.x),
        "y" to finiteCoord(f.y),
        "w" to (if (f.w.isFinite()) f.w.coerceIn(0.0, 8000.0) else 0.0),
        "h" to (if (f.h.isFinite()) f.h.coerceIn(0.0, 8000.0) else 0.0),
        "rotation" to (if (f.rotation.isFinite()) f.rotation.coerceIn(-180.0, 180.0) else 0.0),
        "scale" to (if (f.scale.isFinite()) f.scale.coerceIn(0.3, 8.0) else 1.0),
    )

private fun parseLiveFrames(obj: JSONObject?): Map<String, BoardFrame> {
    if (obj == null) return emptyMap()
    val out = LinkedHashMap<String, BoardFrame>()
    val keys = obj.keys()
    while (keys.hasNext()) {
        val k = keys.next()
        if (k.isBlank()) continue
        val f = obj.optJSONObject(k) ?: continue
        out[k] =
            BoardFrame(
                x = f.d("x"),
                y = f.d("y"),
                w = f.d("w"),
                h = f.d("h"),
                rotation = f.d("rotation"),
                scale = f.d("scale", 1.0),
            )
    }
    return out
}

fun parsePeerPresenceEvent(payload: JSONObject, receivedAtMs: Long): PeerPresenceEntry? {
    val boardId = payload.s("boardId")
    val userId = payload.s("userId")
    val deviceId = payload.s("deviceId")
    if (userId.isBlank() || deviceId.isBlank()) return null
    val key = "$userId:$deviceId"
    val selArr = payload.optJSONArray("selected") ?: JSONArray()
    val selected =
        buildList {
            for (i in 0 until selArr.length()) {
                val id = selArr.optString(i, "")
                if (id.isNotBlank()) add(id)
            }
        }
    val editing = payload.optString("editing", "").ifBlank { null }
    val live = parseLiveFrames(payload.optJSONObject("live"))
    return PeerPresenceEntry(
        key = key,
        boardId = boardId,
        userId = userId,
        deviceId = deviceId,
        displayName = payload.s("displayName").ifBlank { "同伴" },
        colorIndex = payload.optInt("colorIndex", 0),
        selected = selected,
        editing = editing,
        live = live,
        receivedAtMs = receivedAtMs,
    )
}

/**
 * Manages whiteboard live peer presence (SSE downstream + throttled upstream HTTP POST + 5s
 * heartbeat + 15s stale sweep). Ports `useBoard`'s presence logic in `app/src/board-sync.js`.
 */
class BoardPresenceController(
    private val api: BoardPresenceApi,
    private val events: TripEvents,
    private val deviceIdProvider: () -> String,
    private val isForeground: () -> Boolean,
    private val isLoading: () -> Boolean,
    private val scope: CoroutineScope,
    private val nowProvider: () -> Long = { System.currentTimeMillis() },
    private val heartbeatMs: Long = PRESENCE_HEARTBEAT_MS,
    private val sweepMs: Long = PRESENCE_SWEEP_MS,
    private val scheduleTimer: ((delayMs: Long, block: () -> Unit) -> () -> Unit)? = null,
    private val leaveScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    var activeTripId: String? = null
        private set
    var activeBoardId: String? = null
        private set

    var peerPresences by mutableStateOf<Map<String, PeerPresenceEntry>>(emptyMap())
        private set

    var presenceOnline by mutableStateOf(true)
        private set

    val remoteLive: Map<String, BoardFrame>
        get() {
            if (peerPresences.isEmpty()) return emptyMap()
            val map = LinkedHashMap<String, BoardFrame>()
            for (p in peerPresences.values) {
                for ((itemId, frame) in p.live) {
                    map[itemId] = frame
                }
            }
            return map
        }

    val peerSelections: Map<String, PeerSelectionBadge>
        get() {
            if (peerPresences.isEmpty()) return emptyMap()
            val map = LinkedHashMap<String, PeerSelectionBadge>()
            for (p in peerPresences.values) {
                for (itemId in p.selected) {
                    if (!map.containsKey(itemId)) {
                        map[itemId] =
                            PeerSelectionBadge(
                                userId = p.userId,
                                name = p.displayName.ifBlank { "同伴" },
                                colorIndex = p.colorIndex,
                                editing = p.editing == itemId,
                            )
                    }
                }
            }
            return map
        }

    val boardPeers: Map<String, Int>
        get() {
            if (peerPresences.isEmpty()) return emptyMap()
            val seen = LinkedHashMap<String, Int>()
            for (p in peerPresences.values) {
                if (p.userId.isNotBlank() && !seen.containsKey(p.userId)) {
                    seen[p.userId] = p.colorIndex
                }
            }
            return seen
        }

    private val stateLock = Any()
    private val peerLock = Any()
    private var selectedState: List<String> = emptyList()
    private var editingState: String? = null
    private var liveState: Map<String, BoardFrame>? = null
    private var pendingBody: JSONObject? = null
    private var lastSendMs: Long = 0L
    private var consecutiveErrors: Int = 0
    private var cancelPendingSend: (() -> Unit)? = null
    private var unsubSse: (() -> Unit)? = null
    private var heartbeatJob: Job? = null
    private var sweepJob: Job? = null
    private var postJob: Job? = null

    fun attach(tripId: String, boardId: String, initialPresences: List<Pair<JSONObject, Long>> = emptyList()) {
        detach(sendLeave = activeTripId != null && activeBoardId != null)
        synchronized(stateLock) {
            activeTripId = tripId
            activeBoardId = boardId
            selectedState = emptyList()
            editingState = null
            liveState = null
            pendingBody = null
            consecutiveErrors = 0
            lastSendMs = 0L
        }
        presenceOnline = true
        peerPresences = emptyMap()

        for ((raw, receivedAt) in initialPresences) {
            handleIncomingPresence(tripId, raw, receivedAtMsOverride = receivedAt)
        }

        unsubSse = events.onPresence { eventTripId, payload ->
            handleIncomingPresence(eventTripId, payload)
        }

        sweepJob =
            scope.launch {
                while (isActive) {
                    delay(sweepMs)
                    pruneExpired()
                }
            }
        heartbeatJob =
            scope.launch {
                while (isActive) {
                    delay(heartbeatMs)
                    if (isForeground() && !isLoading()) {
                        sendPresence(PresenceUpdate(), immediate = true)
                    }
                }
            }
    }

    fun detach(sendLeave: Boolean = true) {
        val prevTrip: String?
        val prevBoard: String?
        synchronized(stateLock) {
            prevTrip = activeTripId
            prevBoard = activeBoardId
            cancelPendingSend?.invoke()
            cancelPendingSend = null
            pendingBody = null
        }
        if (sendLeave && prevTrip != null && prevBoard != null) {
            val leaveBody =
                buildBodyLockedSnapshot(
                    deviceId = deviceIdProvider().ifBlank { "unknown-device" },
                    selected = selectedState,
                    editing = editingState,
                    live = liveState,
                    leave = true,
                )
            leaveScope.launch {
                runCatching { api.postBoardPresence(prevTrip, prevBoard, leaveBody) }
            }
        }
        synchronized(stateLock) {
            activeTripId = null
            activeBoardId = null
            selectedState = emptyList()
            editingState = null
            liveState = null
        }
        unsubSse?.invoke()
        unsubSse = null
        heartbeatJob?.cancel()
        heartbeatJob = null
        sweepJob?.cancel()
        sweepJob = null
        peerPresences = emptyMap()
    }

    fun handleIncomingPresence(
        eventTripId: String,
        payload: JSONObject,
        receivedAtMsOverride: Long? = null,
    ) {
        val currentTrip: String?
        val currentBoard: String?
        synchronized(stateLock) {
            currentTrip = activeTripId
            currentBoard = activeBoardId
        }
        if (currentTrip == null || eventTripId != currentTrip) return
        val incomingBoard = payload.s("boardId")
        if (incomingBoard.isNotBlank() && currentBoard != null && incomingBoard != currentBoard) return
        val userId = payload.s("userId")
        val deviceId = payload.s("deviceId")
        if (userId.isBlank() || deviceId.isBlank()) return
        val key = "$userId:$deviceId"

        synchronized(peerLock) {
            val next = LinkedHashMap(peerPresences)
            if (payload.optBoolean("leave", false)) {
                if (next.remove(key) != null) {
                    peerPresences = next
                }
            } else {
                val parsed = parsePeerPresenceEvent(payload, receivedAtMsOverride ?: nowProvider()) ?: return
                next[key] = parsed
                peerPresences = next
            }
        }
    }

    fun pruneExpired() {
        val now = nowProvider()
        synchronized(peerLock) {
            val current = peerPresences
            if (current.isEmpty()) return
            var changed = false
            val next = LinkedHashMap<String, PeerPresenceEntry>(current.size)
            for ((k, entry) in current) {
                if (now - entry.receivedAtMs > PRESENCE_TTL_MS) {
                    changed = true
                } else {
                    next[k] = entry
                }
            }
            if (changed) {
                peerPresences = next
            }
        }
    }

    /** Clears remote live overrides once a committed `frame` patch lands on the local items list. */
    fun clearRemoteLiveForCommittedFrames(committedIds: Collection<String>) {
        if (committedIds.isEmpty()) return
        val idSet = committedIds.toSet()
        synchronized(peerLock) {
            if (peerPresences.isEmpty()) return
            var changed = false
            val next = LinkedHashMap<String, PeerPresenceEntry>(peerPresences.size)
            for ((k, entry) in peerPresences) {
                val filteredLive = entry.live.filterKeys { it !in idSet }
                if (filteredLive.size != entry.live.size) {
                    changed = true
                    next[k] = entry.copy(live = filteredLive)
                } else {
                    next[k] = entry
                }
            }
            if (changed) {
                peerPresences = next
            }
        }
    }

    fun sendPresence(update: PresenceUpdate, immediate: Boolean = false) {
        val tripId: String
        val boardId: String
        val delayMs: Long
        synchronized(stateLock) {
            tripId = activeTripId ?: return
            boardId = activeBoardId ?: return
            if (update.selected is PresenceField.Set) {
                selectedState = update.selected.value.filter { it.isNotBlank() }.take(PRESENCE_MAX_SELECTED)
            }
            if (update.editing is PresenceField.Set) {
                editingState = update.editing.value?.takeIf { it.isNotBlank() }
            }
            if (update.live is PresenceField.Set) {
                liveState = update.live.value
            }
            pendingBody =
                buildBodyLockedSnapshot(
                    deviceId = deviceIdProvider().ifBlank { "unknown-device" },
                    selected = selectedState,
                    editing = editingState,
                    live = liveState,
                    leave = update.leave,
                )
            val elapsed = nowProvider() - lastSendMs
            cancelPendingSend?.invoke()
            cancelPendingSend = null
            if (immediate || lastSendMs == 0L || elapsed >= PRESENCE_THROTTLE_MS) {
                delayMs = 0L
            } else {
                delayMs = max(1L, PRESENCE_THROTTLE_MS - elapsed)
            }
        }

        if (delayMs == 0L) {
            flushPending(tripId, boardId)
        } else {
            val cancelFn = scheduleDelayed(delayMs) { flushPending(tripId, boardId) }
            synchronized(stateLock) { cancelPendingSend = cancelFn }
        }
    }

    private fun scheduleDelayed(delayMs: Long, block: () -> Unit): () -> Unit {
        val injected = scheduleTimer
        if (injected != null) {
            return injected(delayMs, block)
        }
        val job =
            scope.launch {
                delay(delayMs)
                block()
            }
        return { job.cancel() }
    }

    private fun flushPending(expectedTripId: String, expectedBoardId: String) {
        val toSend: JSONObject
        synchronized(stateLock) {
            if (activeTripId != expectedTripId || activeBoardId != expectedBoardId) {
                pendingBody = null
                return
            }
            toSend = pendingBody ?: return
            pendingBody = null
            lastSendMs = nowProvider()
            cancelPendingSend = null
        }

        if (scheduleTimer != null) {
            // Test mode with synchronous executor runs inline so tests can assert exact order without race.
            dispatchPost(expectedTripId, expectedBoardId, toSend)
            return
        }

        scope.launch(Dispatchers.IO) {
            dispatchPost(expectedTripId, expectedBoardId, toSend)
        }
    }

    private fun dispatchPost(tripId: String, boardId: String, body: JSONObject) {
        try {
            api.postBoardPresence(tripId, boardId, body)
            if (BuildConfig.DEBUG) {
                android.util.Log.i("JourneyEvents", "presence ok board=$boardId sel=${body.optJSONArray("selected")?.length() ?: 0} edit=${body.opt("editing")} leave=${body.optBoolean("leave", false)}")
            }
            synchronized(stateLock) { consecutiveErrors = 0 }
            presenceOnline = true
        } catch (e: ApiFailure) {
            if (BuildConfig.DEBUG) {
                android.util.Log.w("JourneyEvents", "presence fail ${e.code} ${e.status}: ${e.message}")
            }
            if (e.code == "PRESENCE_RATE") return
            // An item created locally may race briefly against its create operation on the server.
            if (e.status == 422) return
            recordError()
        } catch (e: Exception) {
            if (BuildConfig.DEBUG) {
                android.util.Log.w("JourneyEvents", "presence exception: ${e.message}")
            }
            recordError()
        }
    }

    private fun recordError() {
        val offline =
            synchronized(stateLock) {
                consecutiveErrors += 1
                consecutiveErrors >= PRESENCE_OFFLINE_THRESHOLD
            }
        if (offline) {
            presenceOnline = false
        }
    }

    private fun buildBodyLockedSnapshot(
        deviceId: String,
        selected: List<String>,
        editing: String?,
        live: Map<String, BoardFrame>?,
        leave: Boolean,
    ): JSONObject {
        val obj = JSONObject()
        obj.put("deviceId", deviceId)
        obj.put("selected", JSONArray(selected.take(PRESENCE_MAX_SELECTED)))
        obj.put("editing", editing ?: JSONObject.NULL)
        if (live == null) {
            obj.put("live", JSONObject.NULL)
        } else {
            val liveObj = JSONObject()
            var count = 0
            for ((itemId, frame) in live) {
                if (itemId.isBlank()) continue
                if (count >= PRESENCE_MAX_LIVE) break
                liveObj.put(itemId, sanitizeStrictPresenceFrame(frame))
                count += 1
            }
            obj.put("live", liveObj)
        }
        if (leave) {
            obj.put("leave", true)
        }
        return obj
    }
}
