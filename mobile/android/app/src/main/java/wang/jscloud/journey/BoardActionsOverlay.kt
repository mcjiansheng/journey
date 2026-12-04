package wang.jscloud.journey

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.AlignHorizontalCenter
import androidx.compose.material.icons.outlined.AlignHorizontalLeft
import androidx.compose.material.icons.outlined.AlignHorizontalRight
import androidx.compose.material.icons.outlined.AlignVerticalBottom
import androidx.compose.material.icons.outlined.AlignVerticalCenter
import androidx.compose.material.icons.outlined.AlignVerticalTop
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.CropFree
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.FlipToBack
import androidx.compose.material.icons.outlined.FlipToFront
import androidx.compose.material.icons.outlined.FormatAlignCenter
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.ViewColumn
import androidx.compose.material.icons.outlined.ViewStream
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import org.json.JSONObject

private data class AlignOption(val mode: String, val label: String, val icon: ImageVector)

private val B3_ALIGN_OPTIONS =
    listOf(
        AlignOption("left", "左对齐", Icons.Outlined.AlignHorizontalLeft),
        AlignOption("hcenter", "水平居中", Icons.Outlined.AlignHorizontalCenter),
        AlignOption("right", "右对齐", Icons.Outlined.AlignHorizontalRight),
        AlignOption("top", "顶端对齐", Icons.Outlined.AlignVerticalTop),
        AlignOption("vcenter", "垂直居中", Icons.Outlined.AlignVerticalCenter),
        AlignOption("bottom", "底端对齐", Icons.Outlined.AlignVerticalBottom),
        AlignOption("hspace", "水平等距", Icons.Outlined.ViewColumn),
        AlignOption("vspace", "垂直等距", Icons.Outlined.ViewStream),
    )

