package carlinkpro.example

import android.util.Log
import carlinkpro.sdk.Audio
import carlinkpro.sdk.Output
import org.aionlink.projection.TsRtpStreamer

/** Synthetic media for the emulator tests (tools/emulator): an app-owned encoder replaced by fixed bytes. */
object Bench {
    /** 30 fps video and 48 kHz audio to one output until it ends. */
    fun produce(output: Output) = Thread({
        // SPS and PPS headers are placeholders: the head unit of the tests checks framing, not pictures.
        output.configure(byteArrayOf(0, 0, 0, 1, 0x67, 0x42, 0, 0x1F, 0, 0, 0, 1, 0x68, 0xCE.toByte(), 0x3C, 0x80.toByte()))
        val adts = TsRtpStreamer.adtsHeader(256) + ByteArray(256)
        val pcm = ByteArray(output.format.sampleRate / 100 * 4)
        fun frame(key: Boolean) = ByteArray(if (key) 12_000 else 3_000).also {
            it[3] = 1; it[4] = if (key) 0x65 else 0x41; it[5] = 0x88.toByte()
        }
        val start = System.nanoTime()
        var tick = 0L
        var sent = 0
        try {
            while (output.active) {
                val pts = (System.nanoTime() - start) / 1000
                if (tick % 3 == 0L && output.video(frame(tick % 30 == 0L), pts, tick % 30 == 0L)) sent++
                when (output.format.audio) {
                    Audio.AAC_ADTS -> if (tick % 2 == 0L) output.audio(adts, pts)
                    Audio.PCM16_LE -> output.audio(pcm, pts)
                    Audio.NONE -> Unit
                }
                tick++
                Thread.sleep(10)
            }
        } catch (_: InterruptedException) {
        }
        Log.i(TAG, "output ended after $sent frames")
    }, "example-producer").start()
}
