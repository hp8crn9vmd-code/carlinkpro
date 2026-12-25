// Emulator tests, host side. A head unit on the host, reached by the example app through `adb reverse`, drives the app
// on a real Android runtime:
//   lifecycle  launch, media, touches, link loss, background, rotation (activity recreated), force stop
//   trust      the independent C receiver pairs once, then resumes from Android Keystore, also after the app was killed
//   capture    screen capture with consent denied and granted, encoded by the emulator's AVC encoder
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.system.exitProcess

const val APP = "carlinkpro.example"
const val LOG = "CarLinkExample"

fun adb(vararg args: String): String {
    val p = ProcessBuilder("adb", *args).redirectErrorStream(true).start()
    val out = p.inputStream.bufferedReader().readText()
    check(p.waitFor(60, TimeUnit.SECONDS)) { "adb ${args.joinToString(" ")} hung" }
    return out
}

fun appLog() = adb("logcat", "-d", "-v", "brief").lines().filter { LOG in it }

fun waitFor(what: String, ms: Long = 30_000, step: Long = 200, ready: () -> Boolean) {
    val end = System.currentTimeMillis() + ms
    while (!ready()) {
        check(System.currentTimeMillis() < end) { "$what: not in ${ms / 1000} s" }
        Thread.sleep(step)
    }
}

fun waitLog(text: String) = waitFor("\"$text\" in the app log", step = 500) { appLog().any { text in it } }

/** Listens on the host and forwards the same device port to it. adb's exit code is not trusted alone. */
fun listen(port: Int): ServerSocket {
    val server = ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 8) }
    repeat(3) {
        adb("reverse", "tcp:$port", "tcp:$port")
        if (adb("reverse", "--list").lines().any { "tcp:$port tcp:$port" in it }) return server
        Thread.sleep(1000)
    }
    error("adb reverse tcp:$port is not listed")
}

fun launch(vararg extras: String) = adb("shell", "am", "start", "-W", "-n", "$APP/.MainActivity", *extras)
fun stop() = adb("shell", "am", "force-stop", APP)

/** Accepts phones on [port] and negotiates with each; [links] delivers those that reached PLAY. */
class Bench(port: Int) : AutoCloseable {
    val media = Media()
    val links = LinkedBlockingQueue<HeadUnit>()
    val failures = LinkedBlockingQueue<String>()
    @Volatile var accepted = 0
    private val server = listen(port)
    init {
        thread(isDaemon = true, name = "bench-accept") {
            try {
                while (true) {
                    val socket = server.accept()
                    socket.tcpNoDelay = true
                    accepted++
                    thread(isDaemon = true) {
                        val phone = HeadUnit(socket, media)
                        try { links += phone.open() } catch (e: Throwable) { failures += "$e"; phone.close() }
                    }
                }
            } catch (_: IOException) {
            }
        }
    }

    fun link(step: String): HeadUnit = links.poll(45, TimeUnit.SECONDS) ?: error("$step: no projection; head unit: ${failures.toList()}")

    fun flows(step: String, frames: Int = 30) {
        val v = media.video.get()
        val a = media.audio.get()
        waitFor("$step: $frames video frames and audio", 20_000, 20) { media.video.get() >= v + frames && media.audio.get() > a }
        println("Lifecycle $step: ${media.video.get() - v} video frames, ${media.audio.get() - a} audio frames")
    }

    override fun close() = server.close()
}

/** Locks the rotation through the window manager; Android 10 lacks that command and gets the setting instead. */
fun rotate(rotation: Int) {
    val out = adb("shell", "cmd", "window", "user-rotation", "lock", "$rotation")
    if ("nknown" in out || "rror" in out || "xception" in out) {
        adb("shell", "settings", "put", "system", "accelerometer_rotation", "0")
        adb("shell", "settings", "put", "system", "user_rotation", "$rotation")
    }
}

fun lifecycle() = Bench(7300).use { bench ->
    rotate(0)
    launch("--ei", "debugPort", "7300", "--es", "pin", "123456")
    var phone = bench.link("launch")
    bench.flows("launch")

    repeat(5) { phone.touch(0, 100 + it, 200); phone.touch(1, 100 + it, 200) }
    waitFor("10 touches in the app") { appLog().count { " touch Touch(" in it } >= 10 }
    println("Lifecycle touches: 10 of 10 reached the app's onTouch")

    phone.close()
    phone = bench.link("reconnect after link loss")
    bench.flows("reconnect after link loss")

    adb("shell", "input", "keyevent", "KEYCODE_HOME")
    Thread.sleep(2000)
    bench.flows("in the background (session kept)")
    launch()
    bench.flows("back in the foreground")

    for ((rotation, step) in listOf(1 to "rotation (activity recreated)", 0 to "rotation back")) {
        val old = phone
        rotate(rotation)
        phone = bench.link(step)
        waitFor("$step: the old session closes") { old.closed }
        bench.flows(step)
    }

    // Longer than the 20 s after which a phone drops a silent head unit: heartbeats keep the session.
    val accepted = bench.accepted
    Thread.sleep(25_000)
    check(!phone.closed && bench.accepted == accepted) { "the session did not survive 25 s" }
    bench.flows("after 25 s without a reconnect")

    stop()
    waitFor("force stop closes the link") { phone.closed }
    check(bench.media.errors.get() == 0) { "${bench.media.errors.get()} RTP or TS errors" }
    println("Lifecycle force stop: the link closed; ${bench.media.video.get()} video frames without an RTP or TS error")
}

