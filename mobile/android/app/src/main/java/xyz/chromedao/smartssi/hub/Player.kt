package xyz.chromedao.smartssi.hub

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import xyz.chromedao.smartssi.chrome.Accessory
import xyz.chromedao.smartssi.chrome.Gear

/** How a Chrome looks in 3D, worked out by the Hub (lib/companion-look.ts): "#rrggbb" colours. */
data class Look(
    val skin: String,
    val outfit: String,
    val accent: String,
    /** The background of its picture: top left, top right, half-way down left and right; or empty. */
    val backdrop: List<String> = emptyList(),
    /** The hue of a single-colour Chrome: everything it wears takes it. */
    val mono: String? = null,
    val pieces: List<Piece> = emptyList(),
    /** The body keeps the Hub's graphite: a blank Chrome, or a player without one who tries something on. */
    val bare: Boolean = false,
) {
    data class Piece(val model: String, val tint: String, val mono: String? = null) {
        /** One trait: a model in one of its colours. */
        val key get() = key(model, tint)
    }

    fun json(): JSONObject = JSONObject().put("skin", skin).put("outfit", outfit).put("accent", accent).put("mono", mono)
        .put("backdrop", JSONArray(backdrop)).put("pieces", JSONArray(pieces.map { JSONObject().put("model", it.model).put("tint", it.tint).put("mono", it.mono) }))

    companion object {
        val graphite = Look("#3a3c42", "#3a3c42", "#00ff41", bare = true)
        fun key(model: String, tint: String) = model + tint

        @Throws(JSONException::class)
        fun read(from: JSONObject): Look {
            val behind = from.optJSONArray("backdrop")?.let { List(it.length(), it::getString) }.orEmpty()
            return Look(from.getString("skin"), from.getString("outfit"), from.getString("accent"),
                if (behind.size == 4 && behind.all(COLOUR::matches)) behind else emptyList(), from.word("mono"), pieces(from.optJSONArray("pieces")).orEmpty())
        }

        internal fun pieces(from: JSONArray?) = from?.objects()?.map { Piece(it.getString("model"), it.getString("tint"), it.word("mono")) }
        private fun JSONObject.word(name: String) = if (isNull(name)) null else getString(name)
        private val COLOUR = Regex("#[0-9a-fA-F]{6}")
    }
}

/** The signed-in player, as the Hub tells it. */
data class Player(
    val name: String,
    /** The Chrome they show; none when they hold none. */
    val chrome: Shown?,
    val chromes: List<Held>,
    /** The equipment they found there; null from a Hub that does not say. */
    val gear: List<String>? = null,
    /** What the game taught them; null from a Hub that does not say. */
    val skills: List<Learnt>? = null,
    /** Whether the Hub knows real Rings. */
    val ring: Boolean = false,
    /** Their best score there. */
    val best: Int? = null,
    /** Whether the Hub can ring an Android phone. */
    val news: Boolean = false,
) {
    /** `at`: when, as the Hub writes it. */
    data class Learnt(val id: String, val at: String?)

    data class Shown(val id: Int, val look: Look)

    /** `wears`: the accessories of its own metadata; null from a Hub that does not say. */
    data class Held(val id: Int, val name: String, val art: String, val wears: List<Look.Piece>? = null)

    /** The equipment to try on: what they found. A skill learnt with it says so too, to an older Hub's player. */
    val found: Set<Gear> by lazy { Gear.entries.filterTo(LinkedHashSet()) { one -> one.id in gear.orEmpty() || skills?.any { it.id == one.id } == true } }

    /** What the fitting room opens: the accessories of every Chrome held, and nothing else. */
    val owned: Set<String> by lazy { (chromes.flatMap { it.wears.orEmpty() } + chrome?.look?.pieces.orEmpty()).mapTo(HashSet()) { it.key } }

    companion object {
        @Throws(JSONException::class)
        fun read(from: JSONObject) = Player(
            from.getString("name"),
            from.optJSONObject("chrome")?.let { Shown(it.getInt("id"), Look.read(it.getJSONObject("look"))) },
            from.getJSONArray("chromes").objects().map { Held(it.getInt("id"), it.getString("name"), it.getString("art"), Look.pieces(it.optJSONArray("wears"))) },
            from.optJSONArray("gear")?.let { List(it.length(), it::getString) },
            from.optJSONArray("skills")?.objects()?.map { Learnt(it.getString("id"), if (it.isNull("at")) null else it.getString("at")) },
            from.optBoolean("ring"),
            if (from.isNull("best")) null else from.getInt("best"),
            from.optBoolean("newsAndroid"),
        )
    }
}

/** What a Chrome bought or won, or something found in the game, just opened. */
data class Unlocked(val traits: Set<String>, val gear: Set<Gear>) {
    val keys get() = traits + gear.map { it.id }

    /** Null when there is nothing to say. */
    fun words(): String? {
        val names = Gear.entries.filter { it in gear }.map { it.title } + Accessory.all.flatMap { one -> one.colors.filter { Look.key(one.model, it.tint) in traits }.map { it.name } }
        if (names.isEmpty()) return null
        return "Unlocked: " + names.take(3).joinToString() + if (names.size > 3) " and ${names.size - 3} more" else ""
    }

    companion object {
        /** Nothing to compare with from an older Hub, or on the first day. */
        fun since(old: Player?, now: Player) = Unlocked(
            if (old == null || old.chromes.any { it.wears == null }) emptySet() else now.owned - old.owned,
            if (old?.gear == null) emptySet() else now.found - old.found,
        )
    }
}

internal fun JSONArray.objects() = List(length(), ::getJSONObject)
