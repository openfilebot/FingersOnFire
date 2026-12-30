package fingersonfire.rules

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import fingersonfire.chart.Part
import fingersonfire.chart.Strike
import fingersonfire.chart.Tech
import fingersonfire.listen.Expected
import fingersonfire.listen.NoteChecker
import fingersonfire.listen.PluckListener
import fingersonfire.listen.Tape

enum class Grade(val points: Int) { BLAZING(100), GREAT(80), GOOD(60), LOOSE(30), MISSED(0), WRONG(0), UNHEARD(0) }

/** How far off a note may be, in ms of real time at any speed. */
class Windows(val blazing: Double, val great: Double, val good: Double, val loose: Double) {
    fun grade(offMs: Double): Grade = abs(offMs).let {
        when { it <= blazing -> Grade.BLAZING; it <= great -> Grade.GREAT; it <= good -> Grade.GOOD; else -> Grade.LOOSE }
    }

    companion object {
        val GUITAR = Windows(40.0, 80.0, 130.0, 200.0)
        val BUTTONS = Windows(22.5, 45.0, 90.0, 135.0)
    }
}

/** What became of a strike. */
class Result(
    val strike: Int,
    val grade: Grade,
    /** Early (negative) or late, in ms; null when the note was heard but had no pluck to time. */
    val offMs: Double?,
    /** For a chord: which of its notes were heard. */
    val struck: BooleanArray?,
    /** For a wrong single note: the pitch played, when it was clear. */
    val instead: Int?,
) {
    val hit get() = grade.points > 0
}

/** Song time in seconds at an input frame, and the speed there; the input's delay is already taken off. */
interface SongTime {
    fun at(frame: Long): Double
    fun speed(frame: Long): Double
}

/**
 * Judges a guitar against the strikes of a part between two times. One judge covers one pass; a loop's next
 * pass has its own.
 *
 * Every pluck is judged at its own time, so nothing depends on how often [advance] is called. A wrong pluck
 * does not use up a note: the right one may still follow in time. What is not heard at all, because no
 * signal comes in, is never called a miss.
 */
