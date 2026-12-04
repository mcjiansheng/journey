package wang.jscloud.journey

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Collections
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.json.JSONObject

private val WEEKDAYS_SHORT = arrayOf("日", "一", "二", "三", "四", "五", "六")

private fun widgetDateText(isoDate: String): String {
    if (isoDate.isBlank()) return ""
    return runCatching {
        val ld = LocalDate.parse(isoDate)
        val wd = ld.dayOfWeek.value % 7
        "${ld.monthValue}/${ld.dayOfMonth} 周${WEEKDAYS_SHORT[wd]}"
    }.getOrDefault("")
}

@Composable
private fun WidgetLibraryPreview(
    contentFields: JSONObject,
    sizeCode: String,
    scale: Double,
    snapshot: JSONObject?,
    store: JourneyStore,
    designColors: DesignTokens.Colors,
    palette: JourneyPalette,
    dark: Boolean,
) {
    val (bw, bh) = WIDGET_SIZES[sizeCode] ?: (168 to 168)
    val previewItem =
        remember(contentFields.toString(), sizeCode, scale) {
            val c = obj("type" to "widget").apply { merge(contentFields) }
            obj(
                "content" to c,
                "style" to obj("size" to sizeCode),
                "frame" to obj("x" to 0.0, "y" to 0.0, "w" to (bw * scale), "h" to (bh * scale)),
            )
        }
    val density = LocalDensity.current.density
    CompositionLocalProvider(LocalDensity provides remember(density) { boardWorldDensity(density) }) {
        BoardWidgetView(
            item = previewItem,
            snapshot = snapshot,
            store = store,
            designColors = designColors,
            palette = palette,
            dark = dark,
        )
    }
}

