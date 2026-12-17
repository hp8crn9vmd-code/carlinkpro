import org.aionlink.projection.TsRtpStreamer
import org.aionlink.iccoa.UCarFrameReader
import java.util.Random
import reference.projection.TsRtpStreamer as Original

/** RT-01: the optimized streamer must emit byte-identical RTP/TS to the pinned original, apart from the random sequence origin. */
private class Capture {
    val packets = ArrayList<ByteArray>()
    fun normalized(): List<ByteArray> {
        if (packets.isEmpty()) return packets
        val first = (packets[0][2].toInt() and 255) * 256 + (packets[0][3].toInt() and 255)
        return packets.mapIndexed { i, p ->
            val seq = (p[2].toInt() and 255) * 256 + (p[3].toInt() and 255)
            check(seq == (first + i) and 0xFFFF) { "Sequence gap at $i" }
            p.copyOf().also { it[2] = 0; it[3] = 0 }
        }
    }
}

private val boundaries = intArrayOf(0, 1, 2, 3, 4, 5, 155, 156, 157, 158, 159, 160, 161, 162, 169, 170, 171, 172, 183, 184, 185,
    330, 340, 342, 343, 344, 345, 346, 352, 353, 354, 355, 356, 357, 358, 1302, 1303, 1304, 1305, 65527, 65528, 65529, 65535)

private fun runCase(seed: Long, mode: Int): Int {
    val random = Random(seed)
    val ssrc = random.nextInt()
    val a = Capture(); val b = Capture()
    val aac = mode == 1; val lpcm = mode == 2
    val optimized = TsRtpStreamer({ a.packets += it }, ssrc, aac, lpcm)
    val original = Original({ b.packets += it }, ssrc, aac, lpcm)
    var time = if (random.nextInt(4) == 0) 95_443_717_000L - 5_000_000L else random.nextInt(1_000_000).toLong()
    repeat(40 + random.nextInt(80)) {
        time += random.nextInt(70_000)
        when (random.nextInt(5)) {
            0, 1, 2 -> {
                val size = if (random.nextBoolean()) boundaries[random.nextInt(boundaries.size)] else random.nextInt(if (random.nextInt(8) == 0) 250_000 else 20_000)
                val es = ByteArray(size).also(random::nextBytes)
                val key = random.nextInt(6) == 0
                optimized.onAccessUnit(es, time, key); original.onAccessUnit(es, time, key)
            }
            else -> when {
                lpcm -> {
                    val pcm = ByteArray(4 * random.nextInt(2000)).also(random::nextBytes)
                    optimized.onPcm16Le(pcm, time); original.onPcm16Le(pcm, time)
                }
                else -> {
                    val size = boundaries[random.nextInt(boundaries.size)].coerceAtMost(8183)
                    val frame = ByteArray(size).also(random::nextBytes)
                    optimized.onAudioFrame(frame, time); original.onAudioFrame(frame, time)
                }
            }
        }
    }
    val x = a.normalized(); val y = b.normalized()
    check(x.size == y.size) { "seed $seed mode $mode: ${x.size} vs ${y.size} datagrams" }
    for (i in x.indices) check(x[i].contentEquals(y[i])) { "seed $seed mode $mode: datagram $i differs" }
    check(optimized.datagramsSent == original.datagramsSent && optimized.accessUnits == original.accessUnits &&
        optimized.audioFrames == original.audioFrames)
    return x.size
}

private fun crc32Bitwise(data: ByteArray, from: Int, to: Int): Int {
    var crc = -1
    for (i in from until to) {
        crc = crc xor ((data[i].toInt() and 255) shl 24)
        repeat(8) { crc = if (crc and Int.MIN_VALUE != 0) (crc shl 1) xor 0x04C11DB7 else crc shl 1 }
    }
    return crc
}

private fun crc16Bitwise(bytes: ByteArray, count: Int): Int {
    var value = 0
    for (index in 0 until count) {
        value = value xor (bytes[index].toInt() and 255)
        repeat(8) { value = if (value and 1 != 0) (value ushr 1) xor 0xa001 else value ushr 1 }
    }
    return value and 65535
}

private fun rejectsLikeOriginal() {
    val big = ByteArray(65528)
    for (factory in listOf<() -> Any>({ TsRtpStreamer({}, 1, audio = true) }, { Original({}, 1, audio = true) })) {
        val s = factory()
        val result = runCatching {
            if (s is TsRtpStreamer) { s.onAccessUnit(ByteArray(10), 0, true); s.onAudioFrame(big, 0) }
            else (s as Original).run { onAccessUnit(ByteArray(10), 0, true); onAudioFrame(big, 0) }
        }
        check(result.exceptionOrNull() is IllegalArgumentException)
    }
}

fun main(args: Array<String>) {
    val cases = args.firstOrNull()?.toInt() ?: 600
    var datagrams = 0L
    for (seed in 0 until cases) datagrams += runCase(seed.toLong(), seed % 3)
    println("RT-01: $cases/$cases seeded video/AAC/LPCM sessions byte-identical to the original ($datagrams datagrams)")
    rejectsLikeOriginal()
    println("RT-01: oversized bounded PES rejected as in the original")
    val random = Random(7)
    repeat(5000) {
        val data = ByteArray(random.nextInt(600)).also(random::nextBytes)
        val from = if (data.isEmpty()) 0 else random.nextInt(data.size)
        check(TsRtpStreamer.crc32Mpeg(data, from, data.size) == crc32Bitwise(data, from, data.size))
        check(UCarFrameReader.crc16Arc(data, data.size - from) == crc16Bitwise(data, data.size - from))
    }
    println("RT-01: 5000/5000 table CRC-32/MPEG-2 and CRC-16/ARC results equal the bitwise definitions")
    println("RT-01 PASS")
}
