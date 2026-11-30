package wang.jscloud.journey

import androidx.compose.ui.graphics.Color

val BOARD_KRAFT_BG = Color(0xFFCFAE82)
val BOARD_KRAFT_INK = Color(0xFF3C2A16)

fun boardTapeColor(dark: Boolean): Color =
    if (dark) Color(0xA0E9D48F) else Color(0xB8F3E3A6)

fun boardDesignColors(store: JourneyStore, dark: Boolean): DesignTokens.Colors {
    val paletteName = store.user?.o("preferences")?.s("palette", "forest") ?: "forest"
    return DesignTokens.palette(paletteName, dark)
}

/**
 * Resolve CSS variable references stored in `PEN`, `HL`, `NOTE` (and `strokeLook`)
 * against the generated [DesignTokens.Colors] for light/dark themes and forest/atlas palettes.
 */
fun resolveBoardTokenColor(cssVar: String, colors: DesignTokens.Colors): Color =
    when (cssVar) {
        "var(--ink-default)", "var(--text)" -> colors.text
        "var(--ink-accent)", "var(--accent)" -> colors.primary
        "var(--ink-red)" -> colors.inkRed
        "var(--danger)" -> colors.danger
        "var(--ink-orange)" -> colors.inkOrange
        "var(--ink-blue)" -> colors.inkBlue
        "var(--ink-purple)" -> colors.inkPurple
        "var(--hl-yellow)" -> colors.hlYellow
        "var(--hl-green)" -> colors.hlGreen
        "var(--hl-blue)" -> colors.hlBlue
        "var(--hl-pink)" -> colors.hlPink
        "var(--note-yellow)" -> colors.noteYellow
        "var(--note-green)" -> colors.noteGreen
        "var(--note-blue)" -> colors.noteBlue
        "var(--note-pink)" -> colors.notePink
        "var(--note-purple)" -> colors.notePurple
        "var(--note-gray)" -> colors.noteGray
        "var(--surface)" -> colors.surface
        "var(--muted)" -> colors.muted
        "var(--border)" -> colors.border
        else -> colors.text
    }

fun resolveNoteCardColor(colorKey: String?, colors: DesignTokens.Colors): Color {
    val cssVar = NOTE[noteColor(colorKey)] ?: NOTE.getValue("yellow")
    return resolveBoardTokenColor(cssVar, colors)
}
