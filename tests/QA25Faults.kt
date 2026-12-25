// QA-25: seeded fault injection against PhoneEngine with loopback peers.
package carlinkpro

import java.io.File
import java.io.IOException
import java.lang.management.ManagementFactory
import java.net.*
import java.util.Random
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.aionlink.iccoa.UCarFrameWriter
import org.aionlink.wifi.ExperimentalAuthExchangeTest

private val bean = ManagementFactory.getThreadMXBean()
private fun descriptors() = File("/proc/self/fd").list()?.size ?: -1
private val uncaughtError = AtomicReference<Throwable?>()

enum class Fault { AUTH_EOF, AUTH_STALL, AUTH_GARBAGE, AUTH_TRUNCATED, AUTH_FRAGMENTED, CONTROL_STALL, RTSP_GARBAGE, RTSP_EOF,
    AUTHORIZE_THROWS, ROUTE_THROWS, TCP_MEDIA_SINK_CLOSED, UDP_MEDIA_SLOW_SINK }

/** Relays one connection, splitting writes into 1-3 byte chunks with short seeded pauses in both directions. */
private class FragmentingProxy(private val target: Int, private val random: Random) : AutoCloseable {
    val server = ServerSocket(0, 1, loop)
    private val pool = Executors.newFixedThreadPool(3)
    private val sockets = CopyOnWriteArrayList<Socket>()
    init {
        pool.execute {
            runCatching {
                val a = server.accept().also { sockets += it }; val b = Socket(loop, target).also { sockets += it }
                fun pump(from: Socket, to: Socket, seed: Long) = pool.execute {
                    val r = Random(seed); val buf = ByteArray(3)
                    runCatching {
                        val input = from.getInputStream(); val out = to.getOutputStream()
                        while (true) {
                            val n = input.read(buf, 0, 1 + r.nextInt(3)); if (n < 0) break
                            out.write(buf, 0, n); out.flush(); if (r.nextInt(8) == 0) Thread.sleep(1)
                        }
                    }
                    runCatching { to.shutdownOutput() }
                }
                pump(a, b, random.nextLong()); pump(b, a, random.nextLong())
            }
        }
    }
    override fun close() { runCatching { server.close() }; sockets.forEach { runCatching { it.close() } }; pool.shutdownNow(); pool.awaitTermination(3, TimeUnit.SECONDS) }
}

private fun controlUp(): Socket = Socket(loop, 57219).also { it.soTimeout = 3000; check(it.getInputStream().read() >= 0) }

/** Returns the session end. [retries] = 1 so eligible faults show one bounded retry. */
private fun inject(fault: Fault, random: Random): Pair<End, Int> {
    val routes = AtomicInteger(); val releases = AtomicInteger()
    val streams = LinkedBlockingQueue<Stream>()
    val grants = CopyOnWriteArrayList<Grant>()
    ServerSocket(0, 2, loop).use { server ->
        server.soTimeout = 5000
        val proxy = if (fault == Fault.AUTH_FRAGMENTED) FragmentingProxy(server.localPort, random) else null
        val options = SessionOptions(authTimeoutMillis = 400, playTimeoutMillis = 400)
        val engine = PhoneEngine({
            if (fault == Fault.ROUTE_THROWS) throw IllegalStateException("injected")
            routes.incrementAndGet()
            Route(loop, proxy?.server?.localPort ?: server.localPort).also { it.onRelease = { releases.incrementAndGet() } }
        }, {
            if (fault == Fault.AUTHORIZE_THROWS) throw IllegalStateException("injected")
            grant().also { grants.add(it) }
        }, retries = 1, options = options) { streams.add(it) }
        val task = FutureTask { engine.run() }
        Thread(task, "qa25-engine").start()
        try {
            fun eachAttempt(block: () -> Unit) { repeat(2) { if (!task.isDone) runCatching { block() } } }
            when (fault) {
                Fault.AUTH_EOF -> eachAttempt { server.accept().close() }
                Fault.AUTH_STALL -> eachAttempt { server.accept().use { Thread.sleep(500) } }
                Fault.AUTH_GARBAGE -> server.accept().use { it.getOutputStream().write(ByteArray(64).also(random::nextBytes)); Thread.sleep(50) }
                Fault.AUTH_TRUNCATED -> eachAttempt { server.accept().use {
                    val frame = UCarFrameWriter.frame(UCarFrameWriter.flags(0, 1, 2), 3, 2, ByteArray(200), 1, 1)
                    it.getOutputStream().write(frame, 0, 20 + random.nextInt(150))
                } }
                Fault.AUTH_FRAGMENTED -> server.accept().use {
                    ExperimentalAuthExchangeTest().peer(it, false)
                    controlUp().use { Socket(loop, 7236).use { sink -> DatagramSocket(0, loop).use { rx ->
                        rx.soTimeout = 3000; play(sink, rx.localPort, "UDP")
                        val stream = streams.poll(3, TimeUnit.SECONDS)!!
                        stream.video(byteArrayOf(0, 0, 0, 1, 0x65) + ByteArray(2000), 0, true)
                        rx.receive(DatagramPacket(ByteArray(1500), 1500))
                        engine.close()
                    } } }
                }
                Fault.CONTROL_STALL -> eachAttempt { server.accept().use { ExperimentalAuthExchangeTest().peer(it, false); Thread.sleep(500) } }
                Fault.RTSP_GARBAGE, Fault.RTSP_EOF -> eachAttempt { server.accept().use {
                    ExperimentalAuthExchangeTest().peer(it, false)
                    controlUp().use { Socket(loop, 7236).use { sink ->
                        sink.soTimeout = 1000
                        if (fault == Fault.RTSP_GARBAGE) {
                            val junk = ByteArray(512).also(random::nextBytes)
                            sink.getOutputStream().write("RTSP/1.0 200 OK\r\nCSeq: x\r\nContent-Length: 99999999\r\n\r\n".toByteArray() + junk)
                        }
                        runCatching { sink.getInputStream().read() }
                    } }
                    Thread.sleep(450)
                } }
                Fault.AUTHORIZE_THROWS, Fault.ROUTE_THROWS -> {}
                Fault.TCP_MEDIA_SINK_CLOSED, Fault.UDP_MEDIA_SLOW_SINK -> server.accept().use {
                    ExperimentalAuthExchangeTest().peer(it, false)
                    controlUp().use { Socket(loop, 7236).use { sink ->
                        val tcp = fault == Fault.TCP_MEDIA_SINK_CLOSED
                        val listener = ServerSocket(0, 1, loop)
                        val rx = if (tcp) null else DatagramSocket(0, loop).apply { receiveBufferSize = 4096 }
                        try {
                            play(sink, if (tcp) listener.localPort else rx!!.localPort, if (tcp) "TCP" else "UDP")
                            val stream = streams.poll(3, TimeUnit.SECONDS)!!
                            val failure = AtomicReference<Throwable?>()
                            val producer = Thread({
                                var t = 0L
                                try { while (true) { stream.video(byteArrayOf(0, 0, 0, 1, 0x41) + ByteArray(8000), t, t == 0L); t += 33_333 } }
                                catch (_: IllegalStateException) {} catch (_: IOException) {} catch (e: Throwable) { failure.set(e) }
                            }, "qa25-producer")
                            producer.start()
                            if (tcp) listener.accept().use { media -> media.getInputStream().read(ByteArray(4096)) }
                            else { Thread.sleep(100); engine.close() } // A full receive buffer drops datagrams; the producer is never blocked.
                            producer.join(3000)
                            check(!producer.isAlive && failure.get() == null) { "$fault producer: ${failure.get()}" }
                            check(!stream.isActive)
                        } finally { listener.close(); rx?.close() }
                    } }
                }
            }
            val end = task.get(5, TimeUnit.SECONDS)
            engine.close()
            val deadline = System.nanoTime() + 2_000_000_000L
            while (releases.get() < routes.get() && System.nanoTime() < deadline) Thread.sleep(2)
            check(releases.get() == routes.get()) { "$fault: ${routes.get()} routes, ${releases.get()} releases" }
            check(grants.all { g -> (g.pin + g.clientId).all { it == 0.toByte() } }) { "$fault: grant not zeroed" }
            return end to routes.get()
        } finally { engine.close(); proxy?.close() }
    }
}

