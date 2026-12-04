package wang.jscloud.journey

import android.content.Context
import java.text.BreakIterator
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

const val BOARD_SNAP_PREF_KEY = "journey.boardSnap"
const val BOARD_RECENT_EMOJI_PREF_KEY = "journey.recentEmoji"
const val BOARD_RECENT_EMOJI_MAX = 24
private const val BOARD_PREFS_FILE = "journey-board-prefs"

data class EmojiEntry(val char: String, val name: String)

data class EmojiGroup(
    val id: String,
    val label: String,
    val icon: String,
    val items: List<EmojiEntry>,
)

data class EmojiCatalog(
    val groups: List<EmojiGroup>,
    val zh: Map<String, String>,
    val names: Map<String, String>,
)

fun parseEmojiCatalog(jsonText: String): EmojiCatalog {
    val root = JSONObject(jsonText)
    val groupsArr = root.optJSONArray("groups") ?: JSONArray()
    val groups = ArrayList<EmojiGroup>(groupsArr.length())
    val names = LinkedHashMap<String, String>()

    for (i in 0 until groupsArr.length()) {
        val g = groupsArr.optJSONObject(i) ?: continue
        val itemsArr = g.optJSONArray("items") ?: JSONArray()
        val entries = ArrayList<EmojiEntry>(itemsArr.length())
        for (j in 0 until itemsArr.length()) {
            val pair = itemsArr.optJSONArray(j) ?: continue
            val ch = pair.optString(0, "")
            val en = pair.optString(1, "")
            if (ch.isNotEmpty()) {
                entries.add(EmojiEntry(ch, en))
                names[ch] = en
            }
        }
        groups.add(
            EmojiGroup(
                id = g.s("id"),
                label = g.s("label"),
                icon = g.s("icon"),
                items = entries,
            )
        )
    }

    val zhObj = root.optJSONObject("zh") ?: JSONObject()
    val zh = LinkedHashMap<String, String>()
    val keys = zhObj.keys()
    while (keys.hasNext()) {
        val k = keys.next()
        val v = zhObj.optString(k, "")
        if (v.isNotEmpty()) zh[k] = v
    }
    return EmojiCatalog(groups = groups, zh = zh, names = names)
}

@Volatile private var cachedEmojiCatalog: EmojiCatalog? = null

fun loadEmojiCatalog(context: Context): EmojiCatalog {
    cachedEmojiCatalog?.let { return it }
    val json =
        context.assets.open("emoji-data.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
    return parseEmojiCatalog(json).also { cachedEmojiCatalog = it }
}

/** Splits a string into user-perceived grapheme clusters (`Intl.Segmenter` equivalent). */
fun splitGraphemes(text: String): List<String> {
    if (text.isEmpty()) return emptyList()
    val it = BreakIterator.getCharacterInstance(Locale.SIMPLIFIED_CHINESE)
    it.setText(text)
    val out = mutableListOf<String>()
    var start = it.first()
    var end = it.next()
    while (end != BreakIterator.DONE) {
        out.add(text.substring(start, end))
        start = end
        end = it.next()
    }
    return out
}

/**
 * Search emoji by Chinese keyword (`EMOJI_ZH`), group label, or item name.
 * Exact port of `BoardStickerPanel.jsx:844-868`.
 */
fun searchEmoji(catalog: EmojiCatalog, query: String): List<String> {
    val q = query.trim().lowercase(Locale.ROOT)
    if (q.isEmpty()) return emptyList()
    val out = mutableListOf<String>()
    val seen = LinkedHashSet<String>()

    fun push(ch: String) {
        if (seen.add(ch)) out.add(ch)
    }

    catalog.zh[q]?.let { chars -> splitGraphemes(chars).forEach(::push) }
    for (g in catalog.groups) {
        if (q in g.label.lowercase(Locale.ROOT) || g.label.lowercase(Locale.ROOT) in q) {
            g.items.forEach { push(it.char) }
        }
    }
    val keys = catalog.zh.keys.sortedByDescending { it.length }
    for (key in keys) {
        if (key == q) continue
        val keyLow = key.lowercase(Locale.ROOT)
        if (!(q in keyLow || keyLow in q)) continue
        splitGraphemes(catalog.zh.getValue(key)).forEach(::push)
    }
    for (g in catalog.groups) {
        for (item in g.items) {
            if (q in item.name.lowercase(Locale.ROOT)) push(item.char)
        }
    }
    return out.take(160)
}

fun recordRecentEmoji(current: List<String>, char: String): List<String> {
    if (char.isEmpty()) return current
    return (listOf(char) + current.filter { it != char }).take(BOARD_RECENT_EMOJI_MAX)
}

object BoardLocalPrefs {
    fun isSnapEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(BOARD_PREFS_FILE, Context.MODE_PRIVATE)
        return prefs.getString(BOARD_SNAP_PREF_KEY, "on") != "off"
    }

    fun setSnapEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(BOARD_PREFS_FILE, Context.MODE_PRIVATE)
        prefs.edit().putString(BOARD_SNAP_PREF_KEY, if (enabled) "on" else "off").apply()
    }

    fun loadRecentEmoji(context: Context): List<String> {
        val prefs = context.getSharedPreferences(BOARD_PREFS_FILE, Context.MODE_PRIVATE)
        val raw = prefs.getString(BOARD_RECENT_EMOJI_PREF_KEY, "[]") ?: "[]"
        return runCatching {
                val arr = JSONArray(raw)
                (0 until arr.length())
                    .mapNotNull { arr.optString(it).takeIf { s -> s.isNotEmpty() } }
                    .take(BOARD_RECENT_EMOJI_MAX)
            }
            .getOrDefault(emptyList())
    }

    fun saveRecentEmoji(context: Context, list: List<String>) {
        val prefs = context.getSharedPreferences(BOARD_PREFS_FILE, Context.MODE_PRIVATE)
        prefs
            .edit()
            .putString(
                BOARD_RECENT_EMOJI_PREF_KEY,
                JSONArray(list.take(BOARD_RECENT_EMOJI_MAX)).toString(),
            )
            .apply()
    }
}
