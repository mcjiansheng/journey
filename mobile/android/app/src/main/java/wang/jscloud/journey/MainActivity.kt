package wang.jscloud.journey

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import kotlin.math.abs
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.StickyNote2
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import org.json.JSONObject

class MainActivity : ComponentActivity() {
    private val store: JourneyStore by viewModels()

    override fun onStart() {
        super.onStart()
        store.setForeground(true)
    }

    override fun onStop() {
        store.setForeground(false)
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            JourneyTheme(store) {
                JourneyApp(
                    store,
                    intent?.dataString?.let(::normalizeInvite),
                )
            }
        }
    }
}

@Composable
fun Field(
    label: String,
    value: String,
    onValue: (String) -> Unit,
    modifier: Modifier = Modifier,
    single: Boolean = true,
) {
    OutlinedTextField(
        value,
        onValue,
        label = { Text(label) },
        modifier = modifier.fillMaxWidth(),
        singleLine = single,
        shape = RoundedCornerShape(14.dp),
    )
}

@Composable
fun Choice(label: String, value: String, choices: List<String>, set: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
            Text(label, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface)
            Text(value)
            Icon(Icons.Outlined.ExpandMore, null)
        }
        DropdownMenu(expanded, { expanded = false }) {
            choices.forEach {
                DropdownMenuItem(
                    text = { Text(it) },
                    onClick = {
                        set(it)
                        expanded = false
                    },
                )
            }
        }
    }
}

@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val palette = LocalJourneyPalette.current
    Card(
        modifier = modifier.fillMaxWidth()
            .shadow(if (palette.reducedTransparency) 0.dp else 5.dp, RoundedCornerShape(20.dp),
                ambientColor = palette.shadow, spotColor = palette.shadow)
            .drawWithContent {
                drawContent()
                if (!palette.reducedTransparency) drawLine(palette.highlight,
                    androidx.compose.ui.geometry.Offset(20.dp.toPx(), 1.dp.toPx()),
                    androidx.compose.ui.geometry.Offset(size.width - 20.dp.toPx(), 1.dp.toPx()), 1.dp.toPx())
            },
        colors = CardDefaults.cardColors(containerColor = LocalJourneyPalette.current.card),
        border = BorderStroke(1.dp, LocalJourneyPalette.current.border),
        shape = RoundedCornerShape(20.dp),
    ) {
        Column(
            Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
    }
}

@Composable
fun Heading(title: String, sub: String = "") {
    Text(title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Medium)
    if (sub.isNotEmpty()) Text(sub, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
fun Sheet(title: String, onClose: () -> Unit,
    onDone: (() -> Unit)? = null, doneEnabled: Boolean = true,
    content: @Composable ColumnScope.() -> Unit) {
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onClose,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier.fillMaxWidth().padding(12.dp).heightIn(max = 760.dp),
        ) {
            Column(
                Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(title, style = MaterialTheme.typography.titleLarge)
                    Row {
                        TextButton(onClose) { Text(if (onDone != null) "收起" else "关闭") }
                        if (onDone != null) TextButton(onDone, enabled = doneEnabled) { Text("完成", maxLines = 1) }
                    }
                }
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
            }
        }
    }
}

