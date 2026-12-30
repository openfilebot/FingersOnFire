package fingersonfire.test

import java.util.Random
import kotlin.math.*
import fingersonfire.audio.*
import fingersonfire.chart.*
import fingersonfire.listen.*
import fingersonfire.rules.*

/** A simulated guitarist: plays a part on the synthetic guitar with human timing, and can be given faults. */
class SimPlayer(
    val seed: Long, val spreadMs: Double = 18.0, val lateMs: Double = 0.0, val cents: Double = 0.0,
    /** Changes what is played for a strike; an empty list leaves it out. */
    val fault: SimPlayer.(Int, Strike) -> List<Note> = { _, s -> s.notes },
    /** Extra lateness for a strike, in ms of real time. */
    val drift: SimPlayer.(Int, Strike) -> Double = { _, _ -> 0.0 },
) {
    val r = Random(seed)

    fun plucks(part: Part, from: Double, to: Double, speed: Double, lead: Double): List<Pluck> {
        val out = ArrayList<Pluck>(); val strikes = part.strikes
        strikes.forEachIndexed { k, s ->
            if (s.time < from || s.time >= to) return@forEachIndexed
            val at = lead + (s.time - from) / speed + (lateMs + drift(k, s) + r.nextGaussian() * spreadMs) / 1000
            val next = strikes.getOrNull(k + 1)?.time ?: (s.time + 1); val loud = 0.55f + 0.45f * r.nextFloat()
            val notes = fault(k, s).filter { !it.has(Tech.IGNORE) }
            notes.forEachIndexed { i, n ->
                val held = max(n.sustain, min(0.9, next - s.time + 0.05)) / speed; val slide = if (n.slideTo >= 0) n.slideTo else n.slideOff
                out += Pluck(max(0.0, at + i * 0.005), n.string, part.pitch(n) + cents / 100, held, loud * if (notes.size > 2) 0.6f else 1f, n.has(Tech.PALM_MUTE), n.has(Tech.MUTE), n.has(Tech.HAMMER or Tech.PULL)) { t ->
                    (if (n.bend > 0) n.bend * min(1.0, t / 0.12) else 0.0) + (if (slide >= 0 && n.sustain > 0) (slide - n.fret) * ((t * speed / n.sustain - 0.6) / 0.4).coerceIn(0.0, 1.0) else 0.0) +
                        (if (n.has(Tech.VIBRATO)) 0.3 * sin(2 * PI * 5.5 * t) else 0.0)
                }
            }
        }
        return out
    }

    /** Plays, and is judged through the whole listening chain in blocks of [block] frames. */
    fun play(part: Part, from: Double = 0.0, to: Double = part.length, speed: Double = 1.0, block: Int = 192, plugged: Boolean = true, offsetMs: Double = 0.0): Played {
        val rate = 48_000; val lead = 1.0; val seconds = (to - from) / speed + lead + 1.5; val g = GuitarSynth(rate, seed)
        val x = g.cable(if (plugged) g.render(plucks(part, from, to, speed, lead), seconds) else FloatArray((seconds * rate).toInt()), 0.35f)
        val time = object : SongTime { override fun at(frame: Long) = from + (frame / rate.toDouble() - lead - offsetMs / 1000) * speed; override fun speed(frame: Long) = speed }
        val tape = Tape(rate, 6.0); val out = ArrayList<Result>(); val judge = Judge(part, from, to, time, tape, NoteChecker(rate, part.info.bass)) { out += it }
        val finder = PluckFinder(rate, part.info.bass, judge); val b = FloatArray(block); var i = 0
        judge.sounding(0)
        while (i + block <= x.size) { x.copyInto(b, 0, i, i + block); tape.write(b, block); finder.feed(b, block); i += block; judge.advance(tape.end) }
        return Played(out.sortedBy { it.strike }, judge.strikes, judge.extras)
    }
}

