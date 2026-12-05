package wang.jscloud.journey

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.Surface
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlin.math.max
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

val BOARD_PEN_SIZES = listOf(2, 4, 8)
const val BOARD_ERASER_RADIUS_DP = 10.0

val PEN_NAMES: Map<String, String> =
    linkedMapOf(
        "default" to "墨色",
        "accent" to "主题色",
        "red" to "红",
        "orange" to "橙",
        "blue" to "蓝",
        "purple" to "紫",
    )

val HL_NAMES: Map<String, String> =
    linkedMapOf(
        "yellow" to "黄",
        "green" to "绿",
        "blue" to "蓝",
        "pink" to "粉",
    )

data class BoardDraftStroke(
    val tool: String,
    val color: String,
    val size: Int,
    val points: List<Pair<Double, Double>>,
)

data class BoardEraserRingState(
    val screenX: Double,
    val screenY: Double,
)

/** Builds the boardItem payload for a finalized stroke matching Web `Board.jsx`. */
fun buildStrokeItemData(
    rawPoints: List<Pair<Double, Double>>,
    tool: String,
    color: String,
    size: Int,
    activeItems: List<JSONObject>,
): JSONObject? {
    if (rawPoints.size < 2) return null
    val finalized = finalizeStroke(rawPoints, ::simplify)
    val isHl = tool == "highlighter"
    val normalizedTool = if (isHl) "highlighter" else "pen"
    val normalizedColor =
        if (isHl) {
            if (color in HL) color else "yellow"
        } else {
            if (color in PEN) color else "default"
        }
    val normalizedSize =
        if (isHl) HL_WIDTH.toInt()
        else if (size in BOARD_PEN_SIZES) size
        else 4

    val ptsJson = JSONArray()
    for ((px, py) in finalized.points) {
        ptsJson.put(
            JSONArray().apply {
                put(px)
                put(py)
            }
        )
    }

    return obj(
        "content" to
            obj(
                "type" to "stroke",
                "tool" to normalizedTool,
                "points" to ptsJson,
            ),
        "style" to
            obj(
                "color" to normalizedColor,
                "size" to normalizedSize,
            ),
        "frame" to
            JSONObject().apply {
                put("x", finalized.frame.x)
                put("y", finalized.frame.y)
                put("w", finalized.frame.w)
                put("h", finalized.frame.h)
                put("scale", 1)
            },
        "z" to topZ(activeItems),
    )
}

/** Port of `eraseAt` hit detection in Web `Board.jsx`. */
fun findErasedStrokeIds(
    activeItems: List<JSONObject>,
    fromWorld: BoardPoint,
    toWorld: BoardPoint,
    viewK: Double,
    alreadyErased: Set<String> = emptySet(),
): List<String> {
    val safeK = max(BOARD_ZOOM_MIN, viewK)
    val hits = mutableListOf<String>()
    for (item in activeItems) {
        val id = item.s("id")
        if (id.isBlank() || id in alreadyErased) continue
        val content = itemContentObj(item)
        if (content.s("type") != "stroke" || itemLocked(item)) continue
        val style = itemStyleObj(item)
        val tool =
            if (content.s("tool") == "highlighter" || style.s("tool") == "highlighter") "highlighter"
            else "pen"
        val look = strokeLook(tool, style.s("color").ifBlank { null }, style.dNullable("size"))
        val radius = BOARD_ERASER_RADIUS_DP / safeK + look.width / 2.0
        if (strokeHit(item, fromWorld, toWorld, radius)) {
            hits.add(id)
        }
    }
    return hits
}