val LocalUndoHost = staticCompositionLocalOf { SnackbarHostState() }
val LocalUndoScope = staticCompositionLocalOf<CoroutineScope> { error("JourneyApp scope required") }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JourneyApp(s: JourneyStore, initialInvite: String?) {
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    LaunchedEffect(s.user?.s("id")) {
        if (s.user != null) {
            focus.clearFocus()
            keyboard?.hide()
        }
    }
    var modal by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<JSONObject?>(null) }
    var initialPlace by remember { mutableStateOf<JSONObject?>(null) }
    var invite by remember { mutableStateOf(initialInvite.orEmpty()) }
    var routeFrom by remember { mutableStateOf<JSONObject?>(null) }
    var routeTo by remember { mutableStateOf<JSONObject?>(null) }
    var routeObject by remember { mutableStateOf<JSONObject?>(null) }
    LaunchedEffect(s.user?.s("id"), initialInvite) {
        if (s.user != null && !initialInvite.isNullOrBlank()) modal = "join"
    }
    val trip = s.snapshot?.o("trip")
    val undoHost = remember { SnackbarHostState() }
    val undoScope = rememberCoroutineScope()
    CompositionLocalProvider(LocalUndoHost provides undoHost, LocalUndoScope provides undoScope) {
    JourneyBackdrop {
        Scaffold(
            snackbarHost = { SnackbarHost(undoHost) },
            containerColor = Color.Transparent,
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                    title = {
                        Text(
                            if (s.tripId == null) "同行  JOURNEY" else trip?.s("name") ?: "旅程",
                            maxLines = 1,
                        )
                    },
                    navigationIcon = {
                        if (s.tripId != null)
                            IconButton({ s.home() }) { Icon(Icons.Outlined.ArrowBack, "返回旅程列表") }
                    },
                    actions = {
                        if (s.user != null) {
                            if (s.tripId != null) {
                                val selfId = s.user?.s("id").orEmpty()
                                val members = s.snapshot?.a("members")?.rows().orEmpty()
                                val otherMembers = members.filter { it.s("userId") != selfId && it.s("userId").isNotBlank() }
                                val designColors = boardDesignColors(s, LocalJourneyPalette.current.dark)
                                if (otherMembers.isNotEmpty()) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy((-4).dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(end = 4.dp),
                                    ) {
                                        otherMembers.take(3).forEach { m ->
                                            val peerUid = m.s("userId")
                                            val peerName = m.s("displayName").ifBlank { "同伴" }
                                            val colorIdx = s.boardPeers[peerUid]
                                            val onBoard = s.page == "白板" && colorIdx != null
                                            val ringColor = if (colorIdx != null) peerColor(designColors, colorIdx) else Color.Transparent
                                            Box(
                                                modifier =
                                                    Modifier
                                                        .then(
                                                            if (onBoard) {
                                                                Modifier.border(2.dp, ringColor, CircleShape)
                                                                    .padding(3.dp)
                                                            } else {
                                                                Modifier.padding(1.dp)
                                                            }
                                                        )
                                                        .semantics(mergeDescendants = true) {
                                                            testTag = "topbar-peer-avatar-$peerUid"
                                                            contentDescription =
                                                                if (onBoard) "$peerName 正在看这块白板" else peerName
                                                        },
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Surface(
                                                    shape = CircleShape,
                                                    color =
                                                        if (onBoard) ringColor.copy(alpha = 0.16f)
                                                        else LocalJourneyPalette.current.selected,
                                                ) {
                                                    Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
                                                        Text(
                                                            peerName.take(1),
                                                            color = if (onBoard) ringColor else LocalJourneyPalette.current.primary,
                                                            style = MaterialTheme.typography.labelLarge,
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            IconButton({ modal = "sync" }) {
                                Icon(if (s.status == "已同步") Icons.Outlined.CloudDone else Icons.Outlined.CloudOff,
                                    s.status + "，保存与同步")
                            }
                            if (s.status != "已同步") Text(s.status, style = MaterialTheme.typography.labelSmall)
                        }
                        if (s.user != null)
                            IconButton({ modal = "profile" }, modifier = Modifier.semantics { contentDescription = "我的设置" }) {
                                Surface(shape = CircleShape, color = LocalJourneyPalette.current.selected) {
                                    Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                                        Text(s.user?.s("displayName").orEmpty().take(1).ifEmpty { "我" },
                                            color = LocalJourneyPalette.current.primary,
                                            style = MaterialTheme.typography.titleSmall)
                                    }
                                }
                            }
                    },
                )
            },
            bottomBar = {
                if (s.tripId != null) {
                    Surface(
                        modifier = Modifier.navigationBarsPadding().padding(horizontal = 12.dp, vertical = 10.dp),
                        shape = RoundedCornerShape(32.dp),
                        color = LocalJourneyPalette.current.elevated,
                        border = BorderStroke(1.dp, LocalJourneyPalette.current.border),
                        shadowElevation = if (LocalJourneyPalette.current.reducedTransparency) 0.dp else 3.dp,
                    ) {
                        NavigationBar(
                            containerColor = Color.Transparent,
                            tonalElevation = 0.dp,
                            windowInsets = WindowInsets(0, 0, 0, 0),
                        ) {
                            listOf(
                                "行程" to Icons.Outlined.EventNote,
                                "地图" to Icons.Outlined.Map,
                                "白板" to Icons.AutoMirrored.Outlined.StickyNote2,
                                "费用" to Icons.Outlined.Payments,
                                "旅程设置" to Icons.Outlined.Tune,
                            ).forEach { (name, icon) ->
                                NavigationBarItem(
                                    selected = s.page == name,
                                    onClick = { s.page = name },
                                    icon = { Icon(icon, name) },
                                    label = { Text(name, maxLines = 1, softWrap = false) },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = MaterialTheme.colorScheme.primary,
                                        selectedTextColor = MaterialTheme.colorScheme.primary,
                                        indicatorColor = LocalJourneyPalette.current.selected,
                                        unselectedIconColor = LocalJourneyPalette.current.muted,
                                        unselectedTextColor = LocalJourneyPalette.current.muted,
                                    ),
                                )
                            }
                        }
                    }
                }
            },
        ) { padding ->
            PullToRefreshBox(isRefreshing = s.user != null && s.busy,
                onRefresh = { if (s.user != null) s.action { s.retry() } },
                modifier = Modifier.fillMaxSize().padding(padding)) {
            Column(Modifier.fillMaxSize()) {
                when {
                    !s.ready ->
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    s.user == null || s.sessionExpired -> LoginScreen(s)
                    s.tripId == null ->
                        Column(
                            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            Heading("我的旅程")
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                SecondaryButton({ modal = "create" }) { Text("创建旅程") }
                                SecondaryButton({ modal = "join" }) { Text("加入旅程") }
                            }
                            if (s.trips.isEmpty())
                                Panel {
                                    Text(if (s.status == "离线") "本机暂时没有旅程，连接后刷新" else "还没有旅程，从创建或加入开始")
                                }
                            s.trips.forEach { t ->
                                Card(
                                    onClick = { s.action { s.openTrip(t.s("id")) } },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(24.dp),
                                    colors = CardDefaults.cardColors(containerColor = LocalJourneyPalette.current.card),
                                    border = BorderStroke(1.dp, LocalJourneyPalette.current.border),
                                ) {
                                    Column(
                                        Modifier.padding(22.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Icon(
                                            Icons.Outlined.Explore,
                                            null,
                                            modifier = Modifier.background(LocalJourneyPalette.current.icon, RoundedCornerShape(14.dp)).padding(12.dp),
                                            tint = MaterialTheme.colorScheme.primary,
                                        )
                                        Text(t.s("name"), style = MaterialTheme.typography.titleLarge)
                                        Text(
                                            listOf(
                                                    t.s("destination"),
                                                    t.s("startDate"),
                                                    if (t.optBoolean("archived")) "已归档" else "",
                                                )
                                                .filter { it.isNotEmpty() }
                                                .joinToString(" · "),
                                            style = MaterialTheme.typography.bodyMedium,
                                        )
                                    }
                                }
                            }
                        }
                    s.page == "地图" ->
                        NativeMapScreen(
                            s,
                            onActivity = { p ->
                                editing = null
                                initialPlace = p
                                modal = "activity"
                            },
                        )
                    s.page == "白板" ->
                        BoardScreen(s)
                    else ->
                        Column(
                            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            if (
                                s.pending.any {
                                    it.s("blocked").isNotEmpty() || it.optBoolean("unknown")
                                }
                            )
                                RecoveryPanel(s)
                            when (s.page) {
                                "行程" ->
                                    ItineraryScreen(
                                        s,
                                        onEdit = { o ->
                                            editing = o
                                            initialPlace = null
                                            modal = "activity"
                                        },
                                        onSchedule = { modal = "schedule" },
                                        onRoute = { from, to, route ->
                                            routeFrom = from
                                            routeTo = to
                                            routeObject = route
                                            modal = "route"
                                        },
                                    )
                                "费用" ->
                                    LedgerScreen(s, onViewActivity = { activity -> s.selectedDay = activity.o("payload").s("dayId"); s.highlightedActivity = activity.s("id"); s.page = "行程" }, edit = { o ->
                                        editing = o
                                        modal = "expense"
                                    })
                                "旅程设置" ->
                                    ManagementScreen(
                                        s,
                                        onInvite = { modal = "invites" },
                                        onRename = { modal = "rename" },
                                        onSchedule = { modal = "schedule" },
                                    )
                            }
                        }
                }
            }
        }
    }
    }
    if (s.error != null)
        AlertDialog(
            onDismissRequest = { s.error = null },
            title = { Text("操作未完成") },
            text = { Text(s.error!!) },
            confirmButton = { TextButton({ s.error = null }) { Text("知道了") } },
        )
    when (modal) {
        "profile" -> ProfileSheet(s) { modal = "" }
        "sync" -> ProfileSheet(s, initialCategory = "保存与同步") { modal = "" }
        "create" -> CreateSheet(s) { modal = "" }
        "join" -> JoinSheet(s, invite, { invite = it }) { modal = "" }
        "activity" -> ActivitySheet(s, editing, initialPlace) { modal = "" }
        "expense" -> ExpenseSheet(s, editing) { modal = "" }
        "schedule" -> ScheduleSheet(s) { modal = "" }
        "invites" -> InvitesSheet(s) { modal = "" }
        "rename" -> RenameSheet(s) { modal = "" }
        "route" -> routeTo?.let { RouteSheet(s, routeFrom, it, routeObject) { modal = "" } }
    }
    }
}

@Composable
fun LoginScreen(s: JourneyStore) {
    var register by remember { mutableStateOf(false) }
    var identifier by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Spacer(Modifier.height(36.dp))
        Icon(
            Icons.Outlined.Explore,
            null,
            Modifier.background(LocalJourneyPalette.current.icon, RoundedCornerShape(22.dp)).padding(16.dp).size(40.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Heading("好旅程，从同行开始", "把想去的地方，变成共同的回忆。")
        Row {
            FilterChip(!register, { register = false }, label = { Text("登录") })
            Spacer(Modifier.width(12.dp))
            FilterChip(register, { register = true }, label = { Text("注册") })
        }
        Field("邮箱或手机号", identifier, { identifier = it })
        if (register) Field("你的名字", name, { name = it })
        OutlinedTextField(
            password,
            { password = it },
            label = { Text("密码") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            shape = RoundedCornerShape(14.dp),
        )
        Button(
            onClick = { s.action { s.login(identifier, password, name, register) } },
            enabled = !s.busy && identifier.isNotBlank() && password.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (s.busy) "正在连接…" else if (register) "创建账号" else "登录")
        }
    }
}

@Composable
fun CreateSheet(s: JourneyStore, close: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var destination by remember { mutableStateOf("") }
    var start by remember { mutableStateOf(LocalDate.now().toString()) }
    var end by remember { mutableStateOf(LocalDate.now().plusDays(2).toString()) }
    val deviceZone = remember { ZoneId.systemDefault().id }
    var zone by remember { mutableStateOf(deviceZone) }
    var manualZone by remember { mutableStateOf(false) }
    var currency by remember { mutableStateOf("CNY") }
    var mode by remember { mutableStateOf("admin") }
    var moreSettings by remember { mutableStateOf(false) }
    LaunchedEffect(destination, manualZone) {
        if (manualZone || destination.isBlank()) return@LaunchedEffect
        val query = destination.trim()
        val known = knownDestinationTimezone(query)
        zone = known ?: deviceZone
        if (known == null) {
            kotlinx.coroutines.delay(350)
            val detected = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val r = s.api.request("/_AMapService/v3/geocode/geo?address=${JourneyApi.encode(query)}")
                    timezoneForAdcode(r.a("geocodes").rows().firstOrNull()?.s("adcode").orEmpty())
                }.getOrNull()
            }
            if (destination.trim() == query && !manualZone) zone = detected ?: deviceZone
        }
    }
    Sheet("创建旅程", close) {
        Field("旅程名称", name, { name = it })
        Field("目的地", destination, {
            destination = it
            if (!manualZone) zone = knownDestinationTimezone(it.trim()) ?: deviceZone
        })
        DateField("开始日期", start, { start = it })
        DateField("结束日期", end, { end = it })
        TeamModeCards(mode, { mode = it })
        TextButton({ moreSettings = !moreSettings }) {
            Text("更多设置")
            Icon(if (moreSettings) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null)
        }
        if (moreSettings) {
            SearchableSetupChoice("当地时间", timezoneLabel(zone),
                linkedMapOf(deviceZone to (tripTimezones[deviceZone] ?: timezoneLabel(deviceZone))).apply { putAll(tripTimezones) },
                selectedId = zone, searchOptions = ::searchTripTimezones) {
                zone = it
                manualZone = true
            }
            if (manualZone) TextButton({ manualZone = false }) { Text("根据目的地自动选择") }
            SearchableSetupChoice("记账币种", tripCurrencies[currency] ?: currency, tripCurrencies,
                selectedId = currency) { currency = it }
        }
        Button({
            val form = runCatching { createTripForm(name, destination, start, end, zone, currency, mode) }
            s.action {
                s.createTrip(form.getOrThrow())
                close()
            }
        }, enabled = !s.busy && name.isNotBlank() && destination.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
            Text("创建旅程")
        }
    }
}

