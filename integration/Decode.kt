// SPDX-License-Identifier: GPL-3.0-or-later
import java.io.File
import java.io.DataInputStream
import org.aionlink.projection.TsRtpStreamer

fun main(args: Array<String>) {
    val dir = File(args.single())
    fun sizes(track: String) = dir.resolve("$track.sizes").readLines().map { it.toInt() }
    val video = sizes("video")
    val audio = sizes("audio")
    require(video.size == 60 && audio.size >= 93)
    var v = 0
    var a = 0
    var previous = -1
    dir.resolve("out.ts").outputStream().buffered().use { output ->
        val streamer = TsRtpStreamer({ rtp ->
            val sequence = (rtp[2].toInt() and 255) * 256 + (rtp[3].toInt() and 255)
            check(previous < 0 || sequence == (previous + 1) % 65536)
            previous = sequence
            check(rtp[1].toInt() and 127 == 33 && (rtp.size - 12) % 188 == 0)
            output.write(rtp, 12, rtp.size - 12)
        }, audio = true)
        DataInputStream(dir.resolve("video").inputStream()).use { h264 ->
            DataInputStream(dir.resolve("audio").inputStream()).use { aac ->
                while (v < video.size || a < audio.size) {
                    val vt = v * 1000000L / 30
                    val at = a * 1024000000L / 48000
                    if (v < video.size && (a == audio.size || vt <= at)) {
                        streamer.onAccessUnit(ByteArray(video[v]).also { h264.readFully(it) }, vt, v % 30 == 0)
                        v++
                    } else {
                        streamer.onAudioFrame(ByteArray(audio[a]).also { aac.readFully(it) }, at)
                        a++
                    }
                }
                check(h264.read() == -1 && aac.read() == -1)
            }
        }
        println("$v H.264 access units, $a ADTS frames, ${streamer.datagramsSent} RTP packets")
    }
}
