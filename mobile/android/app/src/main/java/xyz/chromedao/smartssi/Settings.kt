package xyz.chromedao.smartssi

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import xyz.chromedao.smartssi.hub.HubAccount
import xyz.chromedao.smartssi.hub.News
import xyz.chromedao.smartssi.hub.PhoneBell
import xyz.chromedao.smartssi.hub.Topic
import xyz.chromedao.smartssi.hub.Trouble

/** What the rows of the Me page open. */
enum class MePage { NEWS, PRIVACY, PHONE, DELETE }

internal val Privacy: Uri = Uri.parse("https://play.chromes.io/privacy")
internal val Discord: Uri = Uri.parse("https://discord.gg/3yWKxcwp7Z")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MeSheet(page: MePage, account: HubAccount, workshop: Workshop, close: () -> Unit) {
    var busy by remember { mutableStateOf(false) }
    val held by rememberUpdatedState(busy)
    // While the account is being deleted, nobody leaves without the answer.
    ModalBottomSheet({ if (!busy) close() }, Modifier.statusBarsPadding(), sheetState = rememberModalBottomSheetState(true) { it != SheetValue.Hidden || !held }, containerColor = Color(0xFF111214), contentColor = Color.White, dragHandle = null,
        properties = ModalBottomSheetProperties(shouldDismissOnBackPress = !busy)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(20.dp, 24.dp), Arrangement.spacedBy(22.dp)) {
            when (page) {
                MePage.NEWS -> NewsPage(account.news)
                MePage.PRIVACY -> {
                    Heading("Privacy")
                    Part("What the app reads", "Your player in the Hub: its name, its Chromes, its Ring, and what it found and learned in the game.")
                    Part("What stays on this phone", "The Chromes you build, and the video of your card until you share it.")
                    Part("What we never do", "No ads, no tracking.")
                    val context = LocalContext.current
                    Part(null, foot = "What is kept, why and for how long. Opens in your browser.") {
                        Words("Read the whole policy", Green, Modifier.clickable(role = Role.Button) { context.startActivity(Intent(Intent.ACTION_VIEW, Privacy)) })
                    }
                }
                MePage.PHONE -> {
                    Heading("A new phone?")
                    Part("Sign in again", "Install Chromes and sign in as you do here: your Chromes, your skills and your Ring are there.")
                    Part("What does not follow", "The Chromes you built stay on this phone.")
                }
                MePage.DELETE -> DeleteAccount(account, workshop, busy, { busy = it }, close)
            }
            if (page != MePage.DELETE) Big("DONE", false, act = close)
        }
    }
}

@Composable
private fun Heading(text: String) = Mono(text, Color.White, 24, Modifier.semantics { heading() }, bold = true)

@Composable
private fun Part(title: String?, vararg lines: String, foot: String? = null, more: (@Composable ColumnScope.() -> Unit)? = null) = Column(Modifier, Arrangement.spacedBy(8.dp)) {
    if (title != null) Text(title, Modifier.padding(start = 4.dp).semantics { heading() }, Dim, 14.sp)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color.White.copy(alpha = 0.07f))) {
        for ((i, line) in lines.withIndex()) {
            if (i > 0) Hair(16)
            Words(line)
        }
        more?.invoke(this)
    }
    if (foot != null) Text(foot, Modifier.padding(horizontal = 4.dp), Dim, 13.sp, lineHeight = 18.sp)
}

@Composable
private fun Words(text: String, color: Color = Color.White, modifier: Modifier = Modifier) = Text(text, modifier.fillMaxWidth().padding(16.dp, 13.dp), color, 16.sp, lineHeight = 21.sp)

@Composable
internal fun Hair(start: Int) = Box(Modifier.padding(start = start.dp).fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.09f)))

/** The switch of a row; the row itself is what the player touches. */
@Composable
private fun Light(on: Boolean, enabled: Boolean = true) = Switch(on, null, enabled = enabled, colors = SwitchDefaults.colors(checkedTrackColor = Green, checkedThumbColor = Color.Black,
    uncheckedTrackColor = Color(0xFF39393D), uncheckedThumbColor = Color.White, uncheckedBorderColor = Color.Transparent,
    disabledUncheckedTrackColor = Color(0xFF29292B), disabledUncheckedThumbColor = Color.Gray, disabledUncheckedBorderColor = Color.Transparent,
    disabledCheckedTrackColor = Green.copy(alpha = 0.7f), disabledCheckedThumbColor = Color.Black))

