package wang.jscloud.journey

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BoardStickerSheet(
    snapshot: JSONObject? = null,
    store: JourneyStore? = null,
    tripId: String = "",
    recentEmoji: List<String>,
    stickers: List<JSONObject> = emptyList(),
    stickerUploading: Boolean = false,
    onUploadSticker: () -> Unit = {},
    onRemoveSticker: (String) -> Unit = {},
    onSelectSpec: (BoardCreateSpec) -> Unit,
    onDismiss: () -> Unit,
    designColors: DesignTokens.Colors,
    palette: JourneyPalette,
) {
    val context = LocalContext.current
    val catalog = remember(context) { loadEmojiCatalog(context) }
    var tab by remember { mutableStateOf("widget") }
    var query by remember { mutableStateOf("") }
    var activeGroup by remember(recentEmoji.isNotEmpty()) {
        mutableStateOf(if (recentEmoji.isNotEmpty()) "recent" else catalog.groups.firstOrNull()?.id ?: "smileys")
    }

    LaunchedEffect(tab) {
        if (tab == "emoji" && store != null) {
            runCatching { store.refreshUserProfile() }
        }
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.elevated,
        contentColor = palette.text,
        modifier = Modifier.semantics { testTag = "board-sticker-sheet" },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("贴纸与小组件", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = palette.text)
                IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Outlined.Close, contentDescription = "关闭", tint = palette.muted)
                }
            }

            TabRow(
                selectedTabIndex = when (tab) { "widget" -> 0; "note" -> 1; else -> 2 },
                containerColor = palette.page,
                contentColor = palette.primary,
                modifier = Modifier.clip(RoundedCornerShape(12.dp)),
            ) {
                Tab(
                    selected = tab == "widget",
                    onClick = { tab = "widget" },
                    text = { Text("小组件") },
                    modifier = Modifier.semantics { testTag = "board-panel-tab-widget" },
                )
                Tab(
                    selected = tab == "note",
                    onClick = { tab = "note" },
                    text = { Text("便签") },
                    modifier = Modifier.semantics { testTag = "board-panel-tab-note" },
                )
                Tab(
                    selected = tab == "emoji",
                    onClick = { tab = "emoji" },
                    text = { Text("表情") },
                    modifier = Modifier.semantics { testTag = "board-panel-tab-emoji" },
                )
            }

            if (tab == "widget" && store != null) {
                BoardWidgetLibraryTab(
                    snapshot = snapshot,
                    store = store,
                    onSelectSpec = { spec ->
                        onSelectSpec(spec)
                        onDismiss()
                    },
                    designColors = designColors,
                    palette = palette,
                    dark = palette.dark,
                )
            } else if (tab == "note") {
                Text("彩色便签", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = palette.muted)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    NOTE.keys.forEach { colorId ->
                        val bg = resolveNoteCardColor(colorId, designColors)
                        val name = NOTE_NAMES[colorId] ?: colorId
                        Surface(
                            modifier =
                                Modifier.weight(1f)
                                    .aspectRatio(1f)
                                    .clickable {
                                        onSelectSpec(BoardCreateSpec.Note(colorId))
                                        onDismiss()
                                    }
                                    .semantics {
                                        testTag = "board-add-note-$colorId"
                                        contentDescription = "添加${name}便签"
                                    },
                            shape = RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp, bottomEnd = 16.dp, bottomStart = 6.dp),
                            color = bg,
                            border = BorderStroke(1.dp, palette.border),
                            shadowElevation = 2.dp,
                        ) {}
                    }
                }

                Spacer(Modifier.height(4.dp))
                Text("待办与分区", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = palette.muted)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Surface(
                        modifier =
                            Modifier.weight(1f)
                                .clickable {
                                    onSelectSpec(BoardCreateSpec.Todo)
                                    onDismiss()
                                }
                                .semantics {
                                    testTag = "board-add-todo"
                                    contentDescription = "添加待办"
                                },
                        shape = RoundedCornerShape(14.dp),
                        color = palette.card,
                        border = BorderStroke(1.dp, palette.border),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(Icons.Outlined.CheckBox, contentDescription = null, tint = palette.primary)
                            Text("待办", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = palette.text)
                        }
                    }

                    Surface(
                        modifier =
                            Modifier.weight(1f)
                                .clickable {
                                    onSelectSpec(BoardCreateSpec.Section())
                                    onDismiss()
                                }
                                .semantics {
                                    testTag = "board-add-section"
                                    contentDescription = "添加分区"
                                },
                        shape = RoundedCornerShape(14.dp),
                        color = palette.card,
                        border = BorderStroke(1.dp, palette.border),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(Icons.Outlined.Dashboard, contentDescription = null, tint = palette.primary)
                            Text("分区", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = palette.text)
                        }
                    }
                }
            } else {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("搜索表情，例如 开心、美食、飞机", fontSize = 13.sp) },
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier =
                        Modifier.fillMaxWidth().semantics {
                            testTag = "board-emoji-search"
                            contentDescription = "搜索表情"
                        },
                )

                val trimmedQuery = query.trim()
                if (trimmedQuery.isEmpty() && store != null) {
                    Box(
                        modifier =
                            Modifier.fillMaxWidth()
                                .heightIn(max = 180.dp)
                                .verticalScroll(rememberScrollState()),
                    ) {
                        BoardMyStickersSection(
                            store = store,
                            tripId = tripId,
                            stickers = stickers,
                            uploading = stickerUploading,
                            onUploadSticker = onUploadSticker,
                            onSelectSticker = { st ->
                                onSelectSpec(BoardCreateSpec.Sticker(st))
                                onDismiss()
                            },
                            onRemoveSticker = onRemoveSticker,
                            palette = palette,
                        )
                    }
                }
                val shown =
                    remember(trimmedQuery, activeGroup, recentEmoji, catalog) {
                        if (trimmedQuery.isNotEmpty()) {
                            searchEmoji(catalog, trimmedQuery)
                        } else if (activeGroup == "recent") {
                            recentEmoji
                        } else {
                            (catalog.groups.find { it.id == activeGroup } ?: catalog.groups.firstOrNull())
                                ?.items
                                ?.map { it.char }
                                .orEmpty()
                        }
                    }

                if (trimmedQuery.isEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (recentEmoji.isNotEmpty()) {
                            EmojiCategoryChip(
                                icon = "🕘",
                                label = "最近",
                                selected = activeGroup == "recent",
                                palette = palette,
                                onClick = { activeGroup = "recent" },
                            )
                        }
                        catalog.groups.forEach { g ->
                            EmojiCategoryChip(
                                icon = g.icon,
                                label = g.label,
                                selected = activeGroup == g.id,
                                palette = palette,
                                onClick = { activeGroup = g.id },
                            )
                        }
                    }
                }

                if (trimmedQuery.isNotEmpty() && shown.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxWidth().height(160.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("没有找到「$trimmedQuery」", color = palette.muted, fontSize = 14.sp)
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(6),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 180.dp, max = 300.dp),
                        contentPadding = PaddingValues(vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(shown, key = { it }) { ch ->
                            Surface(
                                modifier =
                                    Modifier.aspectRatio(1f)
                                        .clickable {
                                            onSelectSpec(BoardCreateSpec.Emoji(ch))
                                            onDismiss()
                                        }
                                        .semantics {
                                            testTag = "board-emoji-$ch"
                                            contentDescription = "添加表情 $ch"
                                        },
                                shape = RoundedCornerShape(10.dp),
                                color = palette.page,
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(ch, fontSize = 26.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmojiCategoryChip(
    icon: String,
    label: String,
    selected: Boolean,
    palette: JourneyPalette,
    onClick: () -> Unit,
) {
    Surface(
        modifier =
            Modifier.clip(RoundedCornerShape(999.dp))
                .clickable(onClick = onClick)
                .semantics { contentDescription = label },
        shape = RoundedCornerShape(999.dp),
        color = if (selected) palette.selected else palette.page,
        border = BorderStroke(1.dp, if (selected) palette.primary else palette.border),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(icon, fontSize = 14.sp)
            Text(
                label,
                fontSize = 12.sp,
                color = if (selected) palette.primary else palette.text,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            )
        }
    }
}
