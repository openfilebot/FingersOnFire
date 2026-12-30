package fingersonfire.test

import java.util.Random
import kotlin.math.abs
import fingersonfire.audio.GuitarSynth
import fingersonfire.chart.*
import fingersonfire.explore.*

private const val RATE = 48_000
private val INFO = PartInfo("t", "Test", false, List(6) { 0 }, 0, "", null)
private fun part(s: List<Strike>, bars: Int) = Part(INFO, bars * 2.0, s, emptyList(), emptyList(), List(bars * 4 + 1) { Beat(it * 0.5, if (it % 4 == 0) it / 4 else -1) }, emptyList(), emptyList(), emptyList())

/** A strike of given pitches on the lowest strings that have them. */
private fun strike(t: Double, pitches: List<Int>): Strike { val spots = Fretting(Part.GUITAR).place(listOf(t to pitches)).single() ?: throw AssertionError("cannot play $pitches"); return Strike(t, spots.map { Note(it.string, it.fret) }) }

val exploreTest = suite("explore") {
    case("key and chords are found in every key, major and minor") {
        var keys = 0; var chords = 0; var asked = 0
        for (root in 0..11) for (minor in listOf(false, true)) {
            // I V vi IV, or i VI III VII: strummed twice a bar, with a melody of chord and scale notes over it.
            val steps = if (minor) listOf(0 to 3, 8 to 4, 3 to 4, 10 to 4) else listOf(0 to 4, 7 to 4, 9 to 3, 5 to 4)
            val r = Random(root * 2L + if (minor) 1 else 0); val key = Key(root, minor); val scale = key.scale.toList()
            val strums = (0 until 8).flatMap { b -> val (d, third) = steps[b % 4]; val low = 45 + (root + d - 9).mod(12); listOf(0.0, 1.0).map { strike(b * 2.0 + it, listOf(low, low + third, low + 7)) } }
            val tune = (0 until 64).map { k -> val b = k / 8; val (d, third) = steps[b % 4]; val c = listOf(root + d, root + d + third, root + d + 7); val pc = if (k % 2 == 0) c[r.nextInt(3)] % 12 else scale[r.nextInt(7)]; strike(k * 0.25, listOf(64 + (pc - 4).mod(12))) }
            val h = Harmony(listOf(part(strums, 8), part(tune, 8))); if (h.key == key) keys++
            for (b in 0 until 8) { val (d, third) = steps[b % 4]; val want = Chord((root + d) % 12, if (third == 4) Chord.Kind.MAJOR else Chord.Kind.MINOR); asked++; val got = h.chordAt(b * 2.0 + 0.5); if (got != null && got.root == want.root && want.notes.all { it in got.notes }) chords++ }
        }
        println("        keys right $keys of 24, chords right $chords of $asked"); same(true, keys >= 22, "$keys keys"); same(true, chords >= 0.95 * asked, "$chords chords")
    }
    case("what fits now follows the chord, not only the key") {
        val h = Harmony(listOf(part(listOf(strike(0.0, listOf(48, 52, 55)), strike(1.0, listOf(48, 52, 55)), strike(2.0, listOf(55, 59, 62)), strike(3.0, listOf(55, 59, 62)), strike(4.0, listOf(48, 52, 55)), strike(5.0, listOf(53, 57, 60))), 3)))
        same("C major", h.key!!.name); same("C", h.chordAt(0.5)!!.name); same("G", h.chordAt(2.5)!!.name)
        same(Fit.CHORD, h.fit(52, 0.5)); same(Fit.SCALE, h.fit(52, 2.5)); same(Fit.ROOT, h.fit(43, 2.5)); same(Fit.TENSION, h.fit(49, 0.5)); same(2.0 to "G", h.nextChord(0.5)!!.let { it.first to it.second.name })
    }
    case("the sample song: a key, a chord for every bar") {
        val s = Feedpak.open(sample ?: return@case println("        (sample song not found: skipped)")); val h = Harmony(s.parts.map { s.load(it) })
        println("        key ${h.key!!.name}; chords from bar 1: " + (0..15).map { h.chordAt(11.7 + it * 1.64)?.name ?: "-" }.joinToString(" "))
    }
    case("a phrase finds a hand position without needless moves, and other places for it") {
        val phrase = listOf(57, 60, 62, 64, 67, 64, 62, 60).mapIndexed { i, p -> i * 0.25 to listOf(p) }; val f = Fretting(Part.GUITAR)
        fun reach(w: List<List<Spot>?>) = w.map { it!!.single().fret }.filter { it > 0 }.let { it.max() - it.min() }
        for (near in listOf(null, 5, 12)) { val w = f.place(phrase, near); same(phrase.map { it.second[0] }, w.map { Part.GUITAR[it!!.single().string] + it.single().fret }); same(true, reach(w) <= 4, "stretch near $near: ${reach(w)}") }
        same(true, f.place(phrase, 12).all { it!!.single().fret >= 9 }); same(null, f.place(listOf(0.0 to listOf(20))).single()); same(6, f.place(listOf(0.0 to listOf(40, 47, 52, 56, 59, 64))).single()!!.size)
    }
    fun played(p: Part, seed: Long, body: (Capture, List<Pair<Double, Set<Int>>>) -> Unit) {
        val who = SimPlayer(seed, spreadMs = 8.0); val g = GuitarSynth(RATE, seed); val x = g.cable(g.render(who.plucks(p, 0.0, p.length, 1.0, 0.5), p.length + 2), 0.35f)
        val c = Capture(RATE, INFO); val b = FloatArray(480); var i = 0; while (i + 480 <= x.size) { x.copyInto(b, 0, i, i + 480); c.input(b, 480); i += 480 }
        body(c, p.strikes.map { s -> s.time + 0.5 to s.notes.map { n -> p.pitch(n) }.toSet() })
    }
    case("what did I just play: single notes come back, playable, on a pulse") {
        val r = Random(3); val scale = listOf(45, 48, 50, 52, 55, 57, 60, 62, 64, 67, 69, 72); var at = 5
        val p = part(List(72) { k -> at = (at + listOf(-2, -1, 1, 2)[r.nextInt(4)]).coerceIn(0, scale.size - 1); strike(k * 0.25, listOf(scale[at])) }, 9)
        played(p, 1) { c, want ->
            val right = want.count { (t, w) -> c.last.any { abs(it.at - t) < 0.05 && it.pitches.toSet() == w } }; val back = c.asPart()!!
            println("        single notes: $right of ${want.size} right, ${c.last.size} heard"); same(true, right >= 0.92 * want.size)
            same(c.last.map { it.pitches }, back.strikes.map { s -> s.notes.map { back.pitch(it) }.sorted() }, "the highway plays the same pitches")
            near(0.5, back.beats.zipWithNext { a, b -> b.time - a.time }.first().let { b -> listOf(b, b * 2, b / 2).minByOrNull { abs(it - 0.5) }!! }, 0.01, "pulse")
        }
    }
    case("what did I just play: chords") {
        val shapes = listOf(listOf(40, 47, 52, 56, 59, 64), listOf(48, 52, 55, 60, 64), listOf(43, 47, 50, 55, 59, 67), listOf(45, 52, 57, 60, 64), listOf(45, 52, 57), listOf(50, 57, 62, 66), listOf(47, 54, 59))
        val r = Random(4); val p = part(List(60) { k -> strike(k * 0.6, shapes[r.nextInt(shapes.size)]) }, 19)
        played(p, 2) { c, want -> var hit = 0; var of = 0; var wrong = 0; var said = 0; var bass = 0; var chord = 0
            for ((t, w) in want) { val got = c.last.minByOrNull { abs(it.at - t) }?.takeIf { abs(it.at - t) < 0.08 }?.pitches?.toSet() ?: emptySet(); hit += (got intersect w).size; of += w.size; wrong += (got - w).size; said += got.size; if (got.minOrNull() == w.min()) bass++; if (got.map { it % 12 }.toSet() == w.map { it % 12 }.toSet()) chord++ }
            println("        chords: %d%% of notes heard, %d%% of those said are right, lowest note right in %d of %d, chord right in %d".format(hit * 100 / of, (said - wrong) * 100 / said, bass, want.size, chord)); same(true, said - wrong >= 0.9 * said); same(true, chord >= 0.7 * want.size) }
    }
    case("half a minute is kept, and the last phrase can be had alone") {
        val c = Capture(RATE, INFO); val p = part((0 until 40).map { strike(it * 1.0, listOf(57)) } + (0 until 5).map { strike(43 + it * 0.3, listOf(60 + it)) }, 24)
        played(p, 5) { d, _ -> same(true, d.last.first().at > 14.0, "oldest kept ${d.last.first().at}"); same(5, d.asPart(phraseOnly = true)!!.strikes.size) }; same(null, c.asPart())
    }
    case("a riff is found in another key and place") {
        val riff = listOf(45, 48, 50, 45, 48, 51, 50, 45); fun song(up: Int, at: Int) = part((0 until 40).map { k -> strike(k * 0.25, listOf(if (k in at until at + 8) riff[k - at] + up else 45 + (k * 7) % 11)) }, 5)
        val a = song(0, 0); val m = RiffSearch.find(a, 0, 8, listOf(song(5, 16), song(-3, 24))); same(listOf(4.0, 6.0), m.filter { it.likeness == 1.0 }.map { it.from }.sorted())
    }
}

