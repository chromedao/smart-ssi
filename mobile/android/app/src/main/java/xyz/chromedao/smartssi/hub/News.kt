package xyz.chromedao.smartssi.hub

import android.Manifest.permission.POST_NOTIFICATIONS
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.os.Build
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import xyz.chromedao.smartssi.BuildConfig
import xyz.chromedao.smartssi.MainActivity
import xyz.chromedao.smartssi.R

/** What the app may ring the phone for, the same three topics as in the Hub (lib/push/topics.ts). */
enum class Topic(val id: String, val label: String, val line: String) {
    SKIN("skin", "New skin to win", "A Chrome arrives at the Skin Shop"),
    ENDING("ending", "Last hours to win it", "While the ranking can still change"),
    NEWS("news", "News of the Hub", "New places, new chapters");

    companion object {
        fun read(ids: Set<String>) = entries.filterTo(LinkedHashSet()) { it.id in ids }
    }
}

/** What the notifications need from the phone. Apart, so that the rest can be tested without one. */
internal interface Bell {
    var kept: Set<String>

    /** Android 13 and later let nothing ring before the player says yes: not asked yet is not refused. */
    val refused: Boolean

    /** Where Google reaches this phone. It can change: asked each time. Null when Google does not answer. */
    suspend fun address(): String?

    /** Nothing rings any more, and what has rung is taken away. */
    fun silence()
}

/** This phone's notifications, the same as iOS's News. Off until the player turns a topic on: only then does Android ask them. */
class News internal constructor(private val bell: Bell, private val scope: CoroutineScope, private val signedIn: () -> Boolean,
    private val words: (Exception) -> String, private val tell: suspend (phone: String?, topics: List<String>) -> Unit) {
    var topics by mutableStateOf<Set<Topic>>(Topic.read(bell.kept))
        private set

    /** Refused for this app in the phone's settings. */
    var blocked by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var trouble by mutableStateOf<String?>(null)
        private set

    /** Goes up at each sign-out: a late answer never brings the topics back. */
    private var life = 0

    /** Once Android has asked the player, or had no need to. */
    fun set(topic: Topic, on: Boolean) {
        if (busy) return
        trouble = null
        look()
        if (on && blocked) return
        val before = topics
        val wanted = if (on) before + topic else before - topic
        val mine = life
        // Shown at once, taken back if the Hub did not hear it.
        topics = wanted
        busy = true
        scope.launch {
            try {
                say(wanted)
                if (mine == life) keep()
            } catch (e: Exception) {
                if (mine == life) {
                    topics = before
                    trouble = words(e)
                }
            } finally {
                busy = false
            }
        }
    }

    /** What the phone's settings say now. */
    fun look() { blocked = bell.refused }

    /** At each opening: the Hub learns this phone's current address, and Android says whether it is still allowed. */
    suspend fun renew() {
        look()
        if (!signedIn() || topics.isEmpty() || busy) return
        // Refused here, the player's browser must ring again: the Hub forgets the phone, the choices stay.
        try { say(if (blocked) emptySet() else topics) } catch (e: Exception) { Log.w("chrome", "the Hub does not know where this phone is", e) }
    }

    /** Signed out: nothing rings any more, even if the Hub could not be told. */
    fun forget() {
        life += 1
        val rang = topics.isNotEmpty()
        topics = emptySet()
        trouble = null
        keep()
        if (rang) bell.silence()
    }

    private fun keep() { bell.kept = topics.mapTo(LinkedHashSet()) { it.id } }

    private suspend fun say(wanted: Set<Topic>) {
        val phone = if (wanted.isEmpty()) null else bell.address() ?: throw Trouble.Refused("Google did not answer. Check your connection, then try again.")
        tell(phone, Topic.entries.filter { it in wanted }.map { it.id })
    }
}

/** The real phone. */
internal class PhoneBell(private val context: Context) : Bell {
    private val shelf = context.getSharedPreferences("news", Context.MODE_PRIVATE)

    override var kept: Set<String>
        get() = shelf.getStringSet("topics", null).orEmpty()
        set(ids) = shelf.edit().putStringSet("topics", ids).apply()

    override val refused: Boolean
        get() {
            val phone = NotificationManagerCompat.from(context)
            val off = !phone.areNotificationsEnabled() || phone.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE
            return off && !mustAsk(context)
        }

    override suspend fun address(): String? {
        if (BuildConfig.DEBUG) pretend?.let { return it }
        if (!known(context)) return null
        return withTimeoutOrNull(12_000) {
            suspendCancellableCoroutine { answer ->
                FirebaseMessaging.getInstance().token.addOnCompleteListener {
                    if (!it.isSuccessful) Log.w("chrome", "no address from Google", it.exception)
                    if (answer.isActive) answer.resume(if (it.isSuccessful) it.result else null)
                }
            }
        }
    }

    override fun silence() {
        NotificationManagerCompat.from(context).cancelAll()
        if (known(context)) FirebaseMessaging.getInstance().deleteToken()
    }

    companion object {
        /** The same name as in the Hub (lib/push/fcm.ts) and in the manifest. */
        private const val CHANNEL = "news"

        /** Development: an address without Google. */
        internal var pretend: String? = null

        /** Whether this build knows the Firebase project (src/chromes/google-services.json). */
        private fun known(context: Context) = FirebaseApp.getApps(context).isNotEmpty()
        fun built(context: Context) = known(context) || (BuildConfig.DEBUG && pretend != null)

        /** Android 13 and later, and the player has not answered yet. */
        fun mustAsk(context: Context) = Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, POST_NOTIFICATIONS) != PERMISSION_GRANTED &&
            !context.getSharedPreferences("news", Context.MODE_PRIVATE).getBoolean("asked", false)

        fun asked(context: Context) = context.getSharedPreferences("news", Context.MODE_PRIVATE).edit().putBoolean("asked", true).apply()

        /** Before anything rings: Android drops what has no channel. */
        fun open(context: Context) = NotificationManagerCompat.from(context).createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_HIGH).setName("What you chose to hear about").build())

        /** Rings while the app is open: Google shows the others itself. The newest takes the place of the last about the same thing. */
        fun ring(context: Context, title: String?, body: String?, tag: String?) {
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, POST_NOTIFICATIONS) != PERMISSION_GRANTED) return
            val back = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            NotificationManagerCompat.from(context).notify(tag, 0, NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.news).setColor(ContextCompat.getColor(context, R.color.news)).setContentTitle(title).setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body)).setPriority(NotificationCompat.PRIORITY_HIGH).setAutoCancel(true).setContentIntent(back).build())
        }
    }
}

/** What Google hands to the app itself, when the player has it open. */
class NewsService : FirebaseMessagingService() {
    override fun onMessageReceived(message: RemoteMessage) {
        message.notification?.let { PhoneBell.ring(this, it.title, it.body, it.tag) }
    }

    // A new address is told to the Hub at the next opening.
    override fun onNewToken(token: String) = Unit
}
