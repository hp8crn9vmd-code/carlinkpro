// QA-24: cancellation and close races across startup, auth, control, media and backoff.
package carlinkpro

import java.io.File
import java.io.IOException
import java.lang.management.ManagementFactory
import java.net.*
import java.util.Random
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.aionlink.wifi.ExperimentalAuthExchangeTest

private val mx = ManagementFactory.getThreadMXBean()
private fun fdCount() = File("/proc/self/fd").list()?.size ?: -1
private val uncaught = AtomicReference<Throwable?>()

private enum class Stage { BEFORE_RUN, IN_ROUTE, IN_AUTHORIZE, DURING_AUTH, AWAITING_CONTROL, AWAITING_PLAY, PLAYING_WITH_PRODUCER, IN_BACKOFF }

private fun race(stage: Stage, random: Random, cycle: Int) {
    val releases = AtomicInteger(); val routesMade = AtomicInteger()
    val grants = CopyOnWriteArrayList<Grant>()
    val streams = LinkedBlockingQueue<Stream>()
    val reached = CountDownLatch(1)
    val producerError = AtomicReference<Throwable?>()
    ServerSocket(0, 2, loop).use { server ->
        server.soTimeout = 5000
        lateinit var engine: PhoneEngine
        engine = PhoneEngine({
            routesMade.incrementAndGet()
            if (stage == Stage.IN_ROUTE) { reached.countDown(); Thread.sleep(random.nextInt(3).toLong()) }
            Route(loop, server.localPort).also { it.onRelease = { releases.incrementAndGet() } }
        }, {
            if (stage == Stage.IN_AUTHORIZE) { reached.countDown(); Thread.sleep(random.nextInt(3).toLong()) }
            grant().also { grants.add(it) }
        }, retries = 2) { streams.add(it) }
        val task = FutureTask { engine.run() }
        val closer = { Thread.sleep(random.nextInt(4).toLong()); if (random.nextBoolean()) Thread { engine.close() }.start(); engine.close() }
        if (stage == Stage.BEFORE_RUN) { engine.close(); task.run(); check(task.get() == End.CANCELLED) ; check(routesMade.get() == 0); return }
        Thread(task, "qa24-engine").start()
        when (stage) {
            Stage.IN_ROUTE, Stage.IN_AUTHORIZE -> { check(reached.await(3, TimeUnit.SECONDS)); closer() }
            Stage.DURING_AUTH -> server.accept().use { closer(); check(task.get(3, TimeUnit.SECONDS) == End.CANCELLED) }
            Stage.AWAITING_CONTROL -> server.accept().use { ExperimentalAuthExchangeTest().peer(it, false); closer() }
            Stage.AWAITING_PLAY, Stage.PLAYING_WITH_PRODUCER -> server.accept().use {
                ExperimentalAuthExchangeTest().peer(it, false)
                Socket(loop, 57219).use { control ->
                    control.soTimeout = 3000; check(control.getInputStream().read() >= 0)
                    if (stage == Stage.AWAITING_PLAY) closer() else Socket(loop, 7236).use { sink -> DatagramSocket(0, loop).use { rx ->
                        play(sink, rx.localPort, "UDP")
                        val stream = streams.poll(3, TimeUnit.SECONDS)!!
                        val producer = Thread({
                            var t = 0L
                            try {
                                while (true) { stream.video(byteArrayOf(0, 0, 0, 1, 0x41) + ByteArray(1500), t, t == 0L); t += 33_333 }
                            } catch (_: IllegalStateException) { } catch (_: IOException) { } catch (e: Throwable) { producerError.set(e) }
                        }, "qa24-producer")
                        producer.start(); closer()
                        producer.join(3000); check(!producer.isAlive) { "cycle $cycle: producer still running" }
                        check(!stream.isActive)
                    } }
                }
            }
            Stage.IN_BACKOFF -> {
                server.accept().use { } // Lost before auth: first backoff is 250 ms.
                Thread.sleep(20L + random.nextInt(150)); closer()
            }
            Stage.BEFORE_RUN -> error("unreachable")
        }
        check(task.get(3, TimeUnit.SECONDS) == End.CANCELLED) { "cycle $cycle $stage: ${runCatching { task.get() }.getOrNull()}" }
        engine.close() // Idempotent after completion.
        producerError.get()?.let { throw IllegalStateException("cycle $cycle: producer failed", it) }
        val deadline = System.nanoTime() + 2_000_000_000L
        while (releases.get() < routesMade.get() && System.nanoTime() < deadline) Thread.sleep(2)
        check(releases.get() == routesMade.get()) { "cycle $cycle $stage: ${routesMade.get()} routes, ${releases.get()} releases" }
        check(grants.all { g -> (g.pin + g.clientId).all { it == 0.toByte() } }) { "cycle $cycle $stage: grant not zeroed" }
    }
}

fun main(args: Array<String>) {
    val cycles = args.firstOrNull()?.toInt() ?: 1000
    Thread.setDefaultUncaughtExceptionHandler { t, e -> e.printStackTrace(); uncaught.compareAndSet(null, IllegalStateException("uncaught in ${t.name}", e)) }
    val random = Random(24)
    val stages = Stage.entries
    repeat(16) { race(stages[it % stages.size], random, -1 - it) }
    System.gc(); Thread.sleep(100)
    val threadBase = mx.threadCount; val fdBase = fdCount()
    val counts = IntArray(stages.size)
    val start = System.nanoTime()
    for (cycle in 0 until cycles) {
        val stage = stages[cycle % stages.size]
        race(stage, random, cycle); counts[stage.ordinal]++
        val deadline = System.nanoTime() + 3_000_000_000L
        while ((mx.threadCount > threadBase || fdCount() > fdBase) && System.nanoTime() < deadline) Thread.sleep(5)
        check(mx.threadCount <= threadBase && fdCount() <= fdBase) { "cycle $cycle $stage: threads ${mx.threadCount}/$threadBase fds ${fdCount()}/$fdBase" }
        uncaught.get()?.let { throw it }
    }
    println("QA-24 CarLink: $cycles/$cycles close races ended CANCELLED in %.1f s (seed 24)".format((System.nanoTime() - start) / 1e9))
    println("QA-24 CarLink: per stage " + stages.joinToString { "${it.name.lowercase()} ${counts[it.ordinal]}" })
    println("QA-24 CarLink: every route released exactly once, every grant zeroed, producers stopped, no uncaught exception; threads $threadBase and fds $fdBase at baseline after each race")
    println("QA-24 LIMITATION: loopback IP route and JVM threads only; USB route and Android callbacks not raced")
    println("QA-24 PASS")
}
