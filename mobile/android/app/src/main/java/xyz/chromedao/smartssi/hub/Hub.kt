package xyz.chromedao.smartssi.hub

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

class Reply(val status: Int, val text: String)

/** One question to the Hub. */
fun interface Line {
    @Throws(IOException::class)
    fun ask(method: String, path: String, body: String?, token: String?): Reply
}

sealed class Trouble(message: String) : Exception(message) {
    class SignedOut : Trouble("signed out")
    class Refused(val words: String, val status: Int = 0) : Trouble(words)
}

/** The Hub over the network. Nothing about the player is written to disk here, and no cookie is kept. */
class Wire(private val hub: String) : Line {
    override fun ask(method: String, path: String, body: String?, token: String?): Reply {
        val line = URL("$hub/api/companion/$path").openConnection() as HttpURLConnection
        try {
            line.requestMethod = method
            line.connectTimeout = 20_000
            // Deleting an account takes its time.
            line.readTimeout = if (method == "DELETE") 60_000 else 20_000
            line.useCaches = false
            // The player's token goes to the Hub and nowhere else.
            line.instanceFollowRedirects = false
            token?.let { line.setRequestProperty("Authorization", "Bearer $it") }
            body?.let {
                line.doOutput = true
                line.setRequestProperty("Content-Type", "application/json")
                line.outputStream.use { out -> out.write(it.toByteArray()) }
            }
            val status = line.responseCode
            return Reply(status, (if (status < 400) line.inputStream else line.errorStream)?.use { it.readBytes().decodeToString() }.orEmpty())
        } finally {
            line.disconnect()
        }
    }
}

/** This phone's place at the Hub: a device token good for thirty days, and the short sessions it opens. */
class Hub(private val line: Line, private val io: CoroutineDispatcher = Dispatchers.IO, private val now: () -> Long = System::currentTimeMillis) {
    private class Session(val token: String, val expiresAt: Long)

    var device: String? = null
        private set
    private var session: Session? = null
    private val renewing = Mutex()

    fun resume(device: String?) {
        this.device = device
        session = null
    }

    /** Trades the code of the sign-in page for this phone's token. */
    suspend fun trade(code: String, verifier: String): String {
        val fresh = call("POST", "token", JSONObject().put("code", code).put("verifier", verifier), null)
        val token = fresh.optString("device").ifEmpty { throw Trouble.Refused("Sign-in failed. Try again.") }
        device = token
        session = session(fresh)
        return token
    }

    suspend fun authorized(method: String, path: String, body: JSONObject? = null): JSONObject {
        if ((session?.expiresAt ?: 0) < now() + 60_000) renew(session)
        val used = session
        return try {
            call(method, path, body, used?.token)
        } catch (e: Trouble.SignedOut) {
            renew(used)
            call(method, path, body, session?.token)
        }
    }

    /** As anybody. */
    suspend fun open(method: String, path: String, body: JSONObject? = null) = call(method, path, body, null)

    /** Best effort: without a connection, the phone's token dies by itself after thirty days. */
    suspend fun leave() {
        val body = JSONObject().put("device", device ?: return)
        val token = session?.token
        resume(null)
        try {
            call("DELETE", "session", body, token)
        } catch (_: IOException) {
        } catch (_: Trouble) {
        }
    }

    /** Two questions at once open one session. */
    private suspend fun renew(spent: Session?) = renewing.withLock {
        if (session !== spent) return@withLock
        val mine = device ?: throw Trouble.SignedOut()
        val fresh = session(call("POST", "session", JSONObject().put("device", mine), null))
        if (device == mine) session = fresh
    }

    private fun session(from: JSONObject) = Session(from.getString("token"), from.getLong("expiresAt"))

    private suspend fun call(method: String, path: String, body: JSONObject?, token: String?): JSONObject {
        val reply = withContext(io) { line.ask(method, path, body?.toString(), token) }
        val said = try { JSONObject(reply.text) } catch (_: JSONException) { null }
        if (reply.status == 401 && path != "token") throw Trouble.SignedOut()
        if (reply.status != 200 || said == null) throw Trouble.Refused(said?.optString("error").orEmpty().ifEmpty { "The Hub did not answer as expected. Try again in a moment." }, reply.status)
        return said
    }
}

/** A sign-in under way (PKCE, RFC 7636): only the phone that asked can use the code that comes back. */
class Ask(val verifier: String, val state: String) {
    fun page(hub: String) = "$hub/companion?challenge=${encode(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))}&state=$state"

    /** The code in the page's answer, or null when it is not for this sign-in or the player gave up. */
    fun code(state: String?, code: String?) = code?.takeIf { state == this.state && it.isNotEmpty() }

    companion object {
        fun new() = Ask(random(), random())
        private fun random() = encode(ByteArray(32).also(SecureRandom()::nextBytes))
        private fun encode(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }
}
