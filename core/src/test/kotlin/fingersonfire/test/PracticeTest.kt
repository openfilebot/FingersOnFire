package fingersonfire.test

import java.util.Random
import kotlin.math.*
import fingersonfire.chart.*
import fingersonfire.practice.*
import fingersonfire.rules.*

private val INFO = PartInfo("t", "Test", false, List(6) { 0 }, 0, "", null)

/** Bars of eight strikes at 120. Each bar is a list of eight strikes' notes; an empty one is a rest. */
private fun part(bars: List<List<List<Note>>>): Part {
    val s = bars.flatMapIndexed { b, bar -> bar.mapIndexedNotNull { i, n -> if (n.isEmpty()) null else Strike(b * 2.0 + i * 0.25, n) } }
    return Part(INFO, bars.size * 2.0, s, emptyList(), emptyList(), List(bars.size * 4 + 1) { Beat(it * 0.5, if (it % 4 == 0) it / 4 else -1) }, emptyList(), emptyList(), emptyList())
}

private fun riff(seed: Int) = Random(seed * 31L).let { r -> val pos = 2 + r.nextInt(8); List(8) { listOf(Note(r.nextInt(6), pos + r.nextInt(4))) } }

/** A riff with a bit of everything: hand moves, chords, bends, slides. */
private fun mixed(r: Random): Part {
    var pos = 5
    return part(List(4) { List(8) { i ->
        if (i == 4 && r.nextInt(3) > 0) pos = if (pos > 8) 2 + r.nextInt(3) else 10 + r.nextInt(3)
        when (r.nextInt(8)) {
            0 -> listOf(Note(1, pos), Note(2, pos + 2), Note(3, pos + 2)); 1 -> listOf(Note(3, pos), Note(4, pos), Note(5, pos))
            2 -> listOf(Note(r.nextInt(3) + 2, pos + 2, 0.2, bend = 2.0)); 3 -> listOf(Note(r.nextInt(6), pos, 0.2, slideTo = pos + 2)); else -> listOf(Note(r.nextInt(6), pos + r.nextInt(4)))
        }
    } })
}

/** Plays by the rules of one weakness, without sound. Everyone also slips now and then. */
private class Learner(val part: Part, val weak: Cause?, val r: Random, val slip: Double = 0.05) {
    var skill = 0.0
    fun moved(k: Int) = k > 0 && part.strikes[k].time - part.strikes[k - 1].time < 1.5 && abs(part.strikes[k].notes.minOf { it.fret } - part.strikes[k - 1].notes.minOf { it.fret }) >= 4
    fun pass(from: Double, to: Double, speed: Double): Pass {
        val trouble = (0.75 * (speed / 0.7).coerceAtMost(1.3) * (1 - skill)).coerceIn(0.0, 0.95); val string = 3
        return Pass(from, to, speed, part.strikes.withIndex().filter { it.value.time >= from && it.value.time < to }.map { (k, s) ->
            val n = s.notes[0]; val through = (s.time - from) / (to - from); var off = r.nextGaussian() * 18; var instead: Int? = null; val struck = BooleanArray(s.notes.size) { true }
            if (weak == Cause.RUSHING) off -= through * 110 * (1 - skill); if (weak == Cause.DRAGGING) off += through * 110 * (1 - skill)
            var bad = r.nextDouble() < slip; if (bad && s.notes.size == 1 && r.nextInt(3) == 0) instead = part.pitch(n) + if (r.nextBoolean()) 1 else -1
            if (r.nextDouble() < trouble) when (weak) {
                Cause.AFTER_MOVE -> if (moved(k)) bad = true
                Cause.WRONG_FRET -> if (s.notes.size == 1 && r.nextInt(2) == 0) { bad = true; instead = part.pitch(n) + listOf(-2, -1, 1, 2)[r.nextInt(4)] }
                Cause.WRONG_STRING -> if (s.notes.size == 1 && r.nextInt(2) == 0) { bad = true; val o = if (n.string == 5) 4 else n.string + 1; instead = part.pitch(n.copy(string = o, tech = 0)) }
                Cause.WEAK_STRING -> s.notes.indexOfFirst { it.string == string }.let { if (it >= 0 && s.notes.size > 1) { struck[it] = false; if (r.nextInt(4) == 0) bad = true } }
                Cause.TECHNIQUE -> if (n.bend > 0) bad = true
                Cause.TOO_FAST -> if (r.nextDouble() < ((speed - 0.6) * 1.6).coerceAtLeast(0.0)) bad = true
                else -> {}
            }
            val g = if (!bad) Windows.GUITAR.grade(off) else if (instead != null) Grade.WRONG else Grade.MISSED
            Result(k, g, if (bad) null else off, struck.takeIf { it.size > 1 }, instead)
        })
    }
}

