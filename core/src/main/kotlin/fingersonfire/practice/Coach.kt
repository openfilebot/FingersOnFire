package fingersonfire.practice

import kotlin.math.abs
import kotlin.math.max
import fingersonfire.chart.Lanes
import fingersonfire.chart.Part
import fingersonfire.chart.Tech
import fingersonfire.rules.Grade
import fingersonfire.rules.Result

/** One time through a loop. */
class Pass(val from: Double, val to: Double, val speed: Double, val results: List<Result>) {
    private val heard = results.count { it.grade != Grade.UNHEARD }

    /** The share of notes hit, of those that could be heard; null when too little was. */
    val clean: Double? get() = if (heard < max(1, results.size / 2)) null else results.count { it.hit }.toDouble() / heard
}

enum class Cause { RUSHING, DRAGGING, AFTER_MOVE, WRONG_FRET, WRONG_STRING, WEAK_STRING, TECHNIQUE, TOO_FAST }

/** What to do about it: a stretch to loop, a speed, and why, in words. [cause] is null when the evidence is not clear. */
class Advice(val cause: Cause?, val text: String, val from: Double, val to: Double, val speed: Double, val detail: Int = -1)

/**
 * Finds out why notes go wrong. For each possible cause it counts the errors that cause *explains*: those
 * beyond what the player's other notes would lead one to expect. A cause is named only with enough of them
 * and clearly more than the next cause has. A wrong diagnosis is worse than none.
 */
class Coach(private val part: Part) {
    private class Case(val cause: Cause, val support: Double, val detail: Int = -1, val at: List<Int> = emptyList())

    /** [passes] are recent ones over the same loop, newest last. */
    fun advise(passes: List<Pass>): Advice? {
        val all = passes.filter { it.clean != null }
        if (all.isEmpty()) return null
        val now = all.last()
        val here = all.filter { abs(it.speed - now.speed) < 0.04 }
        val results = here.flatMap { it.results }.filter { it.grade != Grade.UNHEARD }
        val errors = results.count { !it.hit }
        timing(here)?.let { return it.advice(now) }
        if (errors < ENOUGH) return if (errors == 0) null else Advice(null, "A few slips, with no pattern. Go round again.", now.from, now.to, now.speed)

        val cases = listOfNotNull(
            told(results, Cause.WRONG_FRET) { r, want -> r.instead != null && abs(r.instead - want) in 1..2 },
            told(results, Cause.WRONG_STRING) { r, want -> r.instead != null && onNextString(r) && abs(r.instead - want) > 2 },
            linked(results, Cause.AFTER_MOVE) { if (moves(it)) 1 else 0 },
            weakString(results),
            linked(results, Cause.TECHNIQUE) { technique(it) },
            tooFast(all, now, errors, results.size),
        ).sortedByDescending { it.support }
        val best = cases.firstOrNull()
        val next = cases.getOrNull(1)?.support ?: 0.0
        if (best == null || best.support < ENOUGH || best.support < 2 * next)
            return Advice(null, "The slips are spread out. Take it slower and build up.", now.from, now.to, slower(now.speed))
        return best.advice(now)
    }

    /** Rushing or dragging: the offset grows through the pass, the same way nearly every time. */
    private fun timing(passes: List<Pass>): Case? {
        val drifts = passes.mapNotNull { p ->
            val x = p.results.filter { it.offMs != null }.map { part.strikes[it.strike].time - p.from to it.offMs!! }
            if (x.size < 8) return@mapNotNull null
            val mx = x.sumOf { it.first } / x.size
            val my = x.sumOf { it.second } / x.size
            val slope = x.sumOf { (it.first - mx) * (it.second - my) } / max(1e-9, x.sumOf { (it.first - mx) * (it.first - mx) })
            slope * (p.to - p.from)
        }
        if (drifts.size < 2) return null
        val middle = drifts.sorted()[drifts.size / 2]
        if (abs(middle) < DRIFT_MS || drifts.count { it * middle > 0 && abs(it) > DRIFT_MS / 2 } < 0.75 * drifts.size) return null
        return Case(if (middle < 0) Cause.RUSHING else Cause.DRAGGING, abs(middle), abs(middle).toInt())
    }

    /** Errors that say themselves what they are. They have to be the main kind: errors of other kinds speak against. */
    private fun told(results: List<Result>, cause: Cause, fits: (Result, Int) -> Boolean): Case? {
        val at = results.filter { r -> r.grade == Grade.WRONG && fits(r, part.pitch(part.strikes[r.strike].notes[0])) }.map { it.strike }
        val others = results.count { !it.hit } - at.size
        return if (at.isEmpty()) null else Case(cause, at.size - 0.5 * others, at = at)
    }

    private fun onNextString(r: Result): Boolean {
        val n = part.strikes[r.strike].notes[0]
        return listOf(n.string - 1, n.string + 1).any { s -> s in 0 until Lanes.COUNT && abs(part.pitch(n.copy(string = s, tech = 0)) - r.instead!!) <= 1 }
    }

