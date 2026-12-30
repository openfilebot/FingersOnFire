package fingersonfire.practice

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import fingersonfire.audio.Player
import fingersonfire.chart.Part
import fingersonfire.listen.Expected
import fingersonfire.listen.NoteChecker
import fingersonfire.listen.PluckFinder
import fingersonfire.listen.PluckListener
import fingersonfire.listen.Tape
import fingersonfire.rules.Judge
import fingersonfire.rules.Result
import fingersonfire.rules.SongTime
import fingersonfire.time.SongClock

/**
 * Practising a stretch of a song: it goes round with a lead-in, every pass is judged, and between passes the
 * climb chooses the speed and the coach looks for a cause. Or, with [waiting] on, the song stops at the first
 * note that is missed and goes on when it is played.
 *
 * [heardAt] turns an input frame into the output frame that was heard when it was played, with every delay
 * taken off. Everything here belongs to the game's thread; only [Player] and [SongClock] touch others.
 */
class Session(
    private val part: Part,
    private val player: Player,
    private val clock: SongClock,
    private val rate: Int,
    private val heardAt: (Long) -> Double = { it.toDouble() },
) : PluckListener {
    sealed interface Event
    class Struck(val result: Result) : Event
    /** [startFrame] is the output frame at which the pass began, with its lead-in at song time [startAt]. */
    class PassDone(val pass: Pass, val next: Climb.Next, val advice: Advice?, val startFrame: Double, val startAt: Double, val steady: Boolean) : Event

    /** The song has stopped at a strike and waits for it; null when it goes on. */
    class Waits(val strike: Int?) : Event

    private inner class Round(val from: Double, val to: Double, val startFrame: Double, val startAt: Double) : SongTime {
        var endFrame = Double.POSITIVE_INFINITY

        /** Played without a pause or a change of speed. */
        var steady = true
        val results = ArrayList<Result>()
        val judge = Judge(part, from, to, this, tape, checker) { results += it; events.addLast(Struck(it)); if (waiting && !it.hit) stopAt(it.strike) }
        var speed = player.let { climb.speed }

        // Before its beginning and past its end a pass goes on in thought: what was heard there belongs to its
        // neighbours, and a late last note is still this pass's.
        override fun at(frame: Long): Double {
            val f = heard(frame)
            return when {
                f < startFrame -> clock.at(startFrame) - (startFrame - f) / rate * speed
                f < endFrame -> clock.at(f)
                else -> clock.at(endFrame - 1) + (f - endFrame + 1) / rate * speed
            }
        }
        override fun speed(frame: Long) = speed
    }

    private val tape = Tape(rate, 8.0)

    /**
     * Set for playing by keys alone: gives the output frame that is heard now. The song then goes by that instead of
     * by what comes in from the guitar, which is not listened to and may not even be there.
     */
    var keys: (() -> Long)? = null
    /** By keys, a note that nobody strikes is missed: from the first key on, or from the start. */
    var strict = false
    private val end get() = keys?.invoke() ?: tape.end
    private fun heard(frame: Long) = if (keys != null) frame.toDouble() else heardAt(frame)
    private val checker = NoteChecker(rate, part.info.bass).also { it.tuning = part.info.cents }
    private val finder = PluckFinder(rate, part.info.bass, this)
    private val events = ArrayDeque<Event>()
    private val coach = Coach(part)
    private val history = ArrayList<Pass>()
    private var rounds = ArrayDeque<Round>()
    private var seen = 0
    private var held: Int? = null

    /** Asked to play, and the player has not answered yet. */
    private var starting = false
    private var heldFrom = 0L

    /** The stretch being practised, without its lead-in. */
    var from = 0.0
        private set
    var to = 0.0
        private set
    private var lead = 0.0
    private var once = false

    /** Stopped by the player, to go on from there. */
    var paused = false
        private set
    var climb = Climb()
        private set

    /** Stops at a missed note until it is played. Passes are then not scored. */
    var waiting = false

    /** Changes the speed after each pass. Off, it stays where the player puts it. */
    var climbing = true
    val passes: List<Pass> get() = history

    /** How loud a pluck must be, from calibration. */
    var threshold by finder::threshold

    /** Starts going round [a] to [b], in song seconds, at the climb's speed or [speed]. */
    fun practise(a: Double, b: Double, speed: Double = Climb.startFrom(history.filter { abs(it.from - a) < 0.1 && abs(it.to - b) < 0.1 }), at: Double = a, once: Boolean = false) {
        from = a
        to = max(b, a + Player.MIN_LOOP)
        this.once = once
        climb = Climb(speed)
        go(at)
    }

    /** Stops where it is. The pass is not lost: [resume] goes on with it. */
    fun pause() { if (!paused && held == null) { paused = true; rounds.lastOrNull()?.steady = false; player.stop() } }

    /** Goes on from [at], after a short run-up. */
    fun resume(at: Double) {
        if (!paused) return
        paused = false
        player.play(at, min(lead, max(0.0, at)))
    }

    /** Another speed from here on. The climb goes on from it. */
    fun speed(v: Double) {
        val proving = climb.proving
        climb = Climb(v)
        rounds.lastOrNull()?.steady = false
        if (proving) go() else player.speed(climb.speed)
    }

    private fun go(at: Double? = null) {
        rounds.clear()
        held = null
        paused = false
        // At least a beat and long enough to settle the pass before, whatever the speed.
        val beat = part.beats.zipWithNext { x, y -> y.time - x.time }.sorted().let { if (it.isEmpty()) 0.5 else it[it.size / 2] }
        lead = max(2 * beat, 1.1 * climb.speed)
        val (a0, b) = if (climb.proving) proof() else from to to
        val a = at ?: a0
        seen = clock.changes
        player.speed(climb.speed)
        if (once) player.endLoop() else player.loop(a0 - lead, b)
        player.play(a, lead)
        begin(a, b, Double.POSITIVE_INFINITY)
        starting = true
    }

    /** Two bars either side: what works alone often fails on the way in. */
    private fun proof(): Pair<Double, Double> {
        val bars = part.beats.filter { it.bar >= 0 }.map { it.time }
        val a = bars.lastOrNull { it < from - 0.05 }?.let { x -> bars.lastOrNull { it < x - 0.05 } ?: x } ?: from
        val b = bars.firstOrNull { it > to + 0.05 }?.let { x -> bars.firstOrNull { it > x + 0.05 } ?: x } ?: min(part.length, to + 2)
        return max(0.0, a) to b
    }

    private fun begin(a: Double, b: Double, startFrame: Double, startAt: Double = a) { rounds.addLast(Round(a, b, startFrame, startAt)) }

    fun stop() { player.stop(); rounds.clear(); held = null; paused = false }

    /** What came in from the guitar. */
    fun input(x: FloatArray, n: Int) {
        if (keys != null) return
        tape.write(x, n)
        finder.feed(x, n)
    }

    private var pressed = 0

    /** A key or a finger struck [string] when output frame [heard] was heard. False when nothing wanted it. */
    fun press(string: Int, heard: Double): Boolean {
        if (paused || starting) return false
        val waitsFor = held
        if (waitsFor != null) {
            val want = part.strikes[waitsFor].notes.fold(0) { a, n -> a or (1 shl n.string) }
            if (want and (1 shl string) == 0) { pressed = 0; return false }
            pressed = pressed or (1 shl string)
            if (pressed == want) { pressed = 0; skip() }
            return true
        }
        val now = clock.at(heard)
        for (r in rounds) if (heard >= r.startFrame - rate / 5 && heard < r.endFrame + rate / 5) { r.judge.sounding(end); strict = strict || keys != null; if (r.judge.press(now, string)) return true }
        return false
    }

    override fun pluck(frame: Long, level: Float, sure: Boolean) {
        if (paused) return
        // Around the join of two passes a pluck belongs to the one that still wants it.
        val r = rounds.firstOrNull { it.judge.wants(frame) } ?: rounds.lastOrNull() ?: return
        r.judge.pluck(frame, level, sure)
        if (held != null) tries.addLast(frame)
    }

    private val tries = ArrayDeque<Long>()

    /** Settles what can be settled, and says what happened since the last call. */
    fun update(): List<Event> {
        follow()
        held?.let(::listenFor)
        if (held == null && !starting) { val e = end; for (r in rounds.toList()) { if (keys != null && strict) r.judge.sounding(e); r.judge.advance(e) } }
        while (rounds.isNotEmpty() && rounds.first().judge.finished && rounds.first().endFrame < Double.POSITIVE_INFINITY && held == null) finish(rounds.removeFirst())
        return events.toList().also { events.clear() }
    }

    /** Notices the loop coming round, by what the player has told the clock. */
    private fun follow() {
        while (seen < clock.changes) {
            val c = clock.change(seen++) ?: continue
            val r = rounds.lastOrNull() ?: continue
            if (c.third > 0) { if (c.third != r.speed && !starting) r.steady = false; r.speed = c.third }
            // The first pass begins when the player says it has started.
            if (starting) { if (c.third <= 0) continue; starting = false; rounds.removeLast(); begin(r.from, r.to, c.first.toDouble(), c.second); continue }
            // A jump back by the loop's length ends one pass and begins the next.
            if (abs(c.second - ((if (climb.proving) r.from else from) - lead)) < 0.03 && clock.at(c.first - 1.0) > r.to - 0.05) {
                r.endFrame = c.first.toDouble()
                // Begun inside the stretch, it still comes round to all of it.
                begin(if (climb.proving) r.from else from, r.to, c.first.toDouble(), c.second)
            }
        }
        // Once through ends when the last note has had its time.
        val r = rounds.lastOrNull() ?: return
        if (once && !starting && !paused && held == null && r.endFrame == Double.POSITIVE_INFINITY) { val f = heard(end); if (f > r.startFrame && clock.at(f) > r.to + 0.3 * r.speed) r.endFrame = f }
    }

    private fun finish(r: Round) {
        val pass = Pass(r.from, r.to, r.speed, r.results.sortedBy { it.strike })
        if (waiting) { events.addLast(PassDone(pass, Climb.Next.AGAIN, null, r.startFrame, r.startAt, false)); return }
        if (!climb.proving) history += pass
        val before = climb.speed
        val proving = climb.proving
        val next = if (climbing) climb.after(pass.clean) else Climb.Next.AGAIN
        // Advice only when it is wanted: a clean pass needs none.
        val advice = if ((pass.clean ?: 1.0) < Climb.CLEAN) coach.advise(history.filter { it.from == from && it.to == to }.takeLast(6)) else null
        events.addLast(PassDone(pass, next, advice, r.startFrame, r.startAt, r.steady))
        when {
            next == Climb.Next.SPLIT -> { split(); go() }
            next == Climb.Next.DONE -> stop()
            climb.proving != proving -> go()
            climb.speed != before -> player.speed(climb.speed)
        }
    }

    /** Halves the stretch at the strike nearest its middle, keeping the half with more misses. */
    private fun split() {
        val middle = part.strikes.minByOrNull { abs(it.time - (from + to) / 2) }?.time ?: return
        if (middle - from < 1 || to - middle < 1) return
        val lost = history.takeLast(6).flatMap { it.results }.filter { !it.hit }
        val early = lost.count { part.strikes[it.strike].time < middle }
        if (early * 2 >= lost.size) to = middle else from = middle
    }

    private fun stopAt(strike: Int) {
        if (held != null) return
        held = strike
        heldFrom = end
        tries.clear()
        player.stop()
        events.addLast(Waits(strike))
    }

    /** The song stands still: any pluck that is the note lets it go on from there. */
    private fun listenFor(strike: Int) {
        val s = part.strikes[strike]
        val want = Expected(s.notes.map { part.pitch(it) }.toIntArray(), emptySet(), s.notes.map { Math.round(it.bend).toInt() }.toIntArray())
        while (tries.isNotEmpty() && tries.first() + checker.needed <= tape.end) {
            val f = tries.removeFirst()
            if (f < heldFrom - rate / 5 || checker.check(tape, f, want)?.ok != true) continue
            skip()
            return
        }
    }

    /** Goes on from the note the song is waiting at, played or not. */
    fun skip() {
        val at = part.strikes[held ?: return].time
        held = null
        rounds.clear()
        events.addLast(Waits(null))
        seen = clock.changes
        val next = at + 0.02
        if (part.strikes.none { it.time > next && it.time < to }) { go(); return }
        player.loop(from - lead, to)
        player.play(next, 0.0)
        begin(next, to, Double.POSITIVE_INFINITY)
        starting = true
    }
}