class Played(val results: List<Result>, val of: Int, val extras: Int) {
    fun share(g: (Result) -> Boolean) = results.count(g) * 100.0 / max(1, of)
    val hits get() = share { it.hit }
    val offs get() = results.mapNotNull { it.offMs }
    override fun toString() = "%5.1f %% hit (%d blazing, %d great, %d good, %d loose), %d missed, %d wrong, %d unheard, %d extra; timing %+.1f ms".format(hits,
        *listOf(Grade.BLAZING, Grade.GREAT, Grade.GOOD, Grade.LOOSE, Grade.MISSED, Grade.WRONG, Grade.UNHEARD).map { g -> results.count { it.grade == g } }.toTypedArray(), extras, if (offs.isEmpty()) 0.0 else offs.average())
}

val judgeTest = suite("judge") {
    val song = sample?.let { Feedpak.open(it) }
    fun part(id: String) = song?.let { s -> s.load(s.parts.first { it.id == id }) }
    fun sampled(name: String, id: String, body: (Part) -> Unit) = case(name) { body(part(id) ?: return@case println("        (sample song not found: skipped)")) }
    fun report(what: String, p: Played) = println("        %-34s %s".format(what, p))

    for ((id, least) in listOf("lead" to 90.0, "bass" to 90.0)) for (speed in listOf(1.0, 0.5)) sampled("the sample's $id, played well at ${(speed * 100).toInt()} %", id) { p ->
        val v = SimPlayer(1).play(p, speed = speed); report("$id at ${(speed * 100).toInt()} %, played well", v)
        same(p.strikes.size, v.results.size, "every strike judged once"); same(true, v.hits >= least, "${v.hits} % hit"); near(0.0, v.offs.average(), 8.0, "mean timing, ms")
    }
    sampled("played late, the judge says how late", "lead") { p ->
        val v = SimPlayer(2, lateMs = 60.0).play(p); report("lead, 60 ms late", v); near(60.0, v.offs.average(), 10.0)
        val w = SimPlayer(2, lateMs = 60.0).play(p, offsetMs = 60.0); report("the same, offset corrected", w); near(0.0, w.offs.average(), 10.0)
    }
    sampled("everything a fret too high is not credited, and says so", "lead") { p ->
        val v = SimPlayer(3, fault = { _, s -> s.notes.map { it.copy(fret = it.fret + 1, slideTo = -1, slideOff = -1) } }).play(p); report("lead, one fret too high", v); same(true, v.hits <= 10, "${v.hits} % hit")
        val told = v.results.filter { it.grade == Grade.WRONG && it.instead != null }
        same(true, told.size > 20, "named ${told.size}"); same(true, told.count { it.instead == p.pitch(p.strikes[it.strike].notes[0]) + 1 } >= 0.9 * told.size, "named right")
    }
    sampled("notes left out are missed, and only those", "lead") { p ->
        val v = SimPlayer(4, fault = { k, s -> if (k % 5 == 2) emptyList() else s.notes }).play(p); report("lead, every fifth strike left out", v)
        val out = v.results.filter { it.strike % 5 == 2 }; println("        credited though left out: ${out.count { it.hit }} of ${out.size}"); same(true, out.count { it.hit } <= 0.15 * out.size)
    }
    sampled("nothing plugged in: unheard, never missed", "lead") { p ->
        val v = SimPlayer(5).play(p, plugged = false); report("lead, cable pulled out", v); same(0, v.results.count { it.hit || it.grade == Grade.WRONG }); same(true, v.results.count { it.grade == Grade.MISSED } <= 3)
    }
    sampled("the result does not depend on how sound arrives (the M4 gate)", "lead") { p ->
        val all = listOf(48, 192, 480, 1600, 4096).map { b -> SimPlayer(6).play(p, block = b).results.map { listOf(it.strike, it.grade, it.offMs?.let { o -> round(o * 1000) }, it.instead) } }
        for (k in 1 until all.size) same(all[0], all[k], "block size $k")
    }
}
