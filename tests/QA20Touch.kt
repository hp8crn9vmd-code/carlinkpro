// QA-20 / QA-21: touch geometry against an independent exact-fraction oracle, and UIBC multi-touch parsing.
import carlinkpro.sdk.Point
import carlinkpro.sdk.Touch
import java.math.BigInteger
import java.util.Random
import org.aionlink.projection.UibcEvent
import org.aionlink.projection.UibcMapper
import org.aionlink.projection.UibcParser

/** Exact fraction, built the same way as the documented formula: scale = min(W/cw, H/ch), offset = (W - cw*scale)/2. */
private class Q(n: BigInteger, d: BigInteger) : Comparable<Q> {
    val n: BigInteger; val d: BigInteger
    init { val g = n.gcd(d).let { if (d.signum() < 0) it.negate() else it }; this.n = n / g; this.d = d / g }
    constructor(v: Long) : this(BigInteger.valueOf(v), BigInteger.ONE)
    operator fun plus(o: Q) = Q(n * o.d + o.n * d, d * o.d)
    operator fun minus(o: Q) = Q(n * o.d - o.n * d, d * o.d)
    operator fun times(o: Q) = Q(n * o.n, d * o.d)
    operator fun div(o: Q) = Q(n * o.d, d * o.n)
    override fun compareTo(other: Q) = (n * other.d).compareTo(other.n * d)
    fun floor(): Long = n.divide(d).let { if (n.signum() < 0 && it * d != n) it - BigInteger.ONE else it }.toLong()
    fun toDouble() = java.math.BigDecimal(n).divide(java.math.BigDecimal(d), java.math.MathContext.DECIMAL128).toDouble()
}

private fun oracle(px: Int, py: Int, w: Int, h: Int, cw: Int, ch: Int): Pair<Q, Q>? {
    val sx = Q(w.toLong()) / Q(cw.toLong()); val sy = Q(h.toLong()) / Q(ch.toLong())
    val scale = if (sx <= sy) sx else sy
    val two = Q(2)
    val left = (Q(w.toLong()) - Q(cw.toLong()) * scale) / two
    val top = (Q(h.toLong()) - Q(ch.toLong()) * scale) / two
    val x = (Q(px.toLong()) - left) / scale; val y = (Q(py.toLong()) - top) / scale
    val zero = Q(0)
    if (x < zero || y < zero || x >= Q(cw.toLong()) || y >= Q(ch.toLong())) return null
    return x to y
}

// The previous floating-point implementations, kept only to count the corrected results.
private fun oldFit(px: Int, py: Int, w: Int, h: Int, cw: Int, ch: Int): Pair<Int, Int>? {
    val scale = minOf(w.toDouble() / cw, h.toDouble() / ch)
    val x = (px - (w - cw * scale) / 2) / scale; val y = (py - (h - ch * scale) / 2) / scale
    if (x < 0 || y < 0 || x >= cw || y >= ch) return null
    return x.toInt() to y.toInt()
}
private fun oldMap(px: Int, py: Int, w: Int, h: Int, sw: Int, sh: Int): Pair<Float, Float>? {
    val scale = minOf(w.toFloat() / sw, h.toFloat() / sh)
    val x = (px - (w - sw * scale) / 2f) / scale; val y = (py - (h - sh * scale) / 2f) / scale
    if (x < 0f || y < 0f || x >= sw || y >= sh) return null
    return x to y
}

private val videos = listOf(1280 to 720, 720 to 1280, 1024 to 1024, 1920 to 720, 1080 to 1920, 1920 to 1080, 640 to 480, 800 to 480)
private val screens = listOf(1080 to 2400, 1440 to 3200, 2400 to 1080, 1080 to 1920, 1280 to 720, 1600 to 2560, 720 to 1600, 1768 to 2208, 1024 to 1024)

