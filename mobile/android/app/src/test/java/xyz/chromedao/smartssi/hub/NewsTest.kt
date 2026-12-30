package xyz.chromedao.smartssi.hub

import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NewsTest {
    private class Phone(override var kept: Set<String> = emptySet()) : Bell {
        override var refused = false
        var at: String? = "here"
        var silenced = 0
        override suspend fun address() = at
        override fun silence() { silenced += 1 }
    }

    private val phone = Phone()
    private val told = mutableListOf<Pair<String?, List<String>>>()
    private var signedIn = true
    private var hub: suspend () -> Unit = {}
    private fun news(on: Phone = phone) = News(on, CoroutineScope(Dispatchers.Unconfined), { signedIn }, { (it as? Trouble.Refused)?.words ?: "no Hub" }) { at, topics ->
        hub()
        told += at to topics
    }

    @Test fun `a topic is told to the Hub, then kept`() {
        val news = news()
        news.set(Topic.NEWS, true)
        news.set(Topic.SKIN, true)
        assertEquals(listOf("here" to listOf("news"), "here" to listOf("skin", "news")), told)
        assertEquals(setOf("skin", "news"), phone.kept)
        news.set(Topic.NEWS, false)
        news.set(Topic.SKIN, false)
        assertEquals("the last one off: the Hub forgets the phone", null to emptyList<String>(), told.last())
        assertTrue(phone.kept.isEmpty())
    }

    @Test fun `what the Hub did not hear is taken back`() {
        val news = news()
        hub = { throw IOException() }
        news.set(Topic.NEWS, true)
        assertTrue(news.topics.isEmpty())
        assertEquals("no Hub", news.trouble)
        hub = {}
        phone.at = null
        news.set(Topic.NEWS, true)
        assertEquals("Google did not answer. Check your connection, then try again.", news.trouble)
        assertTrue(phone.kept.isEmpty() && told.isEmpty() && !news.busy)
        phone.at = "here"
        news.set(Topic.NEWS, true)
        assertNull(news.trouble)
    }

    @Test fun `refused in the settings, nothing is turned on, and the Hub forgets the phone`() = runBlocking {
        phone.refused = true
        val news = news()
        news.set(Topic.NEWS, true)
        assertTrue(news.blocked && news.topics.isEmpty() && told.isEmpty())
        phone.refused = false
        news.set(Topic.NEWS, true)
        phone.refused = true
        news.renew()
        assertEquals(null to emptyList<String>(), told.last())
        assertEquals("the choices stay", setOf(Topic.NEWS), news.topics)
        phone.refused = false
        phone.at = "elsewhere"
        news.renew()
        assertEquals("elsewhere" to listOf("news"), told.last())
        assertFalse(news.blocked)
    }

    @Test fun `signing out ends it, even with an answer on its way`() = runBlocking {
        val news = news()
        val answer = CompletableDeferred<Unit>()
        hub = { answer.await() }
        news.set(Topic.NEWS, true)
        news.forget()
        signedIn = false
        answer.completeExceptionally(IOException())
        assertTrue(news.topics.isEmpty() && phone.kept.isEmpty() && !news.busy)
        assertNull(news.trouble)
        assertEquals(1, phone.silenced)
        news.renew()
        assertTrue(told.isEmpty())
        news.forget()
        assertEquals("nothing rang", 1, phone.silenced)
    }

    @Test fun `the choices come back with the app, and an unknown topic is left out`() {
        assertEquals(setOf(Topic.ENDING), news(Phone(setOf("ending", "gone"))).topics)
    }
}