/** The C receiver exits with 0 only after it authenticated the phone and parsed RTP, TS, video and AAC. */
fun trust(receiver: File) {
    val state = Files.createTempDirectory("receiver").toFile()
    val server = listen(7302).apply { soTimeout = 45_000 }
    fun session(mode: String) {
        val socket = server.accept()
        val process = ProcessBuilder(receiver.absolutePath, mode, "DEFAULT").directory(state)
            .redirectError(ProcessBuilder.Redirect.DISCARD).start()
        fun pump(from: java.io.InputStream, to: java.io.OutputStream) = thread(isDaemon = true) {
            runCatching {
                val buffer = ByteArray(8192)
                while (true) { val n = from.read(buffer); if (n < 0) break; to.write(buffer, 0, n); to.flush() }
            }
        }
        pump(socket.getInputStream(), process.outputStream)
        pump(process.inputStream, socket.getOutputStream())
        check(process.waitFor(30, TimeUnit.SECONDS)) { process.destroyForcibly(); "$mode: the C receiver did not finish" }
        socket.close()
        check(process.exitValue() == 0) { "$mode: the C receiver ended with ${process.exitValue()}" }
        println("Trust $mode: the independent C receiver authenticated the phone and parsed RTP, TS, video and AAC")
    }
    try {
        launch("--ei", "debugPort", "7302", "--es", "pin", "TESTONLY", "--ez", "trust", "true")
        session("PAIR")
        session("RESUME_USB") // The app retries after the receiver detached and resumes without the PIN.
        stop()
        // A new process, no PIN: the keys and the pairing come from Android Keystore and app storage.
        launch("--ei", "debugPort", "7302", "--ez", "trust", "true")
        session("RESUME_USB")
        println("Trust: resumed after the app was killed, without a PIN")
    } finally {
        stop()
        server.close()
        state.deleteRecursively()
    }
}

/** Taps the consent dialog's button whose text is one of [labels]. */
fun consent(vararg labels: String): String {
    val node = Regex("""<node [^>]*text="([^"]*)"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"""")
    var tapped: String? = null
    waitFor("a consent dialog with ${labels.toList()}", step = 1000) {
        adb("shell", "uiautomator", "dump", "/sdcard/consent.xml")
        val match = node.findAll(adb("shell", "cat", "/sdcard/consent.xml"))
            .firstOrNull { m -> labels.any { it.equals(m.groupValues[1], ignoreCase = true) } }
        if (match != null) {
            val (x1, y1, x2, y2) = match.groupValues.drop(2).map { it.toInt() }
            adb("shell", "input", "tap", "${(x1 + x2) / 2}", "${(y1 + y2) / 2}")
            tapped = match.groupValues[1]
        }
        tapped != null
    }
    return tapped!!
}

fun capture() = Bench(7301).use { bench ->
    val extras = arrayOf("--ei", "capturePort", "7301", "--es", "pin", "123456")
    adb("logcat", "-c")
    launch(*extras)
    waitLog("consent requested")
    println("Capture deny: tapped \"${consent("Cancel")}\"")
    waitLog("consent denied")
    Thread.sleep(5000)
    check(bench.accepted == 0 && bench.media.video.get() == 0) { "the app connected without consent" }
    println("Capture deny: no capture, no link")
    stop()

    adb("logcat", "-c")
    launch(*extras)
    waitLog("consent requested")
    println("Capture grant: tapped \"${consent("Start now", "Start")}\"")
    val phone = bench.link("capture")
    try {
        waitFor("30 captured frames with SPS, PPS and IDR", 40_000) { bench.media.video.get() >= 30 && bench.media.nalTypes.containsAll(listOf(5, 7, 8)) }
    } catch (e: IllegalStateException) {
        val focus = adb("shell", "dumpsys", "window").lines().filter { "mCurrentFocus" in it }.map { it.trim() }
        throw IllegalStateException("${e.message}; got ${bench.media.video.get()} frames, NAL types ${bench.media.nalTypes.sorted()}, " +
            "link closed: ${phone.closed}, screen: $focus", e)
    }
    check("isForeground=true" in adb("shell", "dumpsys", "activity", "services", APP)) { "the capture service is not in the foreground" }
    println("Capture grant: ${bench.media.video.get()} frames from the emulator's AVC encoder, NAL types ${bench.media.nalTypes.sorted()}, foreground service running")

    val accepted = bench.accepted
    stop()
    waitFor("the capture link closes") { phone.closed }
    Thread.sleep(3000)
    check(bench.accepted == accepted) { "capture reconnected after the app stopped" }
    println("Capture stop: the link closed and nothing reconnected")
}

fun main(args: Array<String>) {
    val api = adb("shell", "getprop", "ro.build.version.sdk").trim()
    println("Emulator API $api, ABI ${adb("shell", "getprop", "ro.product.cpu.abi").trim()}")
    adb("shell", "settings", "put", "system", "accelerometer_rotation", "0")
    val steps = listOf<Pair<String, () -> Unit>>("Lifecycle" to ::lifecycle, "Trust" to { trust(File(args[0])) }, "Capture" to ::capture)
    val crashes = mutableListOf<String>()
    for ((name, step) in steps) {
        adb("logcat", "-c")
        step()
        crashes += adb("logcat", "-d", "-v", "brief").lines()
            .filter { "FATAL EXCEPTION" in it || ("AndroidRuntime" in it && APP in it) || "ANR in $APP" in it }
        check(crashes.isEmpty()) { "$name: the app crashed\n${crashes.joinToString("\n")}" }
        println("$name PASS (API $api)")
    }
    exitProcess(0)
}