class Judge(
    private val part: Part,
    from: Double,
    to: Double,
    private val time: SongTime,
    private val tape: Tape,
    private val checker: NoteChecker,
    private val windows: Windows = Windows.GUITAR,
    private val told: (Result) -> Unit,
) : PluckListener {
    private class Target(val index: Int, val at: Double, val want: Expected, val legato: Boolean, val dead: Boolean, val strings: Int) {
        var done = false

        /** The pluck it was credited with, in song time. */
        var by = Double.NaN

        /** Struck by keys so far, as bits by string, and the sum of how far off they were. */
        var keys = 0
        var off = 0.0

        /** Credited without a pluck: a pluck that turns up near it is this note's, not the next one's. */
        var unplucked = false
        var tries = 0
        var wrong: Int? = null
        var tried = false
        var struck: BooleanArray? = null
    }
    private class Waiting(val frame: Long, var sure: Boolean, var level: Float)

    private val targets = targets(part, from, to)
    private val waiting = ArrayDeque<Waiting>()
    private var first = 0
    private var lastSound = Long.MIN_VALUE / 2
    private val recent = ArrayDeque<Double>()

    /** How early or late the player has lately been. It decides which of two notes a pluck was meant for. */
    private var habit = 0.0
    private val rate = tape.rate

    /** Sure plucks that no strike was near. */
    var extras = 0
        private set

    val finished: Boolean get() = first >= targets.size
    val strikes: Int get() = targets.size

    /** Whether a strike still to be judged is close to a pluck at [frame]. */
    fun wants(frame: Long): Boolean {
        val speed = time.speed(frame)
        if (speed <= 0) return false
        val now = time.at(frame)
        return targets.any { !it.done && abs(now - it.at) / speed * 1000 <= windows.good }
    }

    /** The input is making sound at [frame]: silence from here on is the player's, not the cable's. */
    fun sounding(frame: Long) { lastSound = frame }

    override fun pluck(frame: Long, level: Float, sure: Boolean) {
        lastSound = max(lastSound, frame)
        val same = waiting.lastOrNull()?.takeIf { it.frame == frame }
        if (same != null) same.sure = same.sure || sure else waiting.addLast(Waiting(frame, sure, level))
    }

    /**
     * A key or a finger struck [string] at song time [now], for playing without a guitar. A chord wants all its
     * strings. False when no strike near wanted that string.
     */
    fun press(now: Double, string: Int): Boolean {
        val speed = time.speed(lastSound)
        val bit = 1 shl string
        val keys = Windows.BUTTONS
        fun off(t: Target) = (now - t.at) / speed * 1000
        val t = targets.filter { !it.done && it.strings and bit != 0 && it.keys and bit == 0 && abs(off(it)) <= keys.loose }.minByOrNull { abs(off(it)) } ?: return false
        t.keys = t.keys or bit
        t.off += off(t)
        if (t.keys == t.strings) { val o = t.off / Integer.bitCount(t.strings); settle(t, keys.grade(o), o, null) }
        return true
    }

    /** Settles everything that can be known once the input is in up to [frame]. */
    fun advance(frame: Long) {
        while (true) {
            val p = waiting.firstOrNull() ?: break
            if (p.frame + checker.needed > frame) break
            expire(p.frame)
            waiting.removeFirst()
            judge(p)
        }
        // Not past plucks that are still to be judged, nor what a detector may yet report.
        val settled = min(waiting.firstOrNull()?.frame ?: Long.MAX_VALUE, frame - checker.needed - rate / 10)
        expire(settled)
    }

    private fun judge(p: Waiting) {
        val now = time.at(p.frame)
        val speed = time.speed(p.frame)
        if (speed <= 0) return
        fun off(t: Target) = (now - t.at) / speed * 1000
        val near = ArrayList<Target>()
        for (t in targets) {
            val o = off(t)
            if (o < -windows.loose) break
            if (o <= windows.loose && (!t.done || t.unplucked)) near += t
        }
        near.sortBy { abs(off(it) - habit) }
        if (near.firstOrNull()?.done == true) { near[0].unplucked = false; return }
        // A second sign of a note already credited, long before the next one is due, is not that one's.
        val first = near.firstOrNull { !it.done }
        if (first != null && off(first) < -windows.good && targets.any { it.done && !it.by.isNaN() && abs(now - it.by) / speed * 1000 < -off(first) - ECHO }) { if (p.sure) extras++; return }
        near.removeAll { it.done }
        for (t in near) {
            if (t.dead) { if (p.sure) { t.by = now; hit(t, off(t), null); return } else continue }
            val heard = checker.check(tape, p.frame, t.want) ?: continue
            if (heard.ok) { t.by = now; hit(t, off(t), heard.struck); return }
            // The nearest note is the one the player meant.
            if (p.sure && t === near[0] && abs(off(t)) <= windows.good) {
                t.tried = true
                t.wrong = heard.instead
                t.struck = heard.struck
            }
        }
        if (near.isEmpty() && p.sure) extras++
    }

    private fun hit(t: Target, off: Double, struck: BooleanArray?) {
        settle(t, windows.grade(off), off, struck)
        recent.addLast(off)
        if (recent.size > 9) recent.removeFirst()
        habit = recent.sorted()[recent.size / 2].coerceIn(-60.0, 60.0)
    }

    /** Settles strikes whose time has run out by [frame]. */
    private fun expire(frame: Long) {
        while (first < targets.size) {
            val t = targets[first]
            if (t.done) { first++; continue }
            val speed = time.speed(frame)
            if (speed <= 0) return
            val late = (time.at(frame) - t.at) / speed * 1000
            val at = frame - (late / 1000 * rate).toLong()
            // Its plucks have had their turn. A hammered or slid note has none, and a soft one may have been
            // missed: is the pitch there, newly come, about its time?
            if (late > (if (t.legato) LEGATO_AFTER else windows.loose) && t.tries == 0 && !t.dead) {
                while (!t.done && t.tries < LOOKS) {
                    val look = at + ((LOOK_FROM + t.tries++ * LOOK_EVERY) / 1000 * rate).toLong()
                    if (!t.legato && t.want.repeats.isNotEmpty()) break
                    val heard = checker.check(tape, look, t.want) ?: continue
                    if (heard.ok) { t.unplucked = true; settle(t, if (t.legato) Grade.GREAT else Grade.GOOD, null, heard.struck) }
                }
            }
            if (t.done) continue
            if (late <= windows.loose) return
            settle(t, when {
                t.tried -> Grade.WRONG
                at - lastSound > rate * SILENCE -> Grade.UNHEARD
                else -> Grade.MISSED
            }, null, t.struck, t.wrong)
        }
    }

    private fun settle(t: Target, grade: Grade, off: Double?, struck: BooleanArray?, instead: Int? = null) {
        t.done = true
        told(Result(t.index, grade, off, struck?.takeIf { it.size > 1 }, instead))
    }

    companion object {
        /** How much nearer, in ms, a pluck must be to a note already credited to be a second sign of it. */
        private const val ECHO = 30.0
        private const val LOOKS = 4
        private const val LOOK_FROM = -20.0
        private const val LOOK_EVERY = 40.0
        private const val LEGATO_AFTER = 130.0
        private const val SILENCE = 4L

        private fun targets(part: Part, from: Double, to: Double): List<Target> {
            val out = ArrayList<Target>()
            val linked = HashSet<Int>()
            part.strikes.forEachIndexed { k, s ->
                val notes = s.notes.filter { !it.has(Tech.IGNORE) }
                val legato = notes.isNotEmpty() && notes.all { it.has(Tech.LEGATO) || it.string in linked }
                for (n in s.notes) if (n.has(Tech.LINK)) linked += n.string else linked -= n.string
                if (notes.isEmpty() || s.time < from || s.time >= to) return@forEachIndexed
                val sounding = notes.filter { !it.has(Tech.MUTE) }
                val pitches = sounding.map { part.pitch(it) }.toIntArray()
                val just = part.strikes.subList(max(0, k - 2), k).filter { s.time - it.time < 2 }.flatMap { b -> b.notes.map { part.pitch(it) } }.toSet()
                val want = Expected(pitches, pitches.filter { it in just }.toSet(), sounding.map { Math.round(it.bend).toInt() }.toIntArray())
                out += Target(k, s.time, want, legato, sounding.isEmpty(), notes.fold(0) { a, n -> a or (1 shl n.string) })
            }
            return out
        }
    }
}