@Composable
fun BoardActionsOverlay(
    items: List<JSONObject>,
    selectionBoundsWorld: BoardRect,
    view: BoardViewport,
    stageSize: BoardSize,
    activePop: String?,
    onTogglePop: (String?) -> Unit,
    onEdit: (JSONObject) -> Unit,
    onOpenTarget: (JSONObject) -> Unit = {},
    onSchedulePlace: (JSONObject) -> Unit = {},
    onGalleryAdd: (JSONObject) -> Unit = {},
    onSaveSticker: (JSONObject) -> Unit = {},
    onColor: (String) -> Unit,
    onStyleVariant: (String) -> Unit,
    onFrameStyle: (String) -> Unit = {},
    onMapStyle: (String) -> Unit = {},
    onAlign: (String) -> Unit,
    onWrapSection: () -> Unit,
    onFront: () -> Unit,
    onBack: () -> Unit,
    onDuplicate: () -> Unit,
    onToggleLock: () -> Unit,
    onDelete: () -> Unit,
    designColors: DesignTokens.Colors,
    palette: JourneyPalette,
) {
    if (items.isEmpty() || stageSize.w <= 0.0 || stageSize.h <= 0.0) return

    val density = LocalDensity.current.density
    val multi = items.size > 1
    val one = if (multi) null else items.first()
    val oneContent = one?.let(::itemContentObj)
    val oneType = oneContent?.s("type").orEmpty()
    val oneKind = oneContent?.s("kind").orEmpty()
    val locked = items.all(::itemLocked)
    val unlockedCount = items.count { !itemLocked(it) }
    val colorable = !locked && items.all { itemContentObj(it).s("type") in COLORABLE_TYPES }
    val currentColor = if (colorable) noteColor(itemStyleObj(items.first()).s("color").ifBlank { "yellow" }) else null
    val variants = if (one != null && !locked) boardVariantsFor(one) else null
    val frames = if (one != null && !locked) framesFor(one) else null
    val mapLooks = if (one != null && !locked && isMapWidget(one)) MAP_STYLES else null
    val canSchedulePlace = one != null && !locked && oneType == "widget" && oneKind == "place" && one.s("linkedActivityId").isEmpty()
    val openLabel = if (one != null && oneType == "widget") WIDGET_OPEN_LABELS[oneKind] else null
    val canEdit = one != null && !locked && oneType in setOf("note", "text", "todo", "section")
    val canGallery = one != null && !locked && oneType == "gallery"
    val canSaveSticker = one != null && oneType == "image" && oneContent?.s("assetId")?.isNotEmpty() == true
    val canWrapSection = multi && !locked && items.none { itemContentObj(it).s("type") == "section" }
    val showBar =
        multi ||
            locked ||
            canSchedulePlace ||
            openLabel != null ||
            canEdit ||
            canGallery ||
            canSaveSticker ||
            colorable ||
            variants != null ||
            frames != null ||
            mapLooks != null

    val tl = toScreen(BoardPoint(selectionBoundsWorld.x, selectionBoundsWorld.y), view)
    val br = toScreen(BoardPoint(selectionBoundsWorld.x + selectionBoundsWorld.w, selectionBoundsWorld.y + selectionBoundsWorld.h), view)
    val rectX = tl.x
    val rectY = tl.y
    val rectW = max(1.0, br.x - tl.x)
    val rectH = max(1.0, br.y - tl.y)

    val topSafe = 60.0
    val bottomLimit = max(topSafe + 60.0, stageSize.h - 136.0)
    val barHeight = 46.0
    val popHeight = if (activePop != null && showBar) 50.0 else 0.0
    val gapAbove = 50.0
    val gapBelow = 30.0
    val aboveY = rectY - gapAbove - barHeight
    val belowY = rectY + rectH + gapBelow
    val barBelow =
        if (aboveY - popHeight < topSafe) {
            belowY + barHeight + popHeight <= bottomLimit || (bottomLimit - (rectY + rectH)) >= (rectY - topSafe)
        } else {
            false
        }
    val barTopDp =
        (if (barBelow) min(belowY, bottomLimit - barHeight) else max(topSafe, aboveY)).coerceIn(topSafe, bottomLimit - barHeight)
    val popTopDp =
        if (activePop != null) {
            if (barBelow) min(stageSize.h - 120.0, barTopDp + barHeight + 8.0)
            else max(8.0, barTopDp - 8.0 - popHeight)
        } else {
            0.0
        }

    val barCenterX = (rectX + rectW / 2.0).coerceIn(130.0, max(130.0, stageSize.w - 130.0))
    val barLeftApprox = (barCenterX - 110.0).coerceIn(8.0, max(8.0, stageSize.w - 228.0))
    val barRightApprox = barLeftApprox + 190.0

    val railW = 46.0
    val railH = 228.0
    val rightX = rectX + rectW + 18.0
    val leftX = rectX - 18.0 - railW
    val railX =
        when {
            rightX + railW <= stageSize.w - 8.0 -> rightX
            leftX >= 8.0 -> leftX
            else -> max(8.0, stageSize.w - 8.0 - railW)
        }
    val overlapsBarHoriz = railX < barRightApprox && railX + railW > barLeftApprox
    val minRailY = if (!barBelow && overlapsBarHoriz) barTopDp + barHeight + 8.0 else topSafe
    val maxRailY = if (barBelow && overlapsBarHoriz) min(bottomLimit - railH, barTopDp - railH - 8.0) else bottomLimit - railH
    val railY = (rectY + rectH / 2.0 - railH / 2.0).coerceIn(minRailY, max(minRailY, maxRailY))

    val cardColor = palette.elevated.copy(alpha = if (palette.reducedTransparency) 1f else 0.96f)
    val elevation = if (palette.reducedTransparency) 0.dp else 4.dp

    Box(Modifier.fillMaxSize()) {
        // Pop-up bar (color / style / align)
        if (activePop != null && showBar) {
            Surface(
                modifier =
                    Modifier.offset {
                            IntOffset(
                                ((barCenterX - 140.0).coerceIn(8.0, max(8.0, stageSize.w - 288.0)) * density).roundToInt(),
                                (popTopDp * density).roundToInt(),
                            )
                        }
                        .widthIn(max = (stageSize.w - 16.0).coerceAtLeast(180.0).dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                        )
                        .semantics { testTag = "board-style-pop" },
                shape = RoundedCornerShape(999.dp),
                color = cardColor,
                border = BorderStroke(1.dp, palette.border),
                shadowElevation = elevation,
            ) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    when (activePop) {
                        "color" -> {
                            NOTE.keys.forEach { colorId ->
                                val swatchColor = resolveNoteCardColor(colorId, designColors)
                                val selected = currentColor == colorId
                                val name = NOTE_NAMES[colorId] ?: colorId
                                Box(
                                    modifier =
                                        Modifier.size(28.dp)
                                            .clip(CircleShape)
                                            .background(swatchColor)
                                            .border(
                                                width = if (selected) 2.5.dp else 1.dp,
                                                color = if (selected) palette.primary else palette.border,
                                                shape = CircleShape,
                                            )
                                            .clickable { onColor(colorId) }
                                            .semantics {
                                                testTag = "board-color-$colorId"
                                                contentDescription = "颜色：$name"
                                            }
                                )
                            }
                        }
                        "style" -> {
                            val currentVar = one?.let { itemStyleObj(it).s("variant").ifBlank { "plain" } } ?: "plain"
                            val currentFrame = one?.let { itemStyleObj(it).s("frameStyle").ifBlank { "none" } } ?: "none"
                            val currentMapLook = one?.let { itemStyleObj(it).s("mapStyle").ifBlank { "standard" } } ?: "standard"
                            if (mapLooks != null) {
                                Text("卡片", color = palette.muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                            variants?.forEach { (varId, varName) ->
                                val selected = currentVar == varId
                                Surface(
                                    modifier =
                                        Modifier.clip(RoundedCornerShape(999.dp))
                                            .clickable { onStyleVariant(varId) }
                                            .semantics {
                                                testTag = "board-variant-$varId"
                                                contentDescription = "样式：$varName"
                                            },
                                    shape = RoundedCornerShape(999.dp),
                                    color = if (selected) palette.selected else palette.page,
                                    border = BorderStroke(1.dp, if (selected) palette.primary else palette.border),
                                ) {
                                    Text(
                                        text = varName,
                                        color = if (selected) palette.primary else palette.text,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    )
                                }
                            }
                            frames?.forEach { (frameId, frameName) ->
                                val selected = currentFrame == frameId
                                Surface(
                                    modifier =
                                        Modifier.clip(RoundedCornerShape(999.dp))
                                            .clickable { onFrameStyle(frameId) }
                                            .semantics {
                                                testTag = "board-frame-$frameId"
                                                contentDescription = "相框：$frameName"
                                            },
                                    shape = RoundedCornerShape(999.dp),
                                    color = if (selected) palette.selected else palette.page,
                                    border = BorderStroke(1.dp, if (selected) palette.primary else palette.border),
                                ) {
                                    Text(
                                        text = frameName,
                                        color = if (selected) palette.primary else palette.text,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    )
                                }
                            }
                            if (mapLooks != null) {
                                VerticalDivider(modifier = Modifier.height(20.dp), color = palette.border)
                                Text("地图", color = palette.muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                mapLooks.forEach { (lookId, lookName) ->
                                    val selected = currentMapLook == lookId
                                    Surface(
                                        modifier =
                                            Modifier.clip(RoundedCornerShape(999.dp))
                                                .clickable { onMapStyle(lookId) }
                                                .semantics {
                                                    testTag = "board-map-style-$lookId"
                                                    contentDescription = "地图：$lookName"
                                                },
                                        shape = RoundedCornerShape(999.dp),
                                        color = if (selected) palette.selected else palette.page,
                                        border = BorderStroke(1.dp, if (selected) palette.primary else palette.border),
                                    ) {
                                        Text(
                                            text = lookName,
                                            color = if (selected) palette.primary else palette.text,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                        )
                                    }
                                }
                            }
                        }
                        "align" -> {
                            B3_ALIGN_OPTIONS.forEach { opt ->
                                val enabled = !((opt.mode == "hspace" || opt.mode == "vspace") && unlockedCount < 3)
                                IconButton(
                                    onClick = { onAlign(opt.mode) },
                                    enabled = enabled,
                                    modifier = Modifier.size(34.dp).semantics { testTag = "board-align-${opt.mode}" },
                                ) {
                                    Icon(
                                        opt.icon,
                                        contentDescription = opt.label,
                                        tint = if (enabled) palette.text else palette.muted.copy(alpha = 0.4f),
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Main Action Bar (edit / color / style / align / wrap-in-section)
        if (showBar) {
            Surface(
                modifier =
                    Modifier.offset {
                            IntOffset(
                                ((barCenterX - 110.0).coerceIn(8.0, max(8.0, stageSize.w - 228.0)) * density).roundToInt(),
                                (barTopDp * density).roundToInt(),
                            )
                        }
                        .widthIn(max = (stageSize.w - 16.0).coerceAtLeast(180.0).dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                        )
                        .semantics { testTag = "board-actions-bar" },
                shape = RoundedCornerShape(999.dp),
                color = cardColor,
                border = BorderStroke(1.dp, palette.border),
                shadowElevation = elevation,
            ) {
                Row(
                    modifier = Modifier.height(42.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (multi) {
                        Text(
                            text = "${items.size} 项",
                            color = palette.muted,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
                    }
                    val hasDoing = canSchedulePlace || openLabel != null || canEdit || canGallery || canSaveSticker
                    val hasLooks = colorable || variants != null || frames != null || mapLooks != null || (multi && unlockedCount >= 2) || canWrapSection
                    if (canSchedulePlace && one != null) {
                        Surface(
                            modifier =
                                Modifier.padding(horizontal = 2.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable { onSchedulePlace(one) }
                                    .semantics {
                                        testTag = "board-action-schedule-place"
                                        contentDescription = "加入行程"
                                    },
                            shape = RoundedCornerShape(999.dp),
                            color = palette.primary,
                        ) {
                            Text(
                                text = "加入行程",
                                color = palette.onPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                    if (openLabel != null && one != null) {
                        IconButton(
                            onClick = { onOpenTarget(one) },
                            modifier = Modifier.size(36.dp).semantics { testTag = "board-action-open" },
                        ) {
                            Icon(Icons.Outlined.OpenInNew, contentDescription = openLabel, tint = palette.text, modifier = Modifier.size(18.dp))
                        }
                    }
                    if (canEdit && one != null) {
                        val editLabel =
                            when (oneType) {
                                "todo" -> "编辑清单"
                                "section" -> "重命名分区"
                                else -> "编辑文字"
                            }
                        IconButton(
                            onClick = { onEdit(one) },
                            modifier = Modifier.size(36.dp).semantics { testTag = "board-action-edit" },
                        ) {
                            Icon(Icons.Outlined.Edit, contentDescription = editLabel, tint = palette.text, modifier = Modifier.size(18.dp))
                        }
                    }
                    if (canGallery && one != null) {
                        IconButton(
                            onClick = { onGalleryAdd(one) },
                            modifier = Modifier.size(36.dp).semantics { testTag = "board-action-gallery-add" },
                        ) {
                            Icon(Icons.Outlined.AddPhotoAlternate, contentDescription = "添加图片", tint = palette.text, modifier = Modifier.size(18.dp))
                        }
                        IconButton(
                            onClick = { onEdit(one) },
                            modifier = Modifier.size(36.dp).semantics { testTag = "board-action-gallery-crop" },
                        ) {
                            Icon(Icons.Outlined.Crop, contentDescription = "调整显示", tint = palette.text, modifier = Modifier.size(18.dp))
                        }
                    }
                    if (canSaveSticker && one != null) {
                        IconButton(
                            onClick = { onSaveSticker(one) },
                            modifier = Modifier.size(36.dp).semantics { testTag = "board-action-save-sticker" },
                        ) {
                            Icon(Icons.Outlined.FavoriteBorder, contentDescription = "收藏到我的表情", tint = palette.text, modifier = Modifier.size(18.dp))
                        }
                    }
                    if (hasDoing && hasLooks) {
                        VerticalDivider(modifier = Modifier.height(20.dp), color = palette.border)
                    }
                    if (colorable && currentColor != null) {
                        IconButton(
                            onClick = { onTogglePop(if (activePop == "color") null else "color") },
                            modifier =
                                Modifier.size(36.dp).semantics {
                                    testTag = "board-action-color"
                                    contentDescription = "颜色"
                                },
                        ) {
                            Box(
                                Modifier.size(18.dp)
                                    .clip(CircleShape)
                                    .background(resolveNoteCardColor(currentColor, designColors))
                                    .border(1.5.dp, if (activePop == "color") palette.primary else palette.border, CircleShape)
                            )
                        }
                    }
                    if (variants != null || frames != null || mapLooks != null) {
                        IconButton(
                            onClick = { onTogglePop(if (activePop == "style") null else "style") },
                            modifier = Modifier.size(36.dp).semantics { testTag = "board-action-style" },
                        ) {
                            Icon(
                                Icons.Outlined.Palette,
                                contentDescription = "样式",
                                tint = if (activePop == "style") palette.primary else palette.text,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    if (multi && unlockedCount >= 2) {
                        IconButton(
                            onClick = { onTogglePop(if (activePop == "align") null else "align") },
                            modifier = Modifier.size(36.dp).semantics { testTag = "board-action-align" },
                        ) {
                            Icon(
                                Icons.Outlined.FormatAlignCenter,
                                contentDescription = "对齐与分布",
                                tint = if (activePop == "align") palette.primary else palette.text,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    if (canWrapSection) {
                        IconButton(
                            onClick = onWrapSection,
                            modifier = Modifier.size(36.dp).semantics { testTag = "board-action-wrap-section" },
                        ) {
                            Icon(Icons.Outlined.CropFree, contentDescription = "框进分区", tint = palette.text, modifier = Modifier.size(18.dp))
                        }
                    }
                    if (locked) {
                        Text(
                            text = "已锁定",
                            color = palette.muted,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
                    }
                }
            }
        }

        // Arrange Rail (front / back / duplicate / lock / delete)
        Surface(
            modifier =
                Modifier.offset { IntOffset((railX * density).roundToInt(), (railY * density).roundToInt()) }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    )
                    .semantics { testTag = "board-arrange-rail" },
            shape = RoundedCornerShape(999.dp),
            color = cardColor,
            border = BorderStroke(1.dp, palette.border),
            shadowElevation = elevation,
        ) {
            Column(
                modifier = Modifier.padding(vertical = 6.dp, horizontal = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                IconButton(
                    onClick = onFront,
                    modifier = Modifier.size(36.dp).semantics { testTag = "board-arrange-front" },
                ) {
                    Icon(Icons.Outlined.FlipToFront, contentDescription = "置于顶层", tint = palette.text, modifier = Modifier.size(18.dp))
                }
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.size(36.dp).semantics { testTag = "board-arrange-back" },
                ) {
                    Icon(Icons.Outlined.FlipToBack, contentDescription = "置于底层", tint = palette.text, modifier = Modifier.size(18.dp))
                }
                IconButton(
                    onClick = onDuplicate,
                    modifier = Modifier.size(36.dp).semantics { testTag = "board-arrange-duplicate" },
                ) {
                    Icon(Icons.Outlined.ContentCopy, contentDescription = "复制一份", tint = palette.text, modifier = Modifier.size(18.dp))
                }
                IconButton(
                    onClick = onToggleLock,
                    modifier = Modifier.size(36.dp).semantics { testTag = "board-arrange-lock" },
                ) {
                    Icon(
                        if (locked) Icons.Outlined.LockOpen else Icons.Outlined.Lock,
                        contentDescription = if (locked) "解锁" else "锁定",
                        tint = if (locked) palette.primary else palette.text,
                        modifier = Modifier.size(18.dp),
                    )
                }
                HorizontalDivider(modifier = Modifier.size(width = 24.dp, height = 1.dp), color = palette.border)
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.size(36.dp).semantics { testTag = "board-arrange-delete" },
                ) {
                    Icon(Icons.Outlined.DeleteOutline, contentDescription = "删除", tint = palette.danger, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}
