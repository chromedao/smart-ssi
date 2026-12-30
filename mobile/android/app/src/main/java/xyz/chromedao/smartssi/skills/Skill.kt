package xyz.chromedao.smartssi.skills

import xyz.chromedao.smartssi.hub.Player

/** A medal on the wall: something the player learns in the game, which says what is learnt. The same list and the same
 *  words as iOS's Store/MySkills.swift. */
class Skill(
    /** Its name in the Hub, and its shape in Medals.shape. */
    val id: String,
    private val title: String,
    /** How to learn it, and what the player did. */
    val how: String,
    val done: String,
    /** Not named before it is found. */
    val secret: Boolean = false,
    /** Its scene in MedalPaint, and its two colours. */
    internal val scene: Int,
    internal val a: Int,
    internal val b: Int,
) {
    fun title(learnt: Boolean) = if (secret && !learnt) "Not found yet" else title
    fun learnt(player: Player?) = player?.skills?.find { it.id == id }

    companion object {
        val all = listOf(
            Skill("wingsuit", "Wingsuit", "Find the wingsuit, jump off the Hub and fly back.", "You jumped off the Hub and flew back.", scene = 0, a = 0x4F7BFF, b = 0xFF8FB0),
            Skill("freefall", "Free fall", "Fall 1500 m down THE FALL in one go.", "You fell 1500 m in one go.", scene = 2, a = 0x5A2BFF, b = 0x23E0FF),
            Skill("lighteater", "The Light-eater", "Beat what waits 1800 m down THE FALL.", "You beat it, and your Ring fires its light.", scene = 11, a = 0xFF8A1F, b = 0xFF4FA0),
            Skill("bicycle", "Bicycle", "Something waits under the Hub, for whoever goes deep enough.", "You built it with your own hands, under THE FALL.", true, 1, 0xFFB21A, 0x37D67A),
            Skill("rockstar", "Rockstar", "Something waits under the Hub, for whoever goes deep enough.", "Someone in the Bubbles taught you, step by step.", true, 10, 0xA6E58C, 0xB05CFF),
        )
    }
}