@Composable
fun BoardWidgetLibraryTab(
    snapshot: JSONObject?,
    store: JourneyStore,
    onSelectSpec: (BoardCreateSpec) -> Unit,
    designColors: DesignTokens.Colors,
    palette: JourneyPalette,
    dark: Boolean,
) {
    var query by remember { mutableStateOf("") }
    var selectedPlaceKey by remember { mutableStateOf<String?>(null) }
    var selectedDayId by remember { mutableStateOf<String?>(null) }
    val q = query.trim().lowercase()

    fun matches(vararg texts: String?): Boolean =
        q.isEmpty() || texts.any { !it.isNullOrBlank() && it.lowercase().contains(q) }

    val objects = snapshot?.a("objects")?.rows().orEmpty()
    val favorites = remember(objects) { objects.filter { it.s("kind") == "favorite" && it.s("state") == "active" } }
    val groups = remember(snapshot) { placeGroups(snapshot) }
    val days = remember(snapshot) { widgetVisibleDays(snapshot) }
    val trip = snapshot?.optJSONObject("trip")

    data class DayRowData(
        val day: JSONObject,
        val label: String,
        val dateText: String,
        val acts: List<JSONObject>,
        val located: Int,
    )

    val dayRows =
        remember(days, objects, trip) {
            days.map { d ->
                val acts = orderedActivities(objects, d.s("id"))
                DayRowData(
                    day = d,
                    label = widgetDayLabel(d, trip),
                    dateText = widgetDateText(d.o("payload").s("date")),
                    acts = acts,
                    located =
                        acts.count { a ->
                            val p = a.o("payload").optJSONObject("place")
                            p != null && p.dNullable("lng") != null && p.dNullable("lat") != null
                        },
                )
            }
        }

    val visibleDayRows =
        dayRows.filter { r ->
            matches(
                r.label,
                r.dateText,
                *r.acts.map { it.o("payload").s("title") }.toTypedArray(),
                *r.acts.map { it.o("payload").optJSONObject("place")?.s("name") }.toTypedArray(),
            )
        }
    val visibleFavorites =
        favorites.filter { f ->
            val p = f.o("payload")
            matches(p.s("name"), p.s("address"), p.s("category"))
        }

    val currentGroup = groups.find { it.s("key") == selectedPlaceKey } ?: groups.firstOrNull()
    val shownPlaces =
        if (q.isNotEmpty()) visibleFavorites
        else currentGroup?.a("favorites")?.rows().orEmpty()

    val todayIso =
        remember(trip?.s("timezone")) {
            runCatching {
                val tz = trip?.s("timezone")?.ifBlank { null }?.let(ZoneId::of) ?: ZoneId.systemDefault()
                ZonedDateTime.ofInstant(Instant.now(), tz).toLocalDate().toString()
            }.getOrDefault("")
        }
    val currentRow =
        visibleDayRows.find { it.day.s("id") == selectedDayId }
            ?: visibleDayRows.find { it.day.o("payload").s("date") == todayIso }
            ?: visibleDayRows.firstOrNull()
    val currentActs =
        currentRow?.let { row ->
            row.acts.filter { a ->
                val p = a.o("payload")
                matches(p.s("title"), p.optJSONObject("place")?.s("name"), row.label, row.dateText)
            }
        }.orEmpty()

    val online = rememberBoardOnlineStatus()

    CompositionLocalProvider(LocalBoardMapDetail provides online) {
        Column(
            modifier =
                Modifier.fillMaxWidth()
                    .heightIn(max = 430.dp)
                    .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("搜索活动、地点或第几天", fontSize = 13.sp) },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier =
                    Modifier.fillMaxWidth().semantics {
                        testTag = "board-widget-search"
                        contentDescription = "搜索小组件"
                    },
            )

            // 1. Overviews (Countdown / Clock / Expense)
            if (q.isEmpty()) {
                Text("概览", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = palette.muted)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf(
                        Triple("countdown", "倒计时", obj("kind" to "countdown")),
                        Triple("clock", "当地时间", obj("kind" to "clock")),
                        Triple("expense", "费用", obj("kind" to "expense")),
                    ).forEach { (kind, label, fields) ->
                        Surface(
                            modifier =
                                Modifier.weight(1f)
                                    .clickable { onSelectSpec(BoardCreateSpec.Widget(fields, "S")) }
                                    .semantics {
                                        testTag = "board-add-widget-$kind"
                                        contentDescription = "添加$label"
                                    },
                            shape = RoundedCornerShape(14.dp),
                            color = palette.card,
                            border = BorderStroke(1.dp, palette.border),
                        ) {
                            Column(
                                modifier = Modifier.padding(vertical = 8.dp, horizontal = 6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                WidgetLibraryPreview(
                                    contentFields = fields,
                                    sizeCode = "S",
                                    scale = 0.50,
                                    snapshot = snapshot,
                                    store = store,
                                    designColors = designColors,
                                    palette = palette,
                                    dark = dark,
                                )
                                Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = palette.text)
                            }
                        }
                    }
                }

                Text("新建", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = palette.muted)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Surface(
                        modifier =
                            Modifier.fillMaxWidth()
                                .clickable { onSelectSpec(BoardCreateSpec.Gallery) }
                                .semantics {
                                    testTag = "board-add-gallery"
                                    contentDescription = "添加图库"
                                },
                        shape = RoundedCornerShape(14.dp),
                        color = palette.card,
                        border = BorderStroke(1.dp, palette.border),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(Icons.Outlined.Collections, contentDescription = null, tint = palette.primary, modifier = Modifier.size(20.dp))
                            Column {
                                Text("图库", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = palette.text)
                                Text("先选多张照片，再放进同框图集", fontSize = 11.5.sp, color = palette.muted)
                            }
                        }
                    }
                }
            }

            // 2. Places (presets + individual places)
            if (groups.isNotEmpty() && (q.isEmpty() || visibleFavorites.isNotEmpty())) {
                Text(
                    "地点 ${if (q.isNotEmpty()) visibleFavorites.size else favorites.size}",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.muted,
                )
                if (q.isEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        groups.forEach { g ->
                            val key = g.s("key")
                            val isPreset = g.optBoolean("preset", false)
                            val mark = g.optJSONObject("mark")
                            val colorHex = if (isPreset && mark != null) markColors[mark.s("color")] else null
                            val mc = parseWidgetColorHex(colorHex, palette.primary)
                            val selected = currentGroup?.s("key") == key
                            val count = g.a("favorites").length()
                            Surface(
                                modifier =
                                    Modifier.clip(RoundedCornerShape(999.dp))
                                        .clickable { selectedPlaceKey = key }
                                        .semantics { testTag = "board-widget-place-group-$key" },
                                shape = RoundedCornerShape(999.dp),
                                color = if (selected) palette.selected else palette.page,
                                border = BorderStroke(1.dp, if (selected) palette.primary else palette.border),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Box(Modifier.size(8.dp).clip(CircleShape).background(if (isPreset) mc else palette.muted))
                                    Text(
                                        "${markGroupName(g)} $count",
                                        fontSize = 12.sp,
                                        color = if (selected) palette.primary else palette.text,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    )
                                }
                            }
                        }
                    }
                    if (currentGroup != null && !currentGroup.optBoolean("preset", false)) {
                        Text(
                            "这些地点还没有归类。在地图页给标记存为预设，同一预设的地点就能整类加入白板。",
                            fontSize = 12.sp,
                            color = palette.muted,
                        )
                    }
                    if (currentGroup != null && currentGroup.optBoolean("preset", false)) {
                        val mark = currentGroup.getJSONObject("mark")
                        val fields = obj("kind" to "places", "mark" to mark.copyJson())
                        val gName = markGroupName(currentGroup)
                        val gCount = currentGroup.a("favorites").length()
                        Surface(
                            modifier =
                                Modifier.fillMaxWidth()
                                    .clickable { onSelectSpec(BoardCreateSpec.Widget(fields, "M")) }
                                    .semantics {
                                        testTag = "board-add-widget-places"
                                        contentDescription = "整类加入：$gName"
                                    },
                            shape = RoundedCornerShape(16.dp),
                            color = palette.card,
                            border = BorderStroke(1.dp, palette.border),
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                WidgetLibraryPreview(
                                    contentFields = fields,
                                    sizeCode = "M",
                                    scale = 0.62,
                                    snapshot = snapshot,
                                    store = store,
                                    designColors = designColors,
                                    palette = palette,
                                    dark = dark,
                                )
                                Text("整类加入 · $gName $gCount 处", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = palette.text)
                            }
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    shownPlaces.forEach { f ->
                        val p = f.o("payload")
                        val fId = f.s("id")
                        val mark = effectiveMark(p)
                        val dotColor = parseWidgetColorHex(markColors[mark.s("color")], palette.primary)
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = palette.card,
                            border = BorderStroke(1.dp, palette.border),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Box(Modifier.size(12.dp).clip(CircleShape).background(dotColor))
                                Column(Modifier.weight(1f)) {
                                    Text(p.s("name"), fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = palette.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    val sub = p.s("address").ifEmpty { p.s("category") }.ifEmpty { "没有地址" }
                                    Text(sub, fontSize = 11.5.sp, color = palette.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Surface(
                                    modifier =
                                        Modifier.clip(RoundedCornerShape(10.dp))
                                            .clickable {
                                                onSelectSpec(
                                                    BoardCreateSpec.Widget(obj("kind" to "place", "favoriteId" to fId), "S")
                                                )
                                            }
                                            .semantics {
                                                testTag = "board-add-widget-place-$fId"
                                                contentDescription = "添加地点：${p.s("name")}"
                                            },
                                    shape = RoundedCornerShape(10.dp),
                                    color = palette.selected,
                                ) {
                                    Text("＋", color = palette.primary, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp))
                                }
                            }
                        }
                    }
                }
            }

            // 3. Days, Route, and Activities
            if (visibleDayRows.isNotEmpty() && currentRow != null) {
                Text("日程", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = palette.muted)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    visibleDayRows.forEach { r ->
                        val dId = r.day.s("id")
                        val selected = r == currentRow
                        Surface(
                            modifier =
                                Modifier.clip(RoundedCornerShape(12.dp))
                                    .clickable { selectedDayId = dId }
                                    .semantics { testTag = "board-widget-day-chip-$dId" },
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) palette.selected else palette.page,
                            border = BorderStroke(1.dp, if (selected) palette.primary else palette.border),
                        ) {
                            Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(r.label.replace(Regex("[第天]"), ""), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = if (selected) palette.primary else palette.text)
                                val shortD = r.dateText.substringBefore(' ')
                                if (shortD.isNotEmpty()) {
                                    Text(shortD, fontSize = 10.sp, color = if (selected) palette.primary else palette.muted)
                                }
                            }
                        }
                    }
                }

                Text(
                    "${currentRow.label} · ${if (currentRow.dateText.isNotEmpty()) currentRow.dateText + " · " else ""}${if (currentRow.acts.isNotEmpty()) "${currentRow.acts.size} 项安排" else "还没有安排"}",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.text,
                )

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val dayId = currentRow.day.s("id")
                    Surface(
                        modifier =
                            Modifier.weight(1f)
                                .clickable { onSelectSpec(BoardCreateSpec.Widget(obj("kind" to "day", "dayId" to dayId), "M")) }
                                .semantics {
                                    testTag = "board-add-widget-day-$dayId"
                                    contentDescription = "添加${currentRow.label}概览"
                                },
                        shape = RoundedCornerShape(14.dp),
                        color = palette.card,
                        border = BorderStroke(1.dp, palette.border),
                    ) {
                        Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            WidgetLibraryPreview(
                                contentFields = obj("kind" to "day", "dayId" to dayId),
                                sizeCode = "M",
                                scale = 0.42,
                                snapshot = snapshot,
                                store = store,
                                designColors = designColors,
                                palette = palette,
                                dark = dark,
                            )
                            Text("概览", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = palette.text)
                        }
                    }

                    if (currentRow.located >= 2) {
                        Surface(
                            modifier =
                                Modifier.weight(1f)
                                    .clickable { onSelectSpec(BoardCreateSpec.Widget(obj("kind" to "route", "dayId" to dayId), "M")) }
                                    .semantics {
                                        testTag = "board-add-widget-route-$dayId"
                                        contentDescription = "添加${currentRow.label}路线"
                                    },
                            shape = RoundedCornerShape(14.dp),
                            color = palette.card,
                            border = BorderStroke(1.dp, palette.border),
                        ) {
                            Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                WidgetLibraryPreview(
                                    contentFields = obj("kind" to "route", "dayId" to dayId),
                                    sizeCode = "M",
                                    scale = 0.42,
                                    snapshot = snapshot,
                                    store = store,
                                    designColors = designColors,
                                    palette = palette,
                                    dark = dark,
                                )
                                Text("路线", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = palette.text)
                            }
                        }
                    } else {
                        Surface(
                            modifier =
                                Modifier.weight(1f)
                                    .semantics { contentDescription = "路线不可用" },
                            shape = RoundedCornerShape(14.dp),
                            color = palette.page,
                            border = BorderStroke(1.dp, palette.border),
                        ) {
                            Column(
                                Modifier.padding(10.dp).height(88.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Text("至少 2 个有位置的安排才能显示路线", fontSize = 11.sp, color = palette.muted)
                                Spacer(Modifier.height(4.dp))
                                Text("路线", fontSize = 12.sp, color = palette.muted)
                            }
                        }
                    }
                }

                if (currentActs.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        currentActs.forEach { a ->
                            val aId = a.s("id")
                            val ap = a.o("payload")
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                color = palette.card,
                                border = BorderStroke(1.dp, palette.border),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    if (ap.optJSONObject("place") != null) {
                                        Icon(Icons.Outlined.LocationOn, contentDescription = null, tint = palette.primary, modifier = Modifier.size(16.dp))
                                    } else {
                                        Box(Modifier.size(7.dp).clip(CircleShape).background(palette.muted))
                                    }
                                    Column(Modifier.weight(1f)) {
                                        Text(ap.s("title"), fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = palette.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(widgetTimeLabel(ap).ifEmpty { "时间待定" }, fontSize = 11.5.sp, color = palette.muted)
                                    }
                                    Surface(
                                        modifier =
                                            Modifier.clip(RoundedCornerShape(8.dp))
                                                .clickable {
                                                    onSelectSpec(BoardCreateSpec.Widget(obj("kind" to "activity", "activityId" to aId), "S"))
                                                }
                                                .semantics {
                                                    testTag = "board-add-widget-act-s-$aId"
                                                    contentDescription = "以小号添加 ${ap.s("title")}"
                                                },
                                        shape = RoundedCornerShape(8.dp),
                                        color = palette.selected,
                                    ) {
                                        Text("小", color = palette.primary, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
                                    }
                                    Surface(
                                        modifier =
                                            Modifier.clip(RoundedCornerShape(8.dp))
                                                .clickable {
                                                    onSelectSpec(BoardCreateSpec.Widget(obj("kind" to "activity", "activityId" to aId), "M"))
                                                }
                                                .semantics {
                                                    testTag = "board-add-widget-act-m-$aId"
                                                    contentDescription = "以中号添加 ${ap.s("title")}"
                                                },
                                        shape = RoundedCornerShape(8.dp),
                                        color = palette.selected,
                                    ) {
                                        Text("中", color = palette.primary, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (q.isNotEmpty() && visibleDayRows.isEmpty() && visibleFavorites.isEmpty()) {
                Box(Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                    Text("没有找到「${query.trim()}」", color = palette.muted, fontSize = 14.sp)
                }
            }
        }
    }
}

@Composable
fun BoardPlaceScheduleDayDialog(
    days: List<JSONObject>,
    trip: JSONObject?,
    placeName: String,
    onSelectDay: (String) -> Unit,
    onDismiss: () -> Unit,
    palette: JourneyPalette,
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth().semantics { testTag = "board-schedule-place-dialog" },
            shape = RoundedCornerShape(22.dp),
            color = palette.elevated,
            shadowElevation = 8.dp,
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("加入哪一天", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = palette.text)
                    IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Outlined.Close, contentDescription = "关闭", tint = palette.muted)
                    }
                }
                Text("将「$placeName」加入行程：", fontSize = 13.sp, color = palette.muted)
                if (days.isEmpty()) {
                    Text("当前旅程没有可用的日程", fontSize = 13.sp, color = palette.muted)
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        days.forEach { d ->
                            val dayId = d.s("id")
                            val label = widgetDayLabel(d, trip)
                            val dateStr = d.o("payload").s("date")
                            val dateLabel = widgetDateText(dateStr).ifEmpty { "未定日期" }
                            Surface(
                                modifier =
                                    Modifier.fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable { onSelectDay(dayId) }
                                        .semantics { testTag = "board-schedule-day-$dayId" },
                                shape = RoundedCornerShape(12.dp),
                                color = palette.card,
                                border = BorderStroke(1.dp, palette.border),
                            ) {
                                Row(
                                    Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = palette.text)
                                    Text(dateLabel, fontSize = 12.5.sp, color = palette.muted)
                                }
                            }
                        }
                    }
                }
                HorizontalDivider(color = palette.border)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("取消") }
                }
            }
        }
    }
}