private fun geometry(points: Int) {
    val random = Random(20)
    var accepted = 0; var rejected = 0; var oldFitWrong = 0; var oldMapWrong = 0; var edges = 0
    var n = 0
    while (n < points) for (v in videos) for (s in screens) {
        if (n >= points) break
        val (w, h) = v; val (cw, ch) = s
        // Mix uniform points (some outside the frame) with points on exact bar and pixel boundaries.
        val (px, py) = if (random.nextInt(4) == 0) {
            edges++
            val e = oracleEdge(random, w, h, cw, ch); e
        } else (random.nextInt(w + 40) - 20) to (random.nextInt(h + 40) - 20)
        val expected = oracle(px, py, w, h, cw, ch)
        val id = random.nextInt(32)
        val fit = Touch(5, w, h, listOf(Point(id, px, py)), gesture = random.nextBoolean()).let { t -> t.fit(cw, ch)?.also {
            check(it.width == cw && it.height == ch && it.action == 5 && it.gesture == t.gesture && it.points.single().id == id)
        } }
        val exp = expected?.let { it.first.floor().toInt() to it.second.floor().toInt() }
        check(fit?.points?.single()?.let { it.x to it.y } == exp) { "fit $v->$s ($px,$py): expected $exp got ${fit?.points}" }
        val mapped = UibcMapper.map(px, py, w, h, cw, ch)
        check(mapped == expected?.let { it.first.toDouble().toFloat() to it.second.toDouble().toFloat() }) { "map $v->$s ($px,$py): expected $expected got $mapped" }
        if (oldFit(px, py, w, h, cw, ch) != exp) oldFitWrong++
        if (oldMap(px, py, w, h, cw, ch)?.let { Math.floor(it.first.toDouble()).toInt() to Math.floor(it.second.toDouble()).toInt() } != exp) oldMapWrong++
        if (expected == null) rejected++ else accepted++
        n++
    }
    println("QA-20 CarLink: $n/$n seeded points over ${videos.size} video x ${screens.size} screen sizes match the exact-fraction oracle ($accepted inside content, $rejected in bars or outside, $edges on exact edges)")
    println("QA-20 CarLink: pointer IDs, action, gesture flag and content size retained; previous floating-point code differed on $oldFitWrong (Touch.fit) and $oldMapWrong (UibcMapper) of these points")
    // Whole-gesture rejection when any pointer is in a bar.
    val random2 = Random(21); var gestures = 0
    repeat(2000) {
        val (w, h) = videos[random2.nextInt(videos.size)]; val (cw, ch) = screens[random2.nextInt(screens.size)]
        val pts = List(1 + random2.nextInt(10)) { Point(it, random2.nextInt(w + 40) - 20, random2.nextInt(h + 40) - 20) }
        val result = Touch(2, w, h, pts).fit(cw, ch)
        val anyOut = pts.any { oracle(it.x, it.y, w, h, cw, ch) == null }
        check((result == null) == anyOut)
        if (result != null) check(result.points.map { it.id } == pts.map { it.id })
        gestures++
    }
    check(Touch(0, 1280, 720, emptyList()).fit(1080, 2400) == null && Touch(0, 0, 720, listOf(Point(0, 1, 1))).fit(1080, 2400) == null)
    check(Touch(0, 1280, 720, listOf(Point(0, Int.MAX_VALUE, 1))).fit(1080, 2400) == null && UibcMapper.map(Int.MIN_VALUE, 0, 1280, 720, 1080, 2400) == null)
    println("QA-20 CarLink: $gestures/$gestures multi-pointer gestures rejected as a whole exactly when any pointer is outside content; empty, zero-size and extreme inputs rejected")
}

/** A point on an exact bar edge or on an exact pixel boundary of the content. */
private fun oracleEdge(random: Random, w: Int, h: Int, cw: Int, ch: Int): Pair<Int, Int> {
    // Choose content pixel boundaries and map them forward exactly, rounding to the nearest frame pixel.
    val cx = random.nextInt(cw + 1); val cy = random.nextInt(ch + 1)
    val sx = Q(w.toLong()) / Q(cw.toLong()); val sy = Q(h.toLong()) / Q(ch.toLong())
    val scale = if (sx <= sy) sx else sy
    val left = (Q(w.toLong()) - Q(cw.toLong()) * scale) / Q(2); val top = (Q(h.toLong()) - Q(ch.toLong()) * scale) / Q(2)
    val fx = (Q(cx.toLong()) * scale + left).floor().toInt() + random.nextInt(3) - 1
    val fy = (Q(cy.toLong()) * scale + top).floor().toInt() + random.nextInt(3) - 1
    return fx to fy
}