@Composable
private fun NewsPage(news: News) {
    val context = LocalContext.current
    var wanted by rememberSaveable { mutableStateOf<Topic?>(null) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        PhoneBell.asked(context)
        // Yes or no, the page shows what Android now says.
        wanted?.let { topic -> news.set(topic, true) }
        wanted = null
    }
    Heading("Notifications")
    Part(null, foot = if (news.blocked) "They are turned off for Chromes on this phone." else null) {
        for ((i, topic) in Topic.entries.withIndex()) {
            if (i > 0) Hair(16)
            val on = topic in news.topics && !news.blocked
            val open = !news.busy && !news.blocked
            Row(Modifier.fillMaxWidth().toggleable(on, open, Role.Switch) {
                if (it && PhoneBell.mustAsk(context)) {
                    wanted = topic
                    ask.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else news.set(topic, it)
            }.padding(16.dp, 9.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                    Text(topic.label, color = Color.White.copy(alpha = if (news.blocked) 0.45f else 1f), fontSize = 17.sp)
                    Text(topic.line, color = Dim, fontSize = 13.sp)
                }
                Light(on, open)
            }
        }
        if (news.blocked) {
            Hair(16)
            Words("Allow notifications in Settings", Green, Modifier.clickable(role = Role.Button) {
                context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            })
        }
    }
    news.trouble?.let { Text(it, Modifier.padding(horizontal = 4.dp).semantics { liveRegion = LiveRegionMode.Polite }, Alarm, 14.sp) }
}

/** Says what goes and what stays, then deletes for good. */
@Composable
private fun DeleteAccount(account: HubAccount, workshop: Workshop, busy: Boolean, work: (Boolean) -> Unit, close: () -> Unit) {
    var facts by remember { mutableStateOf<HubAccount.BeforeDeleting?>(null) }
    var walletSaved by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }
    var trouble by remember { mutableStateOf<String?>(null) }

    /** The order left, and no answer came back: the account may be gone already. */
    var unsure by remember { mutableStateOf(false) }

    /** Deleted; true when Apple's side is still for the player to cut. */
    var gone by remember { mutableStateOf<Boolean?>(null) }
    var tries by remember { mutableIntStateOf(0) }
    // Read once: the player is gone at the end.
    val ring = remember { account.player?.ring == true }
    val scope = rememberCoroutineScope()
    LaunchedEffect(tries) {
        trouble = null
        try { facts = account.beforeDeleting() } catch (e: CancellationException) { throw e } catch (e: Exception) { trouble = account.words(e) }
    }

    fun delete() {
        work(true)
        trouble = null
        scope.launch {
            try {
                gone = account.delete(walletSaved)
                workshop.wipe()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is Trouble.SignedOut && unsure) gone = facts?.apple ?: false else {
                    if (e is IOException) unsure = true
                    trouble = account.words(e)
                }
            } finally {
                work(false)
            }
        }
    }

    gone?.let { byHand ->
        Heading("Account deleted")
        Part(null, *listOfNotNull("Your account and everything listed with it are deleted.",
            if (byHand) "One thing is left to you. On account.apple.com, open Sign in with Apple, and remove Chromes." else null).toTypedArray())
        Big("DONE", false, act = close)
        return
    }
    Heading("Delete my account")
    Part("Deleted now, for good", *listOfNotNull(
        "Your sign-in, here and on chromes.io",
        "Your name, runs, mark and equipment",
        "A Ring you earned in the Hub and have not received in your wallet",
        "Your Discord link, quest points and reviews",
        "The Chromes you built on this phone",
        if (ring) "The link with your real Ring. Its code makes it yours again, or someone else's" else null,
    ).toTypedArray())
    Part("Not deleted", "The Chromes in your wallet", "Bids, purchases and votes made with a wallet")
    if (facts?.walletKey == true) Part("Save your wallet first",
        foot = "Your fingerprint opens a Solana wallet. Once the account is deleted, only its key can open it. In the Hub, open your profile, then Your sign-in, then Show my wallet key.") {
        Row(Modifier.fillMaxWidth().toggleable(walletSaved, !busy, Role.Switch) { walletSaved = it }.padding(16.dp, 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Text("I have saved my wallet key", Modifier.weight(1f), Color.White, 16.sp)
            Light(walletSaved)
        }
    }
    trouble?.let { Text(it, Modifier.padding(horizontal = 4.dp).semantics { liveRegion = LiveRegionMode.Polite }, Alarm, 14.sp) }
    val ready = !busy && facts != null && (facts?.walletKey != true || walletSaved)
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
        if (facts == null && trouble != null) Big("TRY AGAIN", false) { tries += 1 } else {
            Box(Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(CircleShape).background(Alarm.copy(alpha = if (ready || busy) 0.2f else 0.1f)).clickable(ready, role = Role.Button) { asking = true }, Alignment.Center) {
                if (busy || facts == null) CircularProgressIndicator(Modifier.width(24.dp).height(24.dp), Alarm, 2.5.dp)
                else Mono("DELETE MY ACCOUNT", Alarm.copy(alpha = if (ready) 1f else 0.45f), 17, Modifier.padding(16.dp), bold = true, align = TextAlign.Center)
            }
        }
        TextButton(close, enabled = !busy) { Mono("CANCEL", Color.White.copy(alpha = if (busy) 0.4f else 1f), 15, bold = true) }
    }
    if (asking) Sure("Delete your account for good?", "This cannot be undone.", "Delete my account", Alarm, { asking = false }, ::delete)
}
