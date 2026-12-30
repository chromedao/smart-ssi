package xyz.chromedao.smartssi.ring

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.Ndef
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Reads a Ring held to the phone, for as long as the app is in front: there is nothing to press. Outside the app,
 *  Android reads it by itself and opens its link. `found` is told its link, or null for something else. */
class RingReader(private val activity: Activity, private val found: (String?) -> Unit) {
    enum class State { NONE, OFF, ON }

    private val chip: NfcAdapter? = NfcAdapter.getDefaultAdapter(activity)
    var state by mutableStateOf(look())
        private set
    private var on = false

    /** The player may turn it on without leaving the app. */
    private val news = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            state = look()
            if (state == State.ON) listen()
        }
    }

    private fun look() = if (chip == null) State.NONE else if (chip.isEnabled) State.ON else State.OFF

    fun start() {
        if (chip == null || on) return
        on = true
        activity.registerReceiver(news, IntentFilter(NfcAdapter.ACTION_ADAPTER_STATE_CHANGED))
        state = look()
        listen()
    }

    // The show has its own sounds.
    private fun listen() {
        chip?.enableReaderMode(activity, ::read, NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS, null)
    }

    fun stop() {
        if (!on) return
        on = false
        activity.unregisterReceiver(news)
        chip?.disableReaderMode(activity)
    }

    /** Not on the main thread. What Android read as it found it: a Ring writes a new link at each contact, once. */
    private fun read(tag: Tag) {
        val link = try {
            Ndef.get(tag)?.cachedNdefMessage?.records?.firstNotNullOfOrNull { it.toUri() }?.toString()
        } catch (e: RuntimeException) {
            Log.w("ring", "could not read", e)
            null
        }
        activity.runOnUiThread { if (on) found(link) }
    }
}
