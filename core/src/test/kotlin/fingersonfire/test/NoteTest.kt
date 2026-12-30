package fingersonfire.test

import java.util.Random
import kotlin.math.abs
import fingersonfire.audio.*
import fingersonfire.chart.Part
import fingersonfire.listen.*

private const val RATE = 48_000

/** Plays strikes half a second apart, some of them wrong, and asks the checker about each. */
class NoteBench(seed: Long, private val cents: Double = 0.0, private val hum: Double = -72.0, private val gap: Double = 0.5) {
    val r = Random(seed); private val plucks = ArrayList<Pluck>(); private val asks = ArrayList<Triple<Double, Expected, Int?>>(); private var t = 0.5
    fun strike(played: List<Pair<Int, Int>>, want: Expected, truth: Int? = null) {
        val loud = 0.5f + 0.5f * r.nextFloat()
        played.forEachIndexed { i, (s, p) -> plucks += Pluck(t + i * 0.006, s, p + cents / 100, gap * 1.6, loud * if (played.size > 1) 0.6f else 1f) }
        asks += Triple(t, want, truth); t += gap
    }
    fun run(low: Boolean = false): List<Pair<Heard, Int?>> {
        val g = GuitarSynth(RATE, 11); val x = g.cable(g.render(plucks, t + 1), humDb = hum); val tape = Tape(RATE, t + 3); tape.write(x, x.size); val c = NoteChecker(RATE, low)
        return asks.map { (at, want, truth) -> c.check(tape, (at * RATE).toLong(), want)!! to truth }
    }
}

private val SHAPES = listOf(listOf(0, 2, 2, 1, 0, 0), listOf(-1, 3, 2, 0, 1, 0), listOf(3, 2, 0, 0, 0, 3), listOf(-1, 0, 2, 2, 1, 0), listOf(-1, 0, 2, 2, 2, 0), listOf(-1, -1, 0, 2, 3, 2),
    listOf(1, 3, 3, 2, 1, 1), listOf(-1, 2, 4, 4, 3, 2), listOf(5, 7, 7, -1, -1, -1), listOf(-1, 3, 5, 5, -1, -1), listOf(0, 2, 2, -1, -1, -1), listOf(-1, -1, -1, 5, 5, -1), listOf(-1, -1, 7, 9, -1, -1))
private fun notes(shape: List<Int>, shift: Int = 0) = shape.mapIndexedNotNull { s, f -> if (f < 0) null else s to Part.GUITAR[s] + f + shift }
private fun pitches(shape: List<Int>) = notes(shape).map { it.second }.toIntArray()

private fun singles(seed: Long, cents: Double = 0.0, hum: Double = -72.0, gap: Double = 0.5, wrong: (Random, Int) -> Pair<Int, Int>) = NoteBench(seed, cents, hum, gap).run {
    repeat(300) { val s = r.nextInt(6); val f = 2 + r.nextInt(14); val p = Part.GUITAR[s] + f; val (ds, d) = wrong(r, s); strike(listOf(s + ds to p + d), Expected(intArrayOf(p)), p + d) }; run()
}

private fun bass(seed: Long, gap: Double = 0.4, wrong: (Random, Int) -> Int = { _, _ -> 0 }) = NoteBench(seed, gap = gap).run {
    repeat(300) { val s = r.nextInt(4); val p = Part.BASS[s] + r.nextInt(12); val d = wrong(r, p); strike(listOf(s to p + d), Expected(intArrayOf(p)), p + d) }; run(true)
}