private fun json(action: Int, ptrs: List<Triple<Int, Int, Int>>): String {
    val sb = StringBuilder("{\"type\":1,\"action\":$action,\"width\":1280,\"height\":720,\"count\":${ptrs.size}")
    ptrs.forEachIndexed { i, (id, x, y) -> sb.append(",\"trackID$i\":$id,\"x$i\":$x,\"y$i\":$y") }
    return sb.append('}').toString()
}

private fun multiTouch() {
    val random = Random(22)
    var gestures = 0; var events = 0
    repeat(500) {
        // Build a gesture: down, pointer downs, moves, pointer ups, up or cancel; interleave key events.
        val expected = ArrayList<UibcEvent>(); val wire = StringBuilder()
        val active = ArrayList<Int>()
        fun pointers() = active.map { Triple(it, random.nextInt(1280), random.nextInt(720)) }
        fun emit(action: Int, ptrs: List<Triple<Int, Int, Int>>) {
            wire.append(json(action, ptrs))
            expected += UibcEvent.Touch(action, 1280, 720, ptrs.map { UibcEvent.Pointer(it.first, it.second, it.third) })
        }
        active += random.nextInt(100); emit(0, pointers())
        repeat(random.nextInt(9)) { var id: Int; do { id = random.nextInt(100) } while (id in active); active += id; emit(5, pointers()) }
        repeat(1 + random.nextInt(20)) {
            emit(2, pointers())
            if (random.nextInt(5) == 0) { val k = random.nextInt(300); wire.append("{\"type\":2,\"action\":0,\"keycode\":$k,\"metaState\":1}"); expected += UibcEvent.Key(0, k, 1) }
        }
        while (active.size > 1) { emit(6, pointers()); active.removeAt(random.nextInt(active.size)) }
        emit(if (random.nextInt(4) == 0) 3 else 1, pointers())
        // Deliver in random chunk sizes.
        val parser = UibcParser(); val got = ArrayList<UibcEvent>(); var i = 0
        while (i < wire.length) { val j = minOf(wire.length, i + 1 + random.nextInt(64)); got += parser.feed(wire.substring(i, j)); i = j }
        check(got == expected) { "gesture $it mismatch" }
        val final = got.last() as UibcEvent.Touch
        check(final.action == 1 || final.action == 3) // Every gesture ends with up or cancel: no pointer is left down.
        gestures++; events += got.size
    }
    println("QA-21 CarLink: $gestures/$gestures seeded gestures (1-10 pointers, down/pointer-down/move/pointer-up/up/cancel, interleaved keys) parsed in order across random chunk boundaries ($events events)")
    val parser = UibcParser()
    val bad = listOf(json(0, List(11) { Triple(it, 1, 1) }), "{\"type\":1,\"action\":0,\"count\":1,\"x0\":5}", "{\"type\":1,\"action\":0,\"count\":0}",
        "{\"type\":1,\"count\":1,\"x0\":1,\"y0\":1}", "{\"type\":2,\"action\":0}", "{\"type\":1,\"action\":0,\"count\":1,\"x0\":99999999999,\"y0\":1}")
    for (b in bad) check(parser.feed(b).isEmpty()) { "accepted $b" }
    check(parser.feed(json(0, listOf(Triple(3, 10, 20)))) == listOf(UibcEvent.Touch(0, 1280, 720, listOf(UibcEvent.Pointer(3, 10, 20)))))
    println("QA-21 CarLink: ${bad.size}/${bad.size} malformed touch/key objects (11 pointers, missing coordinates, zero count, no action, overflow) dropped; parser recovers on the next object")
}

fun main(args: Array<String>) {
    geometry(args.firstOrNull()?.toInt() ?: 10_000)
    multiTouch()
    println("QA-20/21 LIMITATION: geometry and parsing only; Android MotionEvent delivery, host crop/rotation and receiver touch hardware not covered")
    println("QA-20/21 PASS")
}