/** Generates a 5-point visible curve centered at `centerWorld` for drag-free TalkBack drawing. */
fun buildQuickA11yStrokePoints(
    centerWorld: BoardPoint,
    viewK: Double,
    offsetIndex: Int = 0,
): List<Pair<Double, Double>> {
    val safeK = max(BOARD_ZOOM_MIN, viewK)
    val spanX = 120.0 / safeK
    val ampY = 24.0 / safeK
    val dyOffset = (offsetIndex % 4 - 1.5) * (36.0 / safeK)
    val cx = centerWorld.x
    val cy = centerWorld.y + dyOffset
    return listOf(
        (cx - spanX * 0.5) to cy,
        (cx - spanX * 0.25) to (cy - ampY),
        cx to cy,
        (cx + spanX * 0.25) to (cy + ampY),
        (cx + spanX * 0.5) to cy,
    )
}

/** Converts quadratic stroke commands to a Compose `Path` scaled by canvas `densityScale`. */
fun buildStrokeCanvasPath(
    points: List<Pair<Double, Double>>,
    densityScale: Float,
): Path {
    val path = Path()
    val commands = strokeCommands(points)
    if (commands.isEmpty()) return path
    var curX = 0f
    var curY = 0f
    for (cmd in commands) {
        when (cmd) {
            is StrokeCommand.MoveTo -> {
                curX = cmd.x.toFloat() * densityScale
                curY = cmd.y.toFloat() * densityScale
                path.moveTo(curX, curY)
            }
            is StrokeCommand.RelLineTo -> {
                curX += cmd.dx.toFloat() * densityScale
                curY += cmd.dy.toFloat() * densityScale
                path.lineTo(curX, curY)
            }
            is StrokeCommand.LineTo -> {
                curX = cmd.x.toFloat() * densityScale
                curY = cmd.y.toFloat() * densityScale
                path.lineTo(curX, curY)
            }
            is StrokeCommand.QuadTo -> {
                curX = cmd.x.toFloat() * densityScale
                curY = cmd.y.toFloat() * densityScale
                path.quadraticTo(
                    cmd.cx.toFloat() * densityScale,
                    cmd.cy.toFloat() * densityScale,
                    curX,
                    curY,
                )
            }
        }
    }
    return path
}