@Composable
fun JoinSheet(s: JourneyStore, code: String, setCode: (String) -> Unit, close: () -> Unit) {
    var preview by remember { mutableStateOf<JSONObject?>(null) }
    var scanning by remember { mutableStateOf(false) }
    val normalized = normalizeInvite(code)
    Sheet("加入旅程", close) {
        Field(
            "邀请码或邀请链接",
            code,
            {
                setCode(it)
                preview = null
            },
        )
        SecondaryButton({ scanning = true }, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Outlined.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("扫描二维码")
        }
        SecondaryButton(
            {
                s.action {
                    preview = s.api.request("/api/invites/${JourneyApi.encode(normalized)}")
                }
            },
            enabled = normalized.isNotBlank(),
        ) {
            Text("查看邀请")
        }
        preview?.let {
            Panel {
                Text(it.s("name"), style = MaterialTheme.typography.titleLarge)
                Text(if (it.s("teamMode") == "equal") "平等协作" else "管理员管理")
            }
            Button({
                s.action {
                    s.join(normalized)
                    close()
                }
            }) {
                Text("加入旅程")
            }
        }
    }
    if (scanning) {
        QrScannerDialog(
            onScanned = { raw ->
                setCode(normalizeInvite(raw))
                preview = null
                scanning = false
            },
            onDismiss = { scanning = false },
        )
    }
}

