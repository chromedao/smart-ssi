package xyz.chromedao.smartssi.chrome

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import xyz.chromedao.smartssi.hub.Look
import xyz.chromedao.smartssi.hub.objects

/** Something to try on, and its colours: traits/fitting.json, the iPhone's own (mobile/scripts/build-fitting.mjs). */
data class Accessory(
    val model: String,
    val slot: Slot,
    /** The hair that goes under this hat, or round these horns. */
    val under: String?,
    val colors: List<Hue>,
) {
    enum class Slot { HEAD, FACE }
    data class Hue(val name: String, val tint: String)

    /** Its small picture, in that colour or the first of its own. */
    fun picture(tint: String?) = "traits/pictures/$model-${(tint ?: colors.first().tint).drop(1)}.webp"

    companion object {
        /** Filled as the app opens. */
        var all: List<Accessory> = emptyList()
            private set
        private var named: Map<String, Accessory> = emptyMap()

        fun named(model: String): Accessory? = named[model]

        @Throws(JSONException::class)
        fun fill(text: String) {
            all = JSONArray(text).objects().map { one ->
                Accessory(one.getString("model"), if (one.getString("slot") == "face") Slot.FACE else Slot.HEAD, one.optString("under").ifEmpty { null },
                    one.getJSONArray("colors").objects().map { Hue(it.getString("name"), it.getString("tint")) })
            }
            named = all.associateBy { it.model }
        }
    }
}

/** What the player tries on, over what their Chrome wears. It lives on the phone: the Chrome keeps its own. */
data class Fitting(
    /** Nothing for a slot: the Chrome's own. */
    val picks: Map<Accessory.Slot, Pick> = emptyMap(),
    /** The game's own equipment, with whatever it wears. */
    val gear: Gear? = null,
    /** Building a Chrome from a blank one: whose colours, and whose background. Nothing: raw graphite, in the dark. */
    val body: Int? = null,
    val scene: Int? = null,
) {
    sealed interface Pick {
        data object Bare : Pick
        data class Wears(val model: String, val tint: String) : Pick
    }

    val untouched get() = this == Fitting()

    fun pick(slot: Accessory.Slot, pick: Pick?) = copy(picks = if (pick == null) picks - slot else picks + (slot to pick))

    /** The blank Chrome, in the colours chosen. */
    fun base(bodies: Map<Int, Look>): Look =
        // Each accessory keeps its own colour, even over the body of a single-colour Chrome.
        (bodies[body] ?: Look.graphite).copy(pieces = emptyList(), mono = null, backdrop = bodies[scene]?.backdrop.orEmpty())

    /** Without what the player no longer holds. */
    fun only(owned: Set<String>, found: Set<Gear>) = copy(
        gear = gear?.takeIf { it in found },
        picks = picks.filterValues { it !is Pick.Wears || Look.key(it.model, it.tint) in owned },
    )

    /** What is worn in a slot now: tried on, or its own. */
    fun worn(slot: Accessory.Slot, on: Look?): Pick.Wears? = when (val pick = picks[slot]) {
        is Pick.Wears -> pick
        Pick.Bare -> null
        null -> own(slot, on)
    }

    fun dress(look: Look?): Look? {
        if (picks.isEmpty()) return look
        val from = look ?: Look.graphite
        val hair = from.pieces.firstOrNull { it.model.startsWith("under-") }?.tint ?: HAIR
        var pieces = from.pieces
        for ((slot, pick) in picks) {
            pieces = pieces.filter { (Accessory.named(it.model)?.slot ?: Accessory.Slot.HEAD) != slot }
            if (pick !is Pick.Wears) continue
            pieces = pieces + Look.Piece(pick.model, pick.tint, from.mono)
            Accessory.named(pick.model)?.under?.let { pieces = pieces + Look.Piece(it, hair, from.mono) }
        }
        // Always in the same order: the same look is not put on twice.
        return from.copy(pieces = pieces.sortedBy { it.model })
    }

    fun json(): JSONObject = JSONObject().put("gear", gear?.id).put("body", body).put("scene", scene).put("picks", JSONObject().also { all ->
        for ((slot, pick) in picks) all.put(slot.name, if (pick is Pick.Wears) JSONObject().put("model", pick.model).put("tint", pick.tint) else JSONObject())
    })

    companion object {
        /** The colour of the hair under a hat, when the Chrome has none of its own. */
        private const val HAIR = "#dfe8ea"

        fun own(slot: Accessory.Slot, look: Look?): Pick.Wears? =
            look?.pieces?.firstOrNull { Accessory.named(it.model)?.slot == slot }?.let { Pick.Wears(it.model, it.tint) }

        @Throws(JSONException::class)
        fun read(from: JSONObject): Fitting {
            fun number(name: String) = if (from.isNull(name)) null else from.getInt(name)
            val all = from.getJSONObject("picks")
            return Fitting(
                Accessory.Slot.entries.filter { all.has(it.name) }.associateWith { slot ->
                    all.getJSONObject(slot.name).let { if (it.has("model")) Pick.Wears(it.getString("model"), it.getString("tint")) else Pick.Bare }
                },
                Gear.entries.find { it.id == from.optString("gear") }, number("body"), number("scene"),
            )
        }
    }
}
