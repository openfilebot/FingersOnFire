package fingersonfire.test

import kotlin.math.*
import fingersonfire.audio.*
import fingersonfire.chart.*
import fingersonfire.practice.*
import fingersonfire.rules.*
import fingersonfire.time.SongClock

private const val RATE = 48_000

/** A room with the game and a simulated guitarist in it: what the game plays is heard, and what is played comes back in. */
private class Room(val part: Part, val guitarist: SimPlayer) {
    val clock = SongClock(RATE); val player = Player(Mix(listOf(Pcm(RATE, ShortArray(((part.length + 4) * RATE).toInt() * 2)))), part.beats, clock)
    val session = Session(part, player, clock, RATE); val log = ArrayList<Session.Event>()
    private val out = FloatArray(2 * BLOCK); private val sound = HashMap<Int, FloatArray>(); private val synth = GuitarSynth(RATE, 5); var frame = 0L
    private val hands = SimPlayer(guitarist.seed, guitarist.spreadMs, guitarist.lateMs, guitarist.cents)
    private val pending = ArrayList<Pair<Long, FloatArray>>(); private var last = -9.0

    /** Every strike the guitarist hears coming is played, once each time the song passes it. */
    fun run(seconds: Double, until: () -> Boolean = { false }) {
        var left = (seconds * RATE / BLOCK).toInt()
        while (left-- > 0 && !until()) {
            player.render(out, BLOCK)
            val a = clock.at(frame.toDouble()); val b = clock.at((frame + BLOCK).toDouble())
            if (b > a) part.strikes.forEachIndexed { k, s -> if (s.time > a && s.time <= b || (a < last - 0.5 && s.time <= b && s.time >= b - (b - a))) play(k, frame + ((s.time - a) / (b - a) * BLOCK).toLong(), (b - a) * RATE / BLOCK) }
            last = b
            val x = FloatArray(BLOCK); for ((at, w) in pending) for (i in 0 until BLOCK) { val j = (frame + i - at).toInt(); if (j in w.indices) x[i] += w[j] }
            pending.removeAll { (at, w) -> at + w.size < frame }
            session.input(synth.cable(x, 0.35f), BLOCK); frame += BLOCK; log += session.update()
        }
    }
    fun play(k: Int, at: Long, speed: Double) {
        val s = part.strikes[k]; val notes = guitarist.fault(guitarist, k, s); if (notes.isEmpty()) return
        // A string stops when it is played again: how long this one rings depends on the next strike.
        val next = part.strikes.getOrNull(k + 1)?.let { it.copy(time = it.time - s.time) } ?: s.copy(time = 2.0)
        val one = Part(part.info, 9.0, listOf(s.copy(time = 0.0, notes = notes), next), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        pending += at - RATE / 5 to synth.render(hands.plucks(one, 0.0, 0.001, speed, 0.2), 1.4)
    }
    val passes get() = log.filterIsInstance<Session.PassDone>()
    private companion object { const val BLOCK = 480 }
}

val sessionTest = suite("session") {
    val song = sample?.let { Feedpak.open(it) }
    fun room(who: SimPlayer) = song?.let { s -> Room(s.load(s.parts.first { it.id == "lead" }), who) }
    fun show(name: String, r: Room) = println("        $name: " + r.passes.joinToString(" ") { "%.0f%%@%.2f".format((it.pass.clean ?: 0.0) * 100, it.pass.speed) + when (it.next) { Climb.Next.FASTER -> "+"; Climb.Next.SLOWER -> "-"; Climb.Next.PROOF -> " proof:"; Climb.Next.DONE -> " done"; Climb.Next.SPLIT -> " split"; else -> "" } })

    case("a good player climbs from 85 % to full speed, proves it, and is done") {
        val r = room(SimPlayer(1, spreadMs = 15.0)) ?: return@case println("        (sample song not found: skipped)")
        r.session.practise(14.9, 21.5, 0.85); r.run(240.0) { r.passes.lastOrNull()?.next == Climb.Next.DONE }; show("good player", r)
        same(Climb.Next.DONE, r.passes.last().next); near(1.0, r.passes.last().pass.speed, 1e-9)
        val n = r.part.strikes.count { it.time >= 14.9 && it.time < 21.5 }; for (p in r.passes.filter { it.pass.from == 14.9 }) same((0 until n).map { it + r.part.strikes.indexOfFirst { s -> s.time >= 14.9 } }, p.pass.results.map { it.strike }, "strikes of a pass")
        same(true, r.passes.last().pass.from < 14.8 && r.passes.last().pass.to > 21.6, "the proof is wider than the loop")
        near(0.0, r.passes.flatMap { p -> p.pass.results.mapNotNull { it.offMs } }.average(), 6.0, "timing through every loop and speed, ms")
    }
    case("a player who leaves notes out is slowed down, not praised") {
        val r = room(SimPlayer(2, fault = { k, s -> if (k % 5 < 2) emptyList() else s.notes })) ?: return@case
        r.session.practise(14.9, 21.5, 0.9); r.run(60.0); show("two notes in five left out", r); same(true, r.passes.size >= 5); same(true, r.passes.all { it.pass.clean!! < 0.8 }); same(true, r.session.climb.speed < 0.85)
    }
    case("wait for me: the song stops at a note left out, and goes on when it is played") {
        var skip = true; val r = room(SimPlayer(3, spreadMs = 8.0, fault = { k, s -> if (k == 30 && skip) emptyList() else s.notes })) ?: return@case
        r.session.waiting = true; r.session.practise(14.9, 21.5, 1.0); r.run(20.0) { r.log.any { it is Session.Waits } }
        same(30, (r.log.first { it is Session.Waits } as Session.Waits).strike); r.run(3.0); same(1, r.log.count { it is Session.Waits }, "it keeps waiting"); r.log.clear(); skip = false
        // The wrong note first, then the right one.
        val notes = { k: Int -> r.part.strikes[k].notes.map { r.part.pitch(it) } }
        val other = r.part.strikes.indices.first { (notes(it) intersect notes(30).toSet()).isEmpty() }
        r.play(other, r.frame + RATE / 2, 1.0); r.run(2.0); same(0, r.log.count { it is Session.Waits }, "a wrong note does not let it go on")
        r.play(30, r.frame + RATE / 2, 1.0); r.run(1.0); same(null, (r.log.single { it is Session.Waits } as Session.Waits).strike); val here = r.clock.at(r.frame.toDouble()); same(true, here > r.part.strikes[30].time, "the song goes on: strike 30 is at ${r.part.strikes[30].time}, the song at $here; last changes " + (r.clock.changes - 4 until r.clock.changes).map { r.clock.change(it) } + " at frame ${r.frame}")
        r.run(1.5); same(true, r.log.filterIsInstance<Session.Struck>().count { it.result.strike > 30 && it.result.hit } >= 2, "and the next notes count")
    }
    case("pulled out: passes go by unheard, and the speed stays") {
        val r = room(SimPlayer(4, fault = { _, _ -> emptyList() })) ?: return@case
        r.session.practise(14.9, 21.5, 0.8); r.run(60.0); same(true, r.passes.size >= 3); same(0.8, r.session.climb.speed); same(true, r.passes.drop(1).all { it.pass.clean == null && it.advice == null })
    }
}