@Composable
fun ItineraryScreen(
    s: JourneyStore,
    onEdit: (JSONObject?) -> Unit,
    onSchedule: () -> Unit,
    onRoute: (JSONObject?, JSONObject, JSONObject?) -> Unit,
) {
    val trip = s.snapshot?.o("trip") ?: JSONObject()
    val members = s.snapshot?.a("members")?.rows() ?: emptyList()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(60000)
            now = System.currentTimeMillis()
        }
    }
    val tripClock = tripClockAt(trip.s("timezone"), now)
    val days =
        s.objects("day")
            .filter { it.s("state") == "active" }
            .sortedWith(
                compareBy<JSONObject> { it.o("payload").s("date", "9999") }
                    .thenBy { it.o("payload").optInt("ordinal") }
            )
    val day = days.find { it.s("id") == s.selectedDay } ?: days.firstOrNull()
    val id = day?.s("id")
    val todayDay = findTodayDay(days, tripClock.today)
    val rows = orderedActivities(s.objects(), id.orEmpty())
    val nextActivity = findNextActivity(day, rows, tripClock.today, tripClock.clock)
    LaunchedEffect(id) { s.selectedDay = id }
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Heading("行程")
        IconButton(onSchedule) { Icon(Icons.Outlined.DateRange, "调整日期与天数") }
    }
    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        days.forEach { d ->
            val chipDate = d.o("payload").s("date")
            FilterChip(
                d.s("id") == id,
                { s.selectedDay = d.s("id") },
                label = {
                    Column {
                        Text("第 ${d.o("payload").optInt("ordinal")} 天")
                        Text(
                            if (chipDate == tripClock.today) "今天" else chipDate.ifBlank { "日期待定" },
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                },
            )
        }
    }
    ItineraryJumpBar(
        todayDay = todayDay,
        currentDayId = id,
        nextActivity = nextActivity,
        onJumpToday = { s.selectedDay = it },
        onJumpNext = { s.highlightedActivity = it },
    )
    Button({ onEdit(null) }, enabled = id != null) {
        Icon(Icons.Outlined.Add, null)
        Text("添加活动")
    }
    var sorting by remember(id) { mutableStateOf(false) }
    val positions = remember(id) { mutableMapOf<String, Float>() }
    var dragging by remember(id) { mutableStateOf<String?>(null) }
    var dayMenu by remember { mutableStateOf(false) }
    var swap by remember { mutableStateOf(false) }
    val undoScope = LocalUndoScope.current
    val undoHost = LocalUndoHost.current
    val dayWishDelete = day?.a("expressions")?.rows()?.count { it.optBoolean("wishDelete") } ?: 0
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (sorting) {
            Text("按住 ⋮⋮ 拖动调整顺序；有具体时间的安排会按时间自动排列", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            TextButton({ sorting = false }) { Text("完成") }
        } else {
            Box {
                IconButton({ dayMenu = true }, modifier = Modifier.semantics { testTag = "day-menu-btn" }) {
                    Icon(Icons.Outlined.MoreHoriz, "当天菜单")
                }
                DropdownMenu(dayMenu, { dayMenu = false }) {
                    DropdownMenuItem(text = { Text("调整顺序") }, onClick = { sorting = true; dayMenu = false })
                    DropdownMenuItem(
                        text = { Text("与另一天交换") },
                        enabled = days.size >= 2,
                        onClick = { swap = true; dayMenu = false },
                    )
                    DropdownMenuItem(
                        text = { Text("调整日期与天数") },
                        onClick = { dayMenu = false; onSchedule() },
                    )
                    day?.let { currentDay ->
                        DropdownMenuItem(
                            text = { Text("贴到白板") },
                            onClick = {
                                dayMenu = false
                                s.pinWidgetToBoard(obj("kind" to "day", "dayId" to currentDay.s("id")), "M")
                            },
                            modifier = Modifier.semantics { testTag = "pin-day-to-board" },
                        )
                        HorizontalDivider()
                        val directDeleteDay = canDeleteDirectly(trip, members, s.user?.s("id"))
                        val ownWishDelete =
                            currentDay.a("expressions").rows()
                                .find { it.s("userId") == s.user?.s("id") }
                                ?.optBoolean("wishDelete") == true
                        if (directDeleteDay) {
                            DropdownMenuItem(
                                text = { Text("删除这一天", color = MaterialTheme.colorScheme.error) },
                                leadingIcon = {
                                    Icon(Icons.Outlined.Delete, null, tint = MaterialTheme.colorScheme.error)
                                },
                                onClick = {
                                    dayMenu = false
                                    s.action {
                                        s.mutate("delete", currentDay.s("id"), generation = currentDay.optInt("generation"))
                                        val undoGen =
                                            s.objects().find { it.s("id") == currentDay.s("id") }?.optInt("generation")
                                                ?: (currentDay.optInt("generation") + 1)
                                        undoScope.launch {
                                            if (
                                                undoHost.showSnackbar("已删除", "撤销", duration = SnackbarDuration.Long) ==
                                                    SnackbarResult.ActionPerformed
                                            ) {
                                                s.action { s.mutate("restore", currentDay.s("id"), generation = undoGen) }
                                            }
                                        }
                                    }
                                },
                            )
                        } else {
                            DropdownMenuItem(
                                text = { Text(if (ownWishDelete) "撤回删除意见" else "希望删除这一天") },
                                onClick = {
                                    dayMenu = false
                                    s.action {
                                        s.mutate(
                                            "express",
                                            currentDay.s("id"),
                                            generation = currentDay.optInt("generation"),
                                            expression = obj("wishDelete" to !ownWishDelete),
                                        )
                                    }
                                },
                            )
                        }
                    }
                }
            }
            if (dayWishDelete > 0) {
                Text(
                    "$dayWishDelete/${members.size} 人希望删除这一天",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    if (swap) AlertDialog(onDismissRequest = { swap = false }, title = { Text("与哪一天交换") }, text = { Column { days.filter { it.s("id") != id }.forEach { target -> TextButton({
        s.action {
            val moves = s.objects("activity").filter { it.s("state") == "active" && it.o("payload").s("dayId") in listOf(id, target.s("id")) }.map { obj("activityId" to it.s("id"), "dayId" to if (it.o("payload").s("dayId") == id) target.s("id") else id) }
            val currentTrip = s.snapshot!!.o("trip")
            s.mutate("reschedule", currentTrip.s("id"), patch = obj("startDate" to currentTrip.opt("startDate"), "dayCount" to currentTrip.optInt("dayCount"), "moves" to org.json.JSONArray(moves))); swap = false
        }
    }) { Text("第 ${target.o("payload").optInt("ordinal")} 天 · ${target.o("payload").s("date")}") } } } }, confirmButton = { TextButton({ swap = false }) { Text("取消") } })
    val currentRows by rememberUpdatedState(rows)
    if (rows.isEmpty()) Panel { Text("这一天还没有安排，添上第一站吧。") }
    rows.forEachIndexed { i, o ->
        val p = o.o("payload")
        val placeName = p.o("place").s("name")
        val displayPlace = placeName.takeIf { it.isNotBlank() && it.trim() != p.s("title").trim() }
        val isNext = nextActivity?.s("id") == o.s("id")
        if (!sorting) RouteLink(s, rows.getOrNull(i - 1), o, onRoute, showEmpty = false)
        key(o.s("id")) {
        var distance by remember { mutableFloatStateOf(0f) }
        var startY by remember { mutableFloatStateOf(0f) }
        val bringIntoView = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
        LaunchedEffect(s.highlightedActivity) { if (s.highlightedActivity == o.s("id")) { kotlinx.coroutines.delay(100); bringIntoView.bringIntoView(); kotlinx.coroutines.delay(1000); s.highlightedActivity = null } }
        Panel(Modifier.then(if (s.highlightedActivity == o.s("id")) Modifier.background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(16.dp)) else Modifier)
            .bringIntoViewRequester(bringIntoView).onGloballyPositioned { positions[o.s("id")] = it.positionInRoot().y }
            .zIndex(if (dragging == o.s("id")) 1f else 0f)
            .graphicsLayer { translationY = if (dragging == o.s("id")) distance else 0f }
            .pointerInput(sorting, o.s("id"), p.o("time").s("mode")) {
                if (sorting && o.o("payload").o("time").s("mode") != "precise") detectDragGesturesAfterLongPress(
                    onDragStart = { distance = 0f; startY = positions[o.s("id")] ?: 0f; dragging = o.s("id") },
                    onDrag = { change, delta -> change.consume(); distance += delta.y },
                    onDragCancel = { dragging = null },
                    onDragEnd = {
                        val from = currentRows.indexOfFirst { it.s("id") == o.s("id") }
                        val target = currentRows.indices.minByOrNull { index ->
                            abs((positions[currentRows[index].s("id")] ?: startY) - (startY + distance))
                        } ?: from
                        if (from >= 0 && target != from) s.action { s.moveActivity(o.s("id"), target - from) }
                        dragging = null
                    },
                )
            }) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                if (sorting) {
                    if (p.o("time").s("mode") == "precise") Text("按时间排序", style = MaterialTheme.typography.labelSmall)
                    else Icon(Icons.Outlined.DragHandle, "长按拖动排序")
                }
                Text(
                    "${i+1}  ${p.s("title")}",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f), maxLines = if (sorting) 1 else Int.MAX_VALUE, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )

                if (sorting) {
                    val time = if (p.o("time").s("mode") == "precise") p.o("time").s("start") else p.o("time").s("period")
                    val details = listOfNotNull(time.takeIf { it.isNotBlank() }, displayPlace).joinToString(" · ")
                    if (details.isNotEmpty()) Text(details, maxLines = 1, modifier = Modifier.weight(1f), overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (!sorting) {
            val t = p.o("time")
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (t.s("mode") == "precise")
                        listOf(t.s("start"), t.s("end"))
                            .filter { it.isNotEmpty() }
                            .joinToString(" – ") +
                            if (t.optInt("endDayOffset") > 0) "（+${t.optInt("endDayOffset")}天）" else ""
                    else t.s("period", "时间灵活"),
                    color = MaterialTheme.colorScheme.primary,
                )
                if (isNext) {
                    Surface(
                        color = LocalJourneyPalette.current.selected,
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Text(
                            "下一项",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
            }
            if (displayPlace != null) Text("⌖ " + displayPlace)
            if (!sorting && p.s("notes").isNotEmpty()) Text(p.s("notes"), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            if (p.s("url").isNotEmpty()) {
                val ctx = LocalContext.current
                TextButton({
                    ctx.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(p.s("url"))))
                }) {
                    Text("打开相关链接")
                }
            }
            if (dragging == o.s("id")) Text("拖动到新的位置", color = MaterialTheme.colorScheme.primary)
            if (!sorting) ObjectActions(s, o, onEdit = { onEdit(o) }, onMap = if (placeName.isNotBlank()) ({ s.page = "地图" }) else null)
            }
        }
        }
    }
    val deleted =
        s.objects().filter {
            it.s("state") == "deleted" && it.s("kind") in setOf("activity", "day")
        }
    if (deleted.isNotEmpty()) {
        Text("已删除的安排", style = MaterialTheme.typography.titleMedium)
        deleted.forEach {
            Panel {
                Text(deletedObjectTitle(it, s.objects()))
                if (it.s("kind") == "day") {
                    val linkedCount = s.objects("activity").count { a -> a.o("payload").s("dayId") == it.s("id") }
                    Text(
                        "保留 $linkedCount 项关联活动",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                ObjectActions(s, it)
            }
        }
    }
}

@Composable
fun ObjectActions(s: JourneyStore, o: JSONObject, onEdit: (() -> Unit)? = null, onMap: (() -> Unit)? = null) {
    val expressions = o.a("expressions").rows()
    val own = expressions.find { it.s("userId") == s.user?.s("id") }
    val deleted = o.s("state") == "deleted"
    val trip = s.snapshot?.o("trip") ?: return
    val me = s.snapshot?.a("members")?.rows()?.find { it.s("userId") == s.user?.s("id") }
    val canDelete = trip.s("ownerId") == s.user?.s("id") ||
        (trip.s("teamMode") == "admin" && me?.optBoolean("isAdmin") == true)
    val canRestore = trip.s("ownerId") == s.user?.s("id") || me?.optBoolean("isAdmin") == true
    var expanded by remember { mutableStateOf(false) }
    val scope = LocalUndoScope.current
    val host = LocalUndoHost.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            val absent = expressions.count { it.optBoolean("notParticipating") }
            val wishes = expressions.count { it.optBoolean(if (deleted) "wishRestore" else "wishDelete") }
            if (absent > 0) Text("$absent 人不参加", style = MaterialTheme.typography.labelSmall)
            if (wishes > 0) Text("$wishes 人" + if (deleted) "支持恢复" else "希望删除", style = MaterialTheme.typography.labelSmall)
        }
        Box {
            IconButton(
                { expanded = true },
                modifier = Modifier.semantics { testTag = "object-more-${o.s("id")}" },
            ) { Icon(Icons.Outlined.MoreVert, "更多操作") }
            DropdownMenu(expanded, { expanded = false }) {
                if (!deleted && onEdit != null) DropdownMenuItem(text = { Text("编辑") },
                    leadingIcon = { Icon(Icons.Outlined.Edit, null) }, onClick = { expanded = false; onEdit() })
                if (!deleted && onMap != null) DropdownMenuItem(text = { Text("在地图查看") },
                    leadingIcon = { Icon(Icons.Outlined.Map, null) }, onClick = { expanded = false; onMap() })
                if (!deleted && o.s("kind") == "activity") DropdownMenuItem(
                    text = { Text(if (own?.optBoolean("notParticipating") == true) "重新参加" else "不参加") },
                    onClick = {
                        expanded = false
                        s.action { s.mutate("express", o.s("id"), generation = o.optInt("generation"),
                            expression = obj("notParticipating" to !(own?.optBoolean("notParticipating") ?: false))) }
                    })
                if (!deleted && o.s("kind") == "activity") DropdownMenuItem(
                    text = { Text("贴到白板") },
                    leadingIcon = { Icon(Icons.AutoMirrored.Outlined.StickyNote2, null) },
                    modifier = Modifier.semantics { testTag = "pin-activity-to-board-${o.s("id")}" },
                    onClick = {
                        expanded = false
                        s.pinWidgetToBoard(obj("kind" to "activity", "activityId" to o.s("id")), "M")
                    })
                val field = if (deleted) "wishRestore" else "wishDelete"
                DropdownMenuItem(text = { Text((if (own?.optBoolean(field) == true) "取消" else "") +
                    if (deleted) "支持恢复" else "希望删除") }, onClick = {
                    expanded = false
                    s.action { s.mutate("express", o.s("id"), generation = o.optInt("generation"),
                        expression = obj(field to !(own?.optBoolean(field) ?: false))) }
                })
                if (if (deleted) canRestore else canDelete) {
                    HorizontalDivider()
                    DropdownMenuItem(text = { Text(if (deleted) "恢复" else if (o.s("kind") == "day") "删除这一天" else "删除",
                        color = if (deleted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error) },
                        leadingIcon = { Icon(if (deleted) Icons.Outlined.Restore else Icons.Outlined.Delete, null) },
                        onClick = {
                            expanded = false
                            s.action {
                                s.mutate(if (deleted) "restore" else "delete", o.s("id"), generation = o.optInt("generation"))
                                if (!deleted) {
                                    val undoGeneration = s.objects().find { it.s("id") == o.s("id") }?.optInt("generation")
                                        ?: s.snapshot?.o("trip")?.optInt("generation") ?: o.optInt("generation") + 1
                                    scope.launch {
                                        if (host.showSnackbar("已删除", "撤销", duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed)
                                            s.action { s.mutate("restore", o.s("id"), generation = undoGeneration) }
                                    }
                                }
                            }
                        })
                }
            }
        }
    }
}