    /** Errors that gather on notes with something in common, beyond the error rate of all the others. */
    private fun linked(results: List<Result>, cause: Cause, kind: (Int) -> Int): Case? {
        val kinds = results.groupBy { kind(it.strike) }
        val rest = kinds[0].orEmpty()
        return kinds.filterKeys { it != 0 }.map { (k, with) ->
            val usual = if (rest.isEmpty()) 1.0 else (rest.count { !it.hit } + 0.5) / (rest.size + 1)
            val wrong = with.filter { !it.hit }
            Case(cause, wrong.size - usual * with.size, k, wrong.map { it.strike })
        }.maxByOrNull { it.support }?.takeIf { it.support > 0 }
    }

    /** Whether the hand has just shifted to reach this strike. */
    private fun moves(k: Int): Boolean {
        if (k == 0) return false
        val a = part.strikes[k - 1]
        val b = part.strikes[k]
        fun low(s: fingersonfire.chart.Strike) = s.notes.map { it.fret }.filter { it > 0 }.minOrNull()
        val from = low(a) ?: return false
        val to = low(b) ?: return false
        return abs(from - to) >= 4 && b.time - a.time < 1.5
    }

    private fun technique(k: Int): Int {
        val n = part.strikes[k].notes
        return when {
            n.any { it.bend > 0 } -> 1
            n.any { it.slideTo >= 0 || it.slideOff >= 0 } -> 2
            n.any { it.has(Tech.LEGATO) } -> 3
            n.any { it.has(Tech.HARMONIC or Tech.PINCH) } -> 4
            else -> 0
        }
    }

    /** One string that keeps missing from chords the others sound in. */
    private fun weakString(results: List<Result>): Case? {
        val chords = results.filter { it.struck != null }
        return (0 until Lanes.COUNT).mapNotNull { s ->
            var with = 0
            var silent = 0
            var others = 0
            var othersSilent = 0
            val at = ArrayList<Int>()
            for (r in chords) part.strikes[r.strike].notes.filter { !it.has(Tech.MUTE) }.forEachIndexed { i, n ->
                val ok = r.struck!!.getOrElse(i) { true }
                if (n.string == s) { with++; if (!ok) { silent++; at += r.strike } } else { others++; if (!ok) othersSilent++ }
            }
            if (with == 0 || silent < with * 0.4) null else Case(Cause.WEAK_STRING, silent - with * (othersSilent + 0.5) / (others + 1), s, at)
        }.maxByOrNull { it.support }?.takeIf { it.support > 0 }
    }

    private fun tooFast(all: List<Pass>, now: Pass, errors: Int, of: Int): Case? {
        val slow = all.filter { it.speed <= now.speed - 0.1 }.flatMap { it.results }.filter { it.grade != Grade.UNHEARD }
        if (slow.size < 12) return null
        val support = errors - of * (slow.count { !it.hit } + 0.5) / (slow.size + 1)
        return if (support > 0) Case(Cause.TOO_FAST, support * SPREAD_OUT) else null
    }

    private fun Case.advice(p: Pass): Advice {
        // Where most of its errors are, with a little room either side.
        val worst = at.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
        val near = worst?.let { w -> part.strikes[w].time.let { t -> max(p.from, t - 1.2) to minOf(p.to, t + 1.2) } } ?: (p.from to p.to)
        fun whole(text: String, speed: Double) = Advice(cause, text, p.from, p.to, speed, detail)
        fun close(text: String, speed: Double) = Advice(cause, text, near.first, near.second, speed, detail)
        return when (cause) {
            Cause.RUSHING -> whole("You speed up as you go, by about $detail ms. Keep this speed and play to the click.", p.speed)
            Cause.DRAGGING -> whole("You fall behind as you go, by about $detail ms. Keep this speed and play to the click.", p.speed)
            Cause.AFTER_MOVE -> close("The misses come just after your hand moves. Practise the move on its own.", slower(p.speed))
            Cause.WRONG_FRET -> close("Right string, wrong fret. Watch the fretboard here, and let the song wait for you.", slower(p.speed))
            Cause.WRONG_STRING -> close("You are picking the string next to it. Slow down and watch the lanes.", slower(p.speed))
            Cause.WEAK_STRING -> close("The ${ORDINAL[detail]} string is not ringing in this chord. Press it alone, then add the others.", slower(p.speed))
            Cause.TECHNIQUE -> close("The ${listOf("", "bends", "slides", "hammer-ons and pull-offs", "harmonics")[detail]} are what slip. Practise one on its own.", slower(p.speed))
            Cause.TOO_FAST -> whole("You had this at a slower speed. Go back down and climb.", slower(p.speed))
        }
    }

    companion object {
        const val ENOUGH = 6
        private const val DRIFT_MS = 45.0

        /** Errors that merely come with speed explain less than any more exact cause. */
        private const val SPREAD_OUT = 0.45
        private val ORDINAL = listOf("low E", "A", "D", "G", "B", "high E")
        internal fun slower(speed: Double) = max(0.5, Math.round((speed - 0.15) * 20) / 20.0)
    }
}
