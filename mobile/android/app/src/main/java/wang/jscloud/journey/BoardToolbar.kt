package wang.jscloud.journey

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.StickyNote2
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoFixNormal
import androidx.compose.material.icons.outlined.BorderColor
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FitScreen
import androidx.compose.material.icons.outlined.GridOn
import androidx.compose.material.icons.outlined.HighlightAlt
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.NearMe
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

@Composable
fun BoardToolbar(
    activeTool: BoardTool,
    panelOpen: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    onSelectTool: (BoardTool) -> Unit,
    onTogglePanel: () -> Unit,
    onPickImages: () -> Unit = {},
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    palette: JourneyPalette,
    modifier: Modifier = Modifier,
    penColor: String = "default",
    hlColor: String = "yellow",
    designColors: DesignTokens.Colors? = null,
) {
    val penDotColor =
        designColors?.let { resolveBoardTokenColor(PEN[penColor] ?: PEN.getValue("default"), it) }
    val hlDotColor =
        designColors?.let { resolveBoardTokenColor(HL[hlColor] ?: HL.getValue("yellow"), it) }

    Surface(
        modifier =
            modifier
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .semantics { testTag = "board-toolbar" },
        shape = RoundedCornerShape(999.dp),
        color = palette.elevated.copy(alpha = if (palette.reducedTransparency) 1f else 0.94f),
        border = BorderStroke(1.dp, palette.border),
        shadowElevation = if (palette.reducedTransparency) 0.dp else 4.dp,
    ) {
        Row(
            modifier =
                Modifier.height(46.dp)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            IconButton(
                onClick = onUndo,
                enabled = canUndo,
                modifier = Modifier.size(34.dp).semantics { testTag = "board-tool-undo" },
            ) {
                Icon(
                    Icons.AutoMirrored.Outlined.Undo,
                    contentDescription = "撤销",
                    tint = if (canUndo) palette.text else palette.muted.copy(alpha = 0.4f),
                    modifier = Modifier.size(18.dp),
                )
            }
            IconButton(
                onClick = onRedo,
                enabled = canRedo,
                modifier = Modifier.size(34.dp).semantics { testTag = "board-tool-redo" },
            ) {
                Icon(
                    Icons.AutoMirrored.Outlined.Redo,
                    contentDescription = "重做",
                    tint = if (canRedo) palette.text else palette.muted.copy(alpha = 0.4f),
                    modifier = Modifier.size(18.dp),
                )
            }

            VerticalDivider(modifier = Modifier.height(20.dp).padding(horizontal = 2.dp), color = palette.border)

            ToolToggleButton(
                icon = Icons.Outlined.NearMe,
                label = "选择",
                isSelected = activeTool == BoardTool.SELECT,
                tag = "board-tool-select",
                palette = palette,
                onClick = { onSelectTool(BoardTool.SELECT) },
            )
            ToolToggleButton(
                icon = Icons.Outlined.HighlightAlt,
                label = "框选",
                isSelected = activeTool == BoardTool.MARQUEE,
                tag = "board-tool-marquee",
                palette = palette,
                onClick = { onSelectTool(BoardTool.MARQUEE) },
            )
            ToolToggleButton(
                icon = Icons.Outlined.TextFields,
                label = "文字",
                isSelected = activeTool == BoardTool.TEXT,
                tag = "board-tool-text",
                palette = palette,
                onClick = { onSelectTool(BoardTool.TEXT) },
            )
            ToolToggleButton(
                icon = Icons.Outlined.Edit,
                label = "画笔",
                isSelected = activeTool == BoardTool.PEN,
                tag = "board-tool-pen",
                palette = palette,
                dotColor = penDotColor,
                onClick = { onSelectTool(BoardTool.PEN) },
            )
            ToolToggleButton(
                icon = Icons.Outlined.BorderColor,
                label = "荧光笔",
                isSelected = activeTool == BoardTool.HIGHLIGHTER,
                tag = "board-tool-highlighter",
                palette = palette,
                dotColor = hlDotColor,
                onClick = { onSelectTool(BoardTool.HIGHLIGHTER) },
            )
            ToolToggleButton(
                icon = Icons.Outlined.AutoFixNormal,
                label = "橡皮",
                isSelected = activeTool == BoardTool.ERASER,
                tag = "board-tool-eraser",
                palette = palette,
                onClick = { onSelectTool(BoardTool.ERASER) },
            )

            VerticalDivider(modifier = Modifier.height(20.dp).padding(horizontal = 2.dp), color = palette.border)

            ToolToggleButton(
                icon = Icons.AutoMirrored.Outlined.StickyNote2,
                label = "贴纸",
                isSelected = panelOpen,
                tag = "board-tool-sticker",
                palette = palette,
                onClick = onTogglePanel,
            )
            ToolToggleButton(
                icon = Icons.Outlined.Image,
                label = "上传图片",
                isSelected = false,
                tag = "board-tool-upload",
                palette = palette,
                onClick = onPickImages,
            )
        }
    }
}