@Composable
fun BoardDrawOptionsPill(
    activeTool: BoardTool,
    penColor: String,
    penSize: Int,
    hlColor: String,
    onChangePenColor: (String) -> Unit,
    onChangePenSize: (Int) -> Unit,
    onChangeHlColor: (String) -> Unit,
    designColors: DesignTokens.Colors,
    palette: JourneyPalette,
    modifier: Modifier = Modifier,
) {
    if (activeTool != BoardTool.PEN && activeTool != BoardTool.HIGHLIGHTER) return
    val groupLabel = if (activeTool == BoardTool.PEN) "画笔选项" else "荧光笔选项"
    Surface(
        modifier =
            modifier
                .widthIn(max = 390.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .semantics {
                    testTag = "board-draw-options"
                    contentDescription = groupLabel
                },
        shape = RoundedCornerShape(999.dp),
        color = palette.elevated.copy(alpha = if (palette.reducedTransparency) 1f else 0.94f),
        border = BorderStroke(1.dp, palette.border),
        shadowElevation = if (palette.reducedTransparency) 0.dp else 4.dp,
    ) {
        Row(
            modifier =
                Modifier.horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (activeTool == BoardTool.PEN) {
                PEN.forEach { (id, tokenRef) ->
                    val swatchColor = resolveBoardTokenColor(tokenRef, designColors)
                    val isSelected = penColor == id
                    SwatchButton(
                        color = swatchColor,
                        isSelected = isSelected,
                        label = "画笔颜色：${PEN_NAMES[id] ?: id}",
                        tag = "board-pen-color-$id",
                        palette = palette,
                        onClick = { onChangePenColor(id) },
                    )
                }
                VerticalDivider(modifier = Modifier.height(20.dp), color = palette.border)
                BOARD_PEN_SIZES.forEach { sz ->
                    val isSelected = penSize == sz
                    Surface(
                        modifier =
                            Modifier.size(30.dp)
                                .semantics {
                                    testTag = "board-pen-size-$sz"
                                    role = Role.RadioButton
                                    selected = isSelected
                                    contentDescription = "粗细 $sz 像素"
                                },
                        shape = CircleShape,
                        color = if (isSelected) palette.selected else Color.Transparent,
                        border =
                            if (isSelected) BorderStroke(1.5.dp, palette.primary)
                            else BorderStroke(1.dp, palette.border.copy(alpha = 0.6f)),
                        onClick = { onChangePenSize(sz) },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Box(
                                modifier =
                                    Modifier.size((sz * 1.5f).dp)
                                        .background(
                                            color = if (isSelected) palette.primary else palette.text,
                                            shape = CircleShape,
                                        )
                            )
                        }
                    }
                }
            } else {
                HL.forEach { (id, tokenRef) ->
                    val swatchColor = resolveBoardTokenColor(tokenRef, designColors)
                    val isSelected = hlColor == id
                    SwatchButton(
                        color = swatchColor,
                        isSelected = isSelected,
                        label = "荧光笔颜色：${HL_NAMES[id] ?: id}",
                        tag = "board-hl-color-$id",
                        palette = palette,
                        onClick = { onChangeHlColor(id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SwatchButton(
    color: Color,
    isSelected: Boolean,
    label: String,
    tag: String,
    palette: JourneyPalette,
    onClick: () -> Unit,
) {
    val ringBorder =
        if (isSelected) BorderStroke(2.dp, palette.elevated)
        else BorderStroke(1.dp, palette.border.copy(alpha = 0.5f))
    Box(
        modifier =
            Modifier.size(28.dp)
                .then(
                    if (isSelected) {
                        Modifier.border(2.dp, palette.primary, CircleShape).padding(2.dp)
                    } else {
                        Modifier
                    }
                )
                .background(color, CircleShape)
                .border(ringBorder, CircleShape)
                .clickable(onClick = onClick)
                .semantics {
                    testTag = tag
                    role = Role.RadioButton
                    selected = isSelected
                    contentDescription = label
                },
    )
}

@Composable
fun BoardDraftStrokeLayer(
    draft: BoardDraftStroke,
    designColors: DesignTokens.Colors,
    dark: Boolean,
) {
    if (draft.points.isEmpty()) return
    val look = strokeLook(draft.tool, draft.color, draft.size.toDouble())
    val strokeColor = resolveBoardTokenColor(look.stroke, designColors)
    val blendMode =
        if (draft.tool == "highlighter") {
            if (dark) BlendMode.Screen else BlendMode.Multiply
        } else {
            BlendMode.SrcOver
        }

    Canvas(
        modifier =
            Modifier.fillMaxSize()
                .zIndex(99999f)
                .semantics { testTag = "board-draft-stroke" },
    ) {
        val path = buildStrokeCanvasPath(draft.points, density)
        drawPath(
            path = path,
            color = strokeColor.copy(alpha = look.opacity.toFloat()),
            style =
                Stroke(
                    width = look.width.toFloat() * density,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            blendMode = blendMode,
        )
    }
}

@Composable
fun BoardEraserRingOverlay(
    ring: BoardEraserRingState,
    palette: JourneyPalette,
) {
    val sizeDp = BOARD_ERASER_RADIUS_DP.dp * 2
    Box(
        modifier =
            Modifier.offset {
                val rPx = (BOARD_ERASER_RADIUS_DP.toFloat() * density).roundToInt()
                IntOffset(
                    x = (ring.screenX * density).roundToInt() - rPx,
                    y = (ring.screenY * density).roundToInt() - rPx,
                )
            }
                .size(sizeDp)
                .shadow(elevation = 1.dp, shape = CircleShape)
                .background(palette.elevated.copy(alpha = 0.35f), CircleShape)
                .border(1.5.dp, palette.text.copy(alpha = 0.7f), CircleShape)
                .semantics { testTag = "board-eraser-ring" },
    )
}
