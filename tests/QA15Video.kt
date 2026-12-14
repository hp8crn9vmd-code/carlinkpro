// SPDX-License-Identifier: GPL-3.0-or-later
import java.io.File
import java.io.DataInputStream
import org.aionlink.projection.TsRtpStreamer

fun main(args: Array<String>) {
    val dir = File(args.single())
    val manifest = dir.resolve("packets.txt").readLines().map {
        val (size, key) = it.split(" ")
        size.toInt() to (key == "1")
    }
    check(manifest.isNotEmpty() && manifest.first().second)
    var last = -1
    var packets = 0L
    dir.resolve("out.ts").outputStream().buffered().use { out ->
        val mux = TsRtpStreamer({ rtp ->
            check(rtp.size in 200..1328 && (rtp.size - 12) % 188 == 0)
            check(rtp[0].toInt() and 255 == 128 && rtp[1].toInt() and 127 == 33)
            val sequence = ((rtp[2].toInt() and 255) shl 8) or (rtp[3].toInt() and 255)
            check(last < 0 || sequence == (last + 1) % 65536)
            last = sequence
            for (i in 12 until rtp.size step 188) check(rtp[i].toInt() == 0x47)
            out.write(rtp, 12, rtp.size - 12)
            packets++
        }, ssrc = 0x51515151)
        DataInputStream(dir.resolve("input.h264").inputStream().buffered()).use { input ->
            manifest.forEachIndexed { i, (size, key) ->
                check(size in 1..2_000_000)
                val au = ByteArray(size)
                input.readFully(au)
                mux.onAccessUnit(au, i * 1_000_000L / 30, key)
            }
            check(input.read() == -1)
        }
        check(mux.accessUnits == manifest.size.toLong() && mux.datagramsSent == packets)
    }
    println("QA-15: ${manifest.size} access units, $packets contiguous RTP datagrams")
}
