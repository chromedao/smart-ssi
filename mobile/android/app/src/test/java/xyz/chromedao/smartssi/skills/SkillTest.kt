package xyz.chromedao.smartssi.skills

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import xyz.chromedao.smartssi.hub.Player

class SkillTest {
    private fun player(more: String) = Player.read(JSONObject("""{"name":"Ada","chrome":null,"chromes":[]$more}"""))
    private fun skill(id: String) = Skill.all.first { it.id == id }

    @Test fun `what the game taught is learnt, and nothing else`() {
        val player = player(""","skills":[{"id":"wingsuit","at":"2026-12-20T10:00:00.000Z"},{"id":"unknown","at":"2026-12-20T10:00:00.000Z"}],"best":1693""")
        assertNotNull(skill("wingsuit").learnt(player))
        assertNull(skill("freefall").learnt(player))
        assertEquals(1, Skill.all.count { it.learnt(player) != null })
        assertEquals(1693, player.best)
    }

    @Test fun `an older Hub, or nobody, has learnt nothing`() {
        assertNull(player("").skills)
        assertNull(player("").best)
        for (one in Skill.all) {
            assertNull(one.learnt(player("")))
            assertNull(one.learnt(null))
        }
    }

    @Test fun `a secret keeps its name until it is found`() {
        assertEquals("Not found yet", skill("bicycle").title(false))
        assertEquals("Bicycle", skill("bicycle").title(true))
        assertEquals("Wingsuit", skill("wingsuit").title(false))
        assertEquals(Skill.all.size, Skill.all.map { it.id }.toSet().size)
    }
}