fun exploreTool() {
    val strums = (0 until 8).flatMap { b -> val (d, third) = listOf(0 to 4, 7 to 4, 9 to 3, 5 to 4)[b % 4]; val low = 45 + d % 12; listOf(0.0, 1.0).map { strike(b * 2.0 + it, listOf(low, low + third, low + 7)) } }
    val p = part(strums, 8); println("strums: " + p.strikes.take(8).joinToString { s -> "%.1f:".format(s.time) + s.notes.map { p.pitch(it) } }); val h = Harmony(listOf(p)); println("key ${h.key?.name}, chords " + (0 until 8).map { h.chordAt(it * 2.0 + .5)?.name })
    val f = Fretting(Part.GUITAR); println("near 12: " + f.place(listOf(57, 60, 62, 64, 67, 64, 62, 60).mapIndexed { i, x -> i * 0.25 to listOf(x) }, 12))
    val scale = listOf(45, 48, 50, 52, 55, 57, 60, 62, 64, 67, 69, 72); val q = part(List(24) { k -> strike(k * 0.25, listOf(scale[k % 12])) }, 3); val who = SimPlayer(1, spreadMs = 8.0); val g = GuitarSynth(RATE, 1)
    val x = g.cable(g.render(who.plucks(q, 0.0, q.length, 1.0, 0.5), q.length + 2), 0.35f); val c = Capture(RATE, INFO); val b = FloatArray(480); var i = 0; while (i + 480 <= x.size) { x.copyInto(b, 0, i, i + 480); c.input(b, 480); i += 480 }
    println("played " + q.strikes.take(14).map { s -> s.notes.map { n -> q.pitch(n) } }); println("heard  " + c.last.take(14).map { "%.2f".format(it.at) + it.pitches })
}
