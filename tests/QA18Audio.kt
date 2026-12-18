// QA-18: audio integrity. LPCM is demuxed independently and compared sample by sample; AAC streams are written as TS for FFmpeg.
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File
import java.util.Random
import org.aionlink.projection.TsRtpStreamer

/** Independent TS demuxer: PES payloads and PTS for one PID. */
private class Pes(val pts: Long, val data: ByteArray)
private fun demux(ts: ByteArray, pid: Int): List<Pes> {
    val out = ArrayList<Pes>(); var current: ByteArrayOutputStream? = null
    fun close() { current?.toByteArray()?.let { b ->
        check(b[0].toInt() == 0 && b[1].toInt() == 0 && b[2].toInt() == 1)
        val declared = (b[4].toInt() and 255) * 256 + (b[5].toInt() and 255)
        check(declared == 0 || declared == b.size - 6) { "PES length $declared vs ${b.size - 6}" }
        check(b[7].toInt() and 0xC0 == 0x80) // PTS only
        val pts = ((b[9].toLong() and 14) shl 29) or ((b[10].toLong() and 255) shl 22) or ((b[11].toLong() and 254) shl 14) or
            ((b[12].toLong() and 255) shl 7) or ((b[13].toLong() and 254) shr 1)
        out += Pes(pts, b.copyOfRange(9 + (b[8].toInt() and 255), b.size))
    } }
    var cc = -1
    for (p in ts.indices step 188) {
        check(ts[p].toInt() == 0x47)
        val id = (ts[p + 1].toInt() and 31) * 256 + (ts[p + 2].toInt() and 255)
        if (id != pid) continue
        val counter = ts[p + 3].toInt() and 15
        check(cc < 0 || counter == (cc + 1) and 15) { "continuity" }; cc = counter
        val start = ts[p + 1].toInt() and 64 != 0
        val offset = if (ts[p + 3].toInt() and 0x20 != 0) 5 + (ts[p + 4].toInt() and 255) else 4
        if (start) { close(); current = ByteArrayOutputStream() }
        current!!.write(ts, p + offset, 188 - offset)
    }
    close(); return out
}

private fun signals(random: Random, frames: Int): Map<String, ByteArray> {
    fun pcm(f: (Int, Int) -> Int) = ByteArray(frames * 4).also { b -> for (i in 0 until frames) for (c in 0..1) {
        val v = f(i, c); b[i * 4 + c * 2] = v.toByte(); b[i * 4 + c * 2 + 1] = (v shr 8).toByte() } }
    return linkedMapOf(
        "silence" to pcm { _, _ -> 0 },
        "full-scale square (clipping limits)" to pcm { i, c -> if ((i / 24 + c) % 2 == 0) 32767 else -32768 },
        "stereo sines 440/1000 Hz" to pcm { i, c -> (Math.sin(2 * Math.PI * (if (c == 0) 440 else 1000) * i / 48000.0) * 30000).toInt() },
        "seeded white noise" to pcm { _, _ -> random.nextInt(65536) - 32768 },
        "single-sample impulses" to pcm { i, c -> if (i % 4801 == c) 32767 else if (i % 4801 == 2 + c) -32768 else 0 })
}

private fun lpcm(random: Random) {
    var total = 0L; var packets = 0
    for ((name, source) in signals(random, 48000 * 3 + 123)) {
        val ts = ByteArrayOutputStream()
        val mux = TsRtpStreamer({ ts.write(it, 12, it.size - 12) }, lpcm = true)
        mux.onPcm16Le(ByteArray(400), 0) // Audio before the first video frame is dropped by design.
        mux.onAccessUnit(byteArrayOf(0, 0, 0, 1, 0x65), 0, true)
        var pos = 0; val startUs = 5_000L
        while (pos < source.size) {
            val end = minOf(source.size, pos + 4 * (1 + random.nextInt(2000)))
            mux.onPcm16Le(source.copyOfRange(pos, end), startUs + (pos / 4) * 1_000_000L / 48000); pos = end
        }
        val units = demux(ts.toByteArray(), TsRtpStreamer.AUDIO_PID)
        val full = source.size / 1920 // Complete 10 ms packets; the 123-frame tail waits for more samples.
        check(units.size == full) { "$name: ${units.size} packets, expected $full" }
        units.forEachIndexed { i, u ->
            check(u.data.size == 1924 && u.data[0].toInt() and 255 == 0xa0 && u.data[1].toInt() == 6 && u.data[3].toInt() == 0x11)
            val expectedPts = 9000 + (startUs + i * 10_000L) * 90 / 1000
            check(Math.abs(u.pts - expectedPts) <= 1) { "$name: PTS ${u.pts} vs $expectedPts" }
            for (k in 0 until 1920) check(u.data[4 + k] == source[i * 1920 + (k xor 1)]) { "$name: sample byte ${i * 1920 + k}" }
        }
        total += units.size * 960L; packets += units.size
        println("QA-18 CarLink: LPCM $name: ${units.size} packets, ${units.size * 960} samples identical, PTS on 10 ms grid")
    }
    println("QA-18 CarLink: LPCM $packets/$packets packets and $total/$total 16-bit samples identical across 5 signals with random write sizes; pre-video audio and the sub-10 ms tail held back by design")
}

/** Packetize video + AAC from [dir]/[name].aac into [name].ts for FFmpeg comparison. */
private fun aac(dir: File, name: String) {
    val sizes = dir.resolve("$name.apk").readLines().filter { it.isNotBlank() }.map { it.trim().toInt() }
    dir.resolve("$name.ts").outputStream().buffered().use { out ->
        val mux = TsRtpStreamer({ out.write(it, 12, it.size - 12) }, audio = true)
        mux.onAccessUnit(byteArrayOf(0, 0, 0, 1, 0x65, 0x88.toByte()), 0, true)
        DataInputStream(dir.resolve("$name.aac").inputStream().buffered()).use { input ->
            sizes.forEachIndexed { i, s -> mux.onAudioFrame(ByteArray(s).also { input.readFully(it) }, i * 1024_000_000L / 48000) }
            check(input.read() == -1)
        }
        check(mux.audioFrames == sizes.size.toLong())
    }
}

fun main(args: Array<String>) {
    if (args.isNotEmpty()) { val dir = File(args[0]); args.drop(1).forEach { aac(dir, it) }; return }
    lpcm(Random(18))
}