@Composable
private fun ToolToggleButton(
    icon: ImageVector,
    label: String,
    isSelected: Boolean,
    tag: String,
    palette: JourneyPalette,
    dotColor: Color? = null,
    onClick: () -> Unit,
) {
    Surface(
        modifier =
            Modifier.size(width = 34.dp, height = 38.dp)
                .semantics {
                    testTag = tag
                    role = Role.Tab
                    selected = isSelected
                    contentDescription = label
                },
        shape = RoundedCornerShape(999.dp),
        color = if (isSelected) palette.selected else Color.Transparent,
        onClick = onClick,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                icon,
                contentDescription = null,
                tint = if (isSelected) palette.primary else palette.text,
                modifier = Modifier.size(18.dp),
            )
            if (dotColor != null) {
                Box(
                    modifier =
                        Modifier.align(Alignment.BottomCenter)
                            .offset(y = (-3).dp)
                            .size(6.dp)
                            .background(dotColor, CircleShape)
                            .border(1.dp, palette.elevated, CircleShape)
                )
            }
        }
    }
}

@Composable
fun BoardZoomAndSnapPill(
    zoomK: Double,
    snapOn: Boolean,
    onZoomOut: () -> Unit,
    onToggleZoom: () -> Unit,
    onZoomIn: () -> Unit,
    onZoom100: () -> Unit,
    onToggleSnap: () -> Unit,
    onFitContent: () -> Unit,
    palette: JourneyPalette,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier =
            modifier
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .semantics { testTag = "board-zoom-bar" },
        shape = RoundedCornerShape(999.dp),
        color = palette.elevated.copy(alpha = if (palette.reducedTransparency) 1f else 0.94f),
        border = BorderStroke(1.dp, palette.border),
        shadowElevation = if (palette.reducedTransparency) 0.dp else 4.dp,
    ) {
        Row(
            modifier = Modifier.height(40.dp).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            IconButton(
                onClick = onZoomOut,
                modifier = Modifier.size(34.dp).semantics { testTag = "board-zoom-out" },
            ) {
                Icon(Icons.Outlined.Remove, contentDescription = "缩小", tint = palette.text, modifier = Modifier.size(17.dp))
            }

            Box(
                modifier =
                    Modifier.height(32.dp)
                        .clickable(onClick = onToggleZoom)
                        .padding(horizontal = 6.dp)
                        .semantics {
                            testTag = "board-zoom-value"
                            contentDescription = "当前缩放 ${(zoomK * 100).roundToInt()}%"
                        },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "${(zoomK * 100).roundToInt()}%",
                    color = palette.text,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }

            IconButton(
                onClick = onZoomIn,
                modifier = Modifier.size(34.dp).semantics { testTag = "board-zoom-in" },
            ) {
                Icon(Icons.Outlined.Add, contentDescription = "放大", tint = palette.text, modifier = Modifier.size(17.dp))
            }

            VerticalDivider(modifier = Modifier.height(18.dp).padding(horizontal = 2.dp), color = palette.border)

            TextButton(
                onClick = onZoom100,
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                modifier = Modifier.height(32.dp).semantics { testTag = "board-zoom-100" },
            ) {
                Text("100%", fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            }

            Surface(
                modifier =
                    Modifier.size(34.dp)
                        .semantics {
                            testTag = "board-snap-toggle"
                            contentDescription = if (snapOn) "对齐吸附：开（点按关闭）" else "对齐吸附：关（点按开启）"
                            stateDescription = if (snapOn) "开" else "关"
                        },
                shape = RoundedCornerShape(999.dp),
                color = if (snapOn) palette.selected else Color.Transparent,
                onClick = onToggleSnap,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Outlined.GridOn,
                        contentDescription = null,
                        tint = if (snapOn) palette.primary else palette.muted,
                        modifier = Modifier.size(17.dp),
                    )
                }
            }

            IconButton(
                onClick = onFitContent,
                modifier = Modifier.size(34.dp).semantics { testTag = "board-zoom-fit" },
            ) {
                Icon(Icons.Outlined.FitScreen, contentDescription = "适应全板", tint = palette.text, modifier = Modifier.size(17.dp))
            }
        }
    }
}
