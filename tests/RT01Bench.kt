import org.aionlink.projection.TsRtpStreamer
import reference.projection.TsRtpStreamer as Original

/** RT-01 benchmark: the media-check.kts workload (30 fps, 32/16 KiB video, AAC) through both streamers, interleaved rounds. */
private val key = byteArrayOf(0, 0, 0, 1, 0x65) + ByteArray(32768)
private val delta = byteArrayOf(0, 0, 0, 1, 0x41) + ByteArray(16384)
private val audio = TsRtpStreamer.adtsHeader(256) + ByteArray(256)
private var sink = 0L

private fun workload(video: (ByteArray, Long, Boolean) -> Unit, aac: (ByteArray, Long) -> Unit) {
    repeat(9000) { i ->
        val time = i * 1_000_000L / 30
        val sync = i % 30 == 0
        video(if (sync) key else delta, time, sync)
        aac(audio, time)
    }
}

private fun timeOptimized(): Long {
    val mux = TsRtpStreamer({ sink += it.size }, 42, true)
    val start = System.nanoTime(); workload(mux::onAccessUnit, mux::onAudioFrame); return System.nanoTime() - start
}

private fun timeOriginal(): Long {
    val mux = Original({ sink += it.size }, 42, true)
    val start = System.nanoTime(); workload(mux::onAccessUnit, mux::onAudioFrame); return System.nanoTime() - start
}

private fun allocated(block: () -> Unit): Long {
    val bean = java.lang.management.ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
    val id = Thread.currentThread().threadId()
    val before = bean.getThreadAllocatedBytes(id); block(); return bean.getThreadAllocatedBytes(id) - before
}

fun main() {
    repeat(3) { timeOriginal(); timeOptimized() }
    val original = LongArray(9); val optimized = LongArray(9)
    for (round in 0 until 9) { original[round] = timeOriginal(); optimized[round] = timeOptimized() }
    original.sort(); optimized.sort()
    val o = original[4] / 1e6; val n = optimized[4] / 1e6
    val payload = 9000 / 30 * (key.size + 29 * delta.size) + 9000L * audio.size
    println("RT-01 bench: 9000 video + 9000 AAC frames per round, median of 9 interleaved rounds")
    println("RT-01 bench: original %.1f ms (%.0f MB/s), optimized %.1f ms (%.0f MB/s), speedup %.2fx".format(
        o, payload / o / 1e3, n, payload / n / 1e3, o / n))
    val ao = allocated { timeOriginal() }; val an = allocated { timeOptimized() }
    println("RT-01 bench: heap allocated per round original %.1f MB, optimized %.1f MB (%.2fx less)".format(ao / 1e6, an / 1e6, ao.toDouble() / an))
    check(sink > 0)
}
