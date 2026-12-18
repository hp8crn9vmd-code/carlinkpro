// QA-23 / QA-26 / QA-27: deterministic recovery cycles with resource and heap accounting at quiescent points.
package carlinkpro

import java.io.File
import java.lang.management.ManagementFactory
import java.net.*
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicInteger
import org.aionlink.projection.TsRtpStreamer
import org.aionlink.wifi.ExperimentalAuthExchangeTest

private val threads = ManagementFactory.getThreadMXBean()
private fun fds() = File("/proc/self/fd").list()?.size ?: -1
private fun quiescent(threadBase: Int, fdBase: Int): Pair<Int, Int> {
    // Owned I/O threads and sockets must be released after a bounded cleanup period.
    val deadline = System.nanoTime() + 3_000_000_000L
    while (true) {
        val t = threads.threadCount; val f = fds()
        if ((t <= threadBase && f <= fdBase) || System.nanoTime() > deadline) return t to f
        Thread.sleep(5)
    }
}
private fun heapAfterGc(): Long {
    repeat(3) { System.gc(); Thread.sleep(20) }
    val rt = Runtime.getRuntime(); return rt.totalMemory() - rt.freeMemory()
}

private fun control(round: Int): Socket {
    val socket = Socket(loop, 57219); socket.soTimeout = 3000
    check(socket.getInputStream().read() >= 0) { "round $round: no control data" }
    return socket
}

/** Stage 0: CONTROL lost; 1: network lost during auth; 2: media lost while PLAYING. Then recover to PLAYING and cancel. */
private fun recoveryCycle(stage: Int, cycle: Int) {
    val streams = LinkedBlockingQueue<Stream>()
    val routes = LinkedBlockingQueue<Route>()
    val releases = AtomicInteger(); val grants = CopyOnWriteArrayList<Grant>()
    ServerSocket(0, 2, loop).use { server ->
        server.soTimeout = 5000
        val engine = PhoneEngine({ Route(loop, server.localPort).also { it.onRelease = { releases.incrementAndGet() }; routes.add(it) } },
            { grant().also { grants.add(it) } }, retries = 1) { streams.add(it) }
        val task = FutureTask { engine.run() }
        Thread(task, "qa23-engine").start()
        try {
            val first = routes.poll(3, TimeUnit.SECONDS)!!
            var stale: Stream? = null
            when (stage) {
                0 -> server.accept().use { ExperimentalAuthExchangeTest().peer(it, false); control(cycle).close() }
                1 -> server.accept().use { first.networkLost() }
                else -> server.accept().use {
                    ExperimentalAuthExchangeTest().peer(it, false)
                    control(cycle).use {
                        Socket(loop, 7236).use { sink -> DatagramSocket(0, loop).use { rx ->
                            play(sink, rx.localPort, "UDP")
                            stale = streams.poll(3, TimeUnit.SECONDS)!!
                            stale!!.video(byteArrayOf(0, 0, 0, 1, 0x65) + ByteArray(2048), 0, true)
                        } }
                    }
                }
            }
            check(routes.poll(3, TimeUnit.SECONDS) != null) { "cycle $cycle: no retry route" }
            server.accept().use { ExperimentalAuthExchangeTest().peer(it, false) }
            control(cycle).use {
                Socket(loop, 7236).use { sink -> DatagramSocket(0, loop).use { rx ->
                    rx.soTimeout = 3000
                    play(sink, rx.localPort, "UDP")
                    val stream = streams.poll(3, TimeUnit.SECONDS)!!
                    check(stream !== stale && stream.isActive)
                    stale?.let { old -> check(!old.isActive); check(runCatching { old.video(byteArrayOf(1), 0, false) }.isFailure) }
                    stream.video(byteArrayOf(0, 0, 0, 1, 0x65) + ByteArray(4096), 1000, true)
                    stream.audio(TsRtpStreamer.adtsHeader(64) + ByteArray(64), 1000)
                    val packet = DatagramPacket(ByteArray(1500), 1500); rx.receive(packet)
                    check(packet.data[12].toInt() == 0x47)
                    engine.close()
                    check(task.get(3, TimeUnit.SECONDS) == End.CANCELLED) { "cycle $cycle: not cancelled" }
                    check(!stream.isActive)
                } }
            }
            check(releases.get() == 2) { "cycle $cycle: ${releases.get()} route releases" }
            check(grants.size == 2 && grants.all { g -> (g.pin + g.clientId).all { it == 0.toByte() } })
        } finally { engine.close() }
    }
}

/** Terminal outcomes must never be retried. */
private fun terminalCycle(cycle: Int) {
    var calls = 0
    check(PhoneEngine({ Route(loop) }, { calls++; null }) { error("stream") }.run() == End.DENIED && calls == 1)
    ServerSocket(0, 1, loop).use { server ->
        calls = 0
        val engine = PhoneEngine({ Route(loop, server.localPort) }, { calls++; grant() }, retries = 2) { error("stream") }
        val task = FutureTask { engine.run() }
        Thread(task, "qa23-terminal").start()
        try {
            server.accept().use { ExperimentalAuthExchangeTest().peer(it, true) }
            check(task.get(3, TimeUnit.SECONDS) == End.REJECTED && calls == 1) { "cycle $cycle: rejected proof retried" }
        } finally { engine.close() }
    }
}

fun main(args: Array<String>) {
    val cycles = args.firstOrNull()?.toInt() ?: 300
    val warmup = 15
    repeat(warmup) { recoveryCycle(it % 3, -1 - it); terminalCycle(-1 - it) }
    val heap0 = heapAfterGc()
    val threadBase = threads.threadCount; val fdBase = fds()
    val samples = ArrayList<Long>()
    var maxThreads = 0; var maxFds = 0
    val stages = IntArray(3)
    val start = System.nanoTime()
    for (cycle in 0 until cycles) {
        recoveryCycle(cycle % 3, cycle); stages[cycle % 3]++
        if (cycle % 10 == 9) terminalCycle(cycle)
        val (t, f) = quiescent(threadBase, fdBase)
        check(t <= threadBase && f <= fdBase) { "cycle $cycle: threads $t/$threadBase, fds $f/$fdBase after cleanup" }
        maxThreads = maxOf(maxThreads, t); maxFds = maxOf(maxFds, f)
        if (cycle % 50 == 49) samples += heapAfterGc()
    }
    val seconds = (System.nanoTime() - start) / 1e9
    println("QA-23 CarLink: $cycles/$cycles recovery cycles to PLAYING (control loss ${stages[0]}, auth network loss ${stages[1]}, media loss ${stages[2]}) in %.1f s".format(seconds))
    println("QA-23 CarLink: ${cycles / 10}/${cycles / 10} denied and ${cycles / 10}/${cycles / 10} rejected-proof sessions ended without retry; stale outputs rejected after every media loss")
    println("QA-27 CarLink: threads and file descriptors returned to baseline ($threadBase threads, $fdBase fds) after each of $cycles cycles")
    val budget = 8L * 1024 * 1024
    val growth = samples.maxOrNull()?.minus(heap0) ?: 0L
    println("QA-26 CarLink: heap after GC baseline %.1f MB, samples %s MB, max growth %.2f MB (budget 8 MB)".format(
        heap0 / 1e6, samples.joinToString { "%.1f".format(it / 1e6) }, growth / 1e6))
    check(growth <= budget) { "Heap growth above budget" }
    println("QA-23/26/27 LIMITATION: loopback JVM peer, IP route and UDP media only; no USB/BLE radio, Android lifecycle or RSS measurement")
    println("QA-23/26/27 PASS")
}