// Expected end and number of attempts for each fault: transient faults retry once, terminal ones never retry.
// TCP media loss is LOST and retried; no peer answers the retry, so that session ends TIMEOUT after two attempts.
private val expected = mapOf(
    Fault.AUTH_EOF to (End.LOST to 2), Fault.AUTH_STALL to (End.TIMEOUT to 2), Fault.AUTH_GARBAGE to (End.INVALID to 1),
    Fault.AUTH_TRUNCATED to (End.LOST to 2), Fault.AUTH_FRAGMENTED to (End.CANCELLED to 1), Fault.CONTROL_STALL to (End.TIMEOUT to 2),
    Fault.RTSP_GARBAGE to (End.LOST to 2), Fault.RTSP_EOF to (End.LOST to 2), Fault.AUTHORIZE_THROWS to (End.LOCAL_ERROR to 1),
    Fault.ROUTE_THROWS to (End.LOCAL_ERROR to 0), Fault.TCP_MEDIA_SINK_CLOSED to (End.TIMEOUT to 2), Fault.UDP_MEDIA_SLOW_SINK to (End.CANCELLED to 1))

fun main(args: Array<String>) {
    val rounds = args.firstOrNull()?.toInt() ?: 25
    val observe = args.getOrNull(1) == "observe"
    Thread.setDefaultUncaughtExceptionHandler { t, e -> e.printStackTrace(); uncaughtError.compareAndSet(null, IllegalStateException("uncaught in ${t.name}", e)) }
    val random = Random(25)
    Fault.entries.forEach { inject(it, random) }
    System.gc(); Thread.sleep(200)
    val threadBase = bean.threadCount; val fdBase = descriptors()
    var total = 0
    val start = System.nanoTime()
    for (round in 0 until rounds) for (fault in Fault.entries.shuffled(random)) {
        val result = inject(fault, random)
        if (observe) println("$fault -> $result")
        else check(result == expected[fault]) { "round $round $fault: got $result, expected ${expected[fault]}" }
        val deadline = System.nanoTime() + 3_000_000_000L
        while ((bean.threadCount > threadBase || descriptors() > fdBase) && System.nanoTime() < deadline) Thread.sleep(5)
        check(bean.threadCount <= threadBase && descriptors() <= fdBase) { "round $round $fault: threads ${bean.threadCount}/$threadBase fds ${descriptors()}/$fdBase" }
        uncaughtError.get()?.let { throw it }
        total++
    }
    println("QA-25 CarLink: $total/$total seeded fault injections (${Fault.entries.size} faults x $rounds rounds, seed 25) in %.1f s".format((System.nanoTime() - start) / 1e9))
    for (fault in Fault.entries) println("QA-25 CarLink: ${fault.name.lowercase()} -> ${expected[fault]!!.first} after ${expected[fault]!!.second} attempt(s)")
    println("QA-25 CarLink: routes released, grants zeroed, producers stopped, no uncaught exception; threads $threadBase and fds $fdBase at baseline after each injection")
    println("QA-25 LIMITATION: loopback IP peers; codec failure, permission revocation and USB/radio faults need Android or device runs")
    println("QA-25 PASS")
}
