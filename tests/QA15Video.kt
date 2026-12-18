// QA-15: packetize encoded H.264 access units (optionally with AAC) through TsRtpStreamer and write the received TS.
import java.io.DataInputStream
import java.io.File
import org.aionlink.projection.TsRtpStreamer

fun main(args: Array<String>) {
    val dir = File(args[0]); val name = args[1]; val fps = args[2].toInt()
    fun packets(file: String) = dir.resolve("$name.$file").readLines().filter { it.isNotBlank() }.map { line ->
        val parts = line.split(','); parts[0].toInt() to (parts.getOrNull(1)?.startsWith("K") == true)
    }
    val video = packets("vpk")
    val audioFile = dir.resolve("$name.apk")
    val audio = if (audioFile.exists()) packets("apk") else emptyList()
    var previous = -1; var datagrams = 0; var bytes = 0L
    dir.resolve("$name.ts").outputStream().buffered().use { output ->
        val streamer = TsRtpStreamer({ rtp ->
            val sequence = (rtp[2].toInt() and 255) * 256 + (rtp[3].toInt() and 255)
            check(previous < 0 || sequence == (previous + 1) % 65536) { "RTP sequence gap" }
            previous = sequence
            check(rtp[0].toInt() and 255 == 0x80 && rtp[1].toInt() and 127 == 33 && (rtp.size - 12) % 188 == 0 && rtp.size <= 1328)
            for (i in 12 until rtp.size step 188) check(rtp[i].toInt() == 0x47)
            output.write(rtp, 12, rtp.size - 12); datagrams++; bytes += rtp.size
        }, audio = audio.isNotEmpty())
        DataInputStream(dir.resolve("$name.h264").inputStream().buffered()).use { h264 ->
            val aac = if (audio.isEmpty()) null else DataInputStream(dir.resolve("$name.aac").inputStream().buffered())
            var v = 0; var a = 0
            while (v < video.size || a < audio.size) {
                val vt = v * 1_000_000L / fps
                val at = a * 1024_000_000L / 48000
                if (v < video.size && (a == audio.size || vt <= at)) {
                    val (size, key) = video[v]
                    streamer.onAccessUnit(ByteArray(size).also { h264.readFully(it) }, vt, key); v++
                } else {
                    streamer.onAudioFrame(ByteArray(audio[a].first).also { aac!!.readFully(it) }, at); a++
                }
            }
            check(h264.read() == -1 && (aac == null || aac.read() == -1))
            aac?.close()
        }
        check(streamer.accessUnits == video.size.toLong() && streamer.audioFrames == audio.size.toLong())
        println("$name: ${video.size} access units (${video.count { it.second }} IDR, max ${video.maxOf { it.first }} bytes), ${audio.size} AAC frames, $datagrams RTP datagrams, $bytes bytes")
    }
}