val noteTest = suite("notes") {
    fun List<Pair<Heard, Int?>>.share() = count { it.first.ok } * 100.0 / size
    fun right(name: String, least: Double, run: () -> List<Pair<Heard, Int?>>) = case("right: $name") { val s = run().share(); println("        right: %-46s %5.1f %% accepted".format(name, s)); same(true, s >= least, "$s %") }
    fun wrong(name: String, most: Double, tell: Boolean, run: () -> List<Pair<Heard, Int?>>) = case("wrong: $name") {
        val v = run(); val s = v.share(); val told = v.filter { !it.first.ok }.let { w -> if (w.isEmpty()) 0.0 else w.count { it.first.instead == it.second } * 100.0 / w.size }
        println("        wrong: %-46s %5.1f %% accepted".format(name, s) + if (tell) ", what was played named %.1f %%".format(told) else "")
        same(true, s <= most, "$s %"); if (tell) same(true, told >= 90, "named $told %")
    }
    val as_ = { _: Random, _: Int -> 0 to 0 }
    right("single notes", 97.0) { singles(1, wrong = as_) }
    right("single notes, 20 cents sharp", 95.0) { singles(2, 20.0, wrong = as_) }
    right("single notes, 20 cents flat, loud hum", 95.0) { singles(3, -20.0, -55.0, wrong = as_) }
    right("single notes, eight a second", 95.0) { singles(4, gap = 0.125, wrong = as_) }
    wrong("one fret off", 5.0, true) { singles(5) { r, _ -> 0 to if (r.nextBoolean()) 1 else -1 } }
    wrong("two frets off", 5.0, true) { singles(6) { r, _ -> 0 to if (r.nextBoolean()) 2 else -2 } }
    wrong("the next string, same fret", 10.0, true) { singles(7) { _, s -> if (s < 5) 1 to (Part.GUITAR[s + 1] - Part.GUITAR[s]) else -1 to (Part.GUITAR[4] - Part.GUITAR[5]) } }
    wrong("an octave off", 10.0, true) { singles(8) { r, _ -> 0 to if (r.nextBoolean()) 12 else -12 } }

    right("bass", 95.0) { bass(21) }
    right("bass, sixteenths at 105", 90.0) { bass(22, 60 / 105.0 / 4) }
    wrong("bass, one fret off", 5.0, true) { bass(23) { r, _ -> if (r.nextBoolean()) 1 else -1 } }
    wrong("bass, two frets off", 5.0, true) { bass(24) { r, _ -> if (r.nextBoolean()) 2 else -2 } }
    wrong("bass, the next string, same fret", 10.0, true) { bass(25) { _, p -> if (p < 40) 5 else -5 } }
    wrong("bass, an octave off", 10.0, true) { bass(26) { _, p -> if (p < 40) 12 else -12 } }

    fun chords(seed: Long, cents: Double = 0.0, play: NoteBench.(List<Int>) -> List<Pair<Int, Int>>) = NoteBench(seed, cents).run {
        var last = -1; repeat(260) { var k = r.nextInt(SHAPES.size); if (k == last) k = (k + 1) % SHAPES.size; last = k; strike(play(SHAPES[k]), Expected(pitches(SHAPES[k]))) }; run()
    }
    right("chords", 95.0) { chords(1) { notes(it) } }
    right("chords, strummed upwards, 15 cents flat", 95.0) { chords(2, -15.0) { notes(it).reversed() } }
    right("chords, one string of four or more missed", 90.0) { chords(3) { c -> notes(c).let { n -> if (n.size < 4) n else n - n[r.nextInt(n.size)] } } }
    right("the same chord struck again", 95.0) { NoteBench(4, gap = 0.25).run { repeat(200) { k -> val c = SHAPES[(k / 8) % SHAPES.size]; strike(notes(c), Expected(pitches(c), if (k % 8 > 0) pitches(c).toSet() else emptySet())) }; run() } }
    wrong("chord shape one fret off", 10.0, false) { chords(5) { notes(it, if (r.nextBoolean()) 1 else -1) } }
    wrong("another chord", 12.0, false) { chords(6) { c -> var o = c; while (pitches(o).toSet().intersect(pitches(c).toSet()).size > 1) o = SHAPES[r.nextInt(SHAPES.size)]; notes(o) } }
    wrong("one string of a chord alone", 12.0, false) { chords(7) { c -> notes(c).let { n -> listOf(n[r.nextInt(n.size)]) } } }
    case("bends are heard on their way up, and nothing is heard in silence") {
        val c = NoteChecker(RATE); val g = GuitarSynth(RATE, 3); val tape = Tape(RATE, 5.0)
        val x = g.cable(g.render(listOf(Pluck(1.0, 3, 62.0, 1.5) { t -> (t / 0.15).coerceAtMost(1.0) * 2 }), 4.0)); tape.write(x, x.size)
        same(true, c.check(tape, RATE.toLong(), Expected(intArrayOf(62), bends = intArrayOf(2)))!!.ok); same(false, c.check(tape, 3L * RATE, Expected(intArrayOf(62)))!!.ok)
        same(null, c.check(tape, 4L * RATE, Expected(intArrayOf(62))), "sound that is not in yet")
    }
}

/** note: for wrong notes that are not named right, what is said instead. */
fun noteTool() {
    val v = singles(5) { r, _ -> 0 to if (r.nextBoolean()) 1 else -1 } + singles(6) { r, _ -> 0 to if (r.nextBoolean()) 2 else -2 } + singles(8) { r, _ -> 0 to if (r.nextBoolean()) 12 else -12 }
    val bad = v.filter { !it.first.ok && it.first.instead != it.second }
    println("${v.size} wrong notes, ${bad.size} not named right; nothing said for ${bad.count { it.first.instead == null }}")
    println("named, but off by (half steps): " + bad.filter { it.first.instead != null }.groupingBy { it.first.instead!! - it.second!! }.eachCount().toSortedMap())
    println("pitches with nothing said: " + bad.filter { it.first.instead == null }.groupingBy { it.second!! / 5 * 5 }.eachCount().toSortedMap())
    println("pitches named wrong: " + bad.filter { it.first.instead != null }.groupingBy { it.second!! / 5 * 5 }.eachCount().toSortedMap())
    println("all pitches: " + v.groupingBy { it.second!! / 5 * 5 }.eachCount().toSortedMap())
}
