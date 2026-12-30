package xyz.chromedao.smartssi.chrome

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.sqrt

/** One sound, ready to play at once, and how loud it is every 60th of a second, 0 to 1. */
internal class Take(pcm: ShortArray, private val rate: Int, channels: Int) {
    private val track = AudioTrack.Builder()
        // With the player's own music, and even when the phone does not ring.
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
        .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate)
            .setChannelMask(if (channels == 2) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO).build())
        .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(pcm.size * 2).build().also { it.write(pcm, 0, pcm.size) }
    private val frames = pcm.size / channels
    private val loud: FloatArray

    init {
        val slice = rate / 60 * channels
        loud = FloatArray(pcm.size / slice) { n ->
            var sum = 0.0
            for (i in n * slice until (n + 1) * slice) sum += (pcm[i] / 32768.0).let { it * it }
            sqrt(sum / slice).toFloat()
        }
        val top = max(0.001f, loud.maxOrNull() ?: 0f)
        for (i in loud.indices) loud[i] = sqrt(loud[i] / top)
    }

    fun play(volume: Float) {
        stop()
        track.setVolume(volume)
        track.play()
    }

    fun volume(now: Float) { track.setVolume(now) }

    fun stop() {
        if (track.playState == AudioTrack.PLAYSTATE_PLAYING) track.pause()
        track.stop()
        track.reloadStaticData()
    }

    /** Now, or less than 0 when it is over. */
    val now: Float get() {
        val at = track.playbackHeadPosition
        if (track.playState != AudioTrack.PLAYSTATE_PLAYING || at >= frames) return -1f
        // A little ahead: a mouth opens before its sound comes out.
        return loud.getOrElse(((at.toFloat() / rate + 0.03f) * 60).toInt()) { 0f }
    }

    fun release() = track.release()

    companion object {
        /** Slow: not on the main thread. `alone`: only the left ear's, for a small sound. */
        fun read(context: Context, path: String, alone: Boolean = true): Take {
            val source = MediaExtractor()
            context.assets.openFd(path).use { source.setDataSource(it.fileDescriptor, it.startOffset, it.length) }
            val format = source.getTrackFormat(0)
            source.selectTrack(0)
            val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            val out = ByteArrayOutputStream()
            try {
                codec.configure(format, null, null, 0)
                codec.start()
                val info = MediaCodec.BufferInfo()
                var fed = false
                while (true) {
                    if (!fed) codec.dequeueInputBuffer(10_000).takeIf { it >= 0 }?.let { slot ->
                        val n = source.readSampleData(codec.getInputBuffer(slot)!!, 0)
                        fed = n < 0
                        codec.queueInputBuffer(slot, 0, max(0, n), max(0, source.sampleTime), if (fed) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                        source.advance()
                    }
                    val slot = codec.dequeueOutputBuffer(info, 10_000)
                    if (slot < 0) continue
                    val chunk = ByteArray(info.size)
                    codec.getOutputBuffer(slot)!!.apply { position(info.offset) }.get(chunk)
                    out.write(chunk)
                    codec.releaseOutputBuffer(slot, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
                val said = codec.outputFormat
                val channels = said.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                val keep = if (alone) 1 else minOf(2, channels)
                val all = ByteBuffer.wrap(out.toByteArray()).order(ByteOrder.nativeOrder()).asShortBuffer()
                return Take(ShortArray(all.remaining() / channels * keep) { all.get(it / keep * channels + it % keep) }, said.getInteger(MediaFormat.KEY_SAMPLE_RATE), keep)
            } finally {
                codec.release()
                source.release()
            }
        }
    }
}