val practiceTest = suite("practice") {
    case("the part map: a riff that returns is one piece, whatever lies between") {
        val (a, b, c) = Triple(riff(1), riff(2), riff(3)); val rest = List(8) { emptyList<Note>() }
        val m = PartMap(part(listOf(a, b, a, b, rest, c, c, a, b, riff(9))))
        same(listOf("Part A", "Part A", "Part B", "Part B", "Part A", "Part C"), m.order.map { it.first.name }); same(listOf(0.0, 4.0, 14.0), m.pieces[0].places.map { it.from }); same(16, m.pieces[0].places[0].strikes)
    }
    case("same rhythm on other frets is another piece; one changed note is not") {
        val a = riff(4); val up = a.map { s -> s.map { it.copy(fret = it.fret + 5) } }; val near = a.mapIndexed { i, s -> if (i == 6) listOf(Note(0, 0)) else s }
        same(listOf("Part A", "Part B", "Part A"), PartMap(part(listOf(a, up, near))).order.map { it.first.name })
    }
    case("the sample song: every strike in exactly one piece, and repeats found") {
        val song = Feedpak.open(sample ?: return@case println("        (sample song not found: skipped)"))
        for (id in listOf("lead", "bass")) { val p = song.load(song.parts.first { it.id == id }); val m = PartMap(p)
            println("        $id: " + m.order.joinToString(" ") { it.first.name.removePrefix("Part ") } + "; " + m.pieces.joinToString { "${it.name} x${it.places.size}" })
            same(p.strikes.indices.toList(), m.order.flatMap { it.second.firstStrike until it.second.endStrike }, "$id strikes covered"); same(true, m.pieces.any { it.places.size > 1 }, "$id repeats") }
    }
    case("the cause is named right 90 % of the time, and seldom when there is none (the M4 gate)") {
        val r = Random(5); val each = 200; var right = 0; var named = 0; var total = 0
        for (cause in Cause.entries) {
            var ok = 0; var silent = 0; val wrong = HashMap<Cause, Int>()
            repeat(each) {
                val p = mixed(r); val l = Learner(p, cause, r); val passes = ArrayList<Pass>()
                if (cause == Cause.TOO_FAST) repeat(2) { passes += l.pass(0.0, 8.0, 0.6) }
                repeat(4) { passes += l.pass(0.0, 8.0, if (cause == Cause.TOO_FAST) 1.0 else 0.7) }
                when (val c = Coach(p).advise(passes)?.cause) { cause -> ok++; null -> silent++; else -> wrong.merge(c, 1, Int::plus) }
            }
            println("        %-13s named right %3d, not named %3d, named wrong %s".format(cause, ok, silent, wrong)); right += ok; named += each - silent; total += each
        }
        var made = 0; repeat(400) { val p = mixed(r); val l = Learner(p, null, r, 0.12); if (Coach(p).advise(List(4) { l.pass(0.0, 8.0, 0.8) })?.cause != null) made++ }
        println("        when a cause is named it is right %.1f %%; named for %.1f %% of the weak, %.1f %% of the merely careless".format(right * 100.0 / named, named * 100.0 / total, made / 4.0))
        same(true, right >= 0.9 * named, "right $right of $named"); same(true, right >= 0.8 * total, "found $right of $total"); same(true, made <= 40, "made up $made of 400")
    }
    case("every learner reaches full speed and proves it (the M4 gate)") {
        val r = Random(6); val counts = ArrayList<Int>()
        for (cause in Cause.entries) repeat(40) {
            val p = mixed(r); val l = Learner(p, cause, r, 0.03); val c = Climb(0.7); var n = 0; var from = 0.0; var to = 8.0
            while (n < 400) { n++; val pass = l.pass(from, to, c.speed); l.skill = (l.skill + 0.035).coerceAtMost(0.98)
                when (c.after(pass.clean)) { Climb.Next.DONE -> break; Climb.Next.SPLIT -> if (to - from > 3) to = (from + to) / 2; else -> {} } }
            same(true, n < 400, "$cause never got there"); counts += n
        }
        println("        passes to learn a piece: %d (middle), %d (most)".format(counts.sorted()[counts.size / 2], counts.max()))
    }
    case("the climb: up on two clean passes, down on a rough one, split when stuck, and silence changes nothing") {
        val c = Climb(0.9); same(Climb.Next.AGAIN, c.after(0.95)); same(Climb.Next.AGAIN, c.after(null)); same(Climb.Next.FASTER, c.after(1.0)); near(0.95, c.speed, 1e-9)
        same(Climb.Next.SLOWER, c.after(0.5)); near(0.9, c.speed, 1e-9); repeat(4) { same(Climb.Next.AGAIN, c.after(0.8)) }; same(Climb.Next.SPLIT, c.after(0.8))
        repeat(4) { c.after(1.0) }; near(1.0, c.speed, 1e-9); c.after(1.0); same(Climb.Next.PROOF, c.after(1.0)); same(true, c.proving); same(Climb.Next.AGAIN, c.after(0.6)); same(false, c.proving); same(Climb.Next.PROOF, c.after(1.0)); same(Climb.Next.DONE, c.after(0.95))
    }
    case("coming back: 1, 3, 7, 14, 30 days, and one step back after a failure") {
        var m = Memory(); same(false, m.learned); val days = ArrayList<Long>(); repeat(6) { m = m.after(true, 100); days += m.due - 100 }; same(listOf(1L, 3L, 7L, 14L, 30L, 30L), days); same(14L, m.after(false, 200).due - 200)
    }
}
