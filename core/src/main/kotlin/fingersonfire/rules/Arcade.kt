package fingersonfire.rules

import kotlin.math.max
import kotlin.math.min
import fingersonfire.chart.Part
import fingersonfire.chart.Section
import fingersonfire.chart.Tech

/** How much of a song has to be played, and how well. [share] of its notes; [even] is the share of hits at which energy stays level. */
enum class Level(val label: String, val share: Double, val even: Double) {
    EASY("Easy", 0.30, 0.50), MEDIUM("Medium", 0.55, 0.58), HARD("Hard", 0.80, 0.65), EXPERT("Expert", 1.0, 0.70)
}

/**
 * What keeps an arcade song going: hits fill it, misses drain it, and when it is empty the song stops. A miss costs
 * the same everywhere, and a hit gives so much that at the level's own share of hits it stays where it is.
 */
class Energy(private val level: Level) {
    var now = START
        private set
    val empty get() = now <= 0f
    private val gain = LOSS * ((1 - level.even) / level.even).toFloat()
    private val lately = ArrayDeque<Pair<Double, Float>>()

    /** What became of a strike at song time [at]. */
    fun add(hit: Boolean, at: Double, driving: Boolean) {
        if (hit) { now = min(1f, now + gain * if (driving) 2 else 1); return }
        // One fast run gone wrong is one mistake, not twelve.
        while (lately.isNotEmpty() && at - lately.first().first > 1) lately.removeFirst()
        val loss = min(LOSS, MOST - lately.sumOf { it.second.toDouble() }.toFloat()).coerceAtLeast(0f)
        lately.addLast(at to loss)
        now = max(0f, now - loss)
    }

    /** Going on after it ran out. */
    fun again() { now = AGAIN; lately.clear() }

    companion object {
        const val START = 0.6f
        const val AGAIN = 0.5f
        const val LOSS = 0.035f
        /** At most lost within a second of song. */
        const val MOST = 0.10f
        const val LOW = 0.22f
    }
}

/**
 * One arcade run through a part: points, energy, stars and sections cleared. It says what happens in words that
 * the picture then shows. The same rules played with every note right give the most points there are, which is what
 * the stars are measured by.
 */
class Arcade(val part: Part, val level: Level, val noFail: Boolean = false) {
    /** Something to call out. [big] ones are rare and may take the middle of the picture. */
    class Call(val text: String, val big: Boolean = false, val kind: Kind = Kind.GOOD)
    enum class Kind { GOOD, STAR, LOW, CLEAR }

    var score = Score()
        private set
    var bonus = 0L
        private set
    val energy = Energy(level)
    val points get() = score.points + bonus
    val most = most(part)

    /** How often the song was gone on with after energy ran out. */
    var again = 0
        private set
    val grades = IntArray(Grade.entries.size)
    val hits get() = grades.withIndex().sumOf { (k, n) -> if (Grade.entries[k].points > 0) n else 0 }
    val judged get() = grades.sum() - grades[Grade.UNHEARD.ordinal]

    private val calls = ArrayDeque<Call>()
    private val sections = sections(part)
    private val left = IntArray(sections.size) { k -> part.strikes.count { s -> judged(s.notes) && s.time >= sections[k].start && s.time < sections[k].end } }
    private val of = left.clone()
    private val clean = BooleanArray(sections.size) { true }
    private var low = false
    private var stars = 0

    /** Every strike that is judged was hit so far. */
    var full = true
        private set
    var cleared = 0
        private set

    fun next(): Call? = calls.removeFirstOrNull()

    fun add(r: Result) {
        grades[r.grade.ordinal]++
        val at = part.strikes[r.strike].time
        val k = sections.indexOfLast { it.start <= at + 1e-6 }
        if (!r.hit) { full = false; if (k >= 0) clean[k] = false }
        if (k >= 0 && --left[k] == 0 && clean[k] && of[k] >= FEWEST) { val b = of[k] * EACH; bonus += b; cleared++; calls += Call("CLEAR +$b", kind = Kind.CLEAR) }
        if (r.grade == Grade.UNHEARD) return
        score.add(r)
        if (!noFail) energy.add(r.hit, at, score.driving)
        val s = score.streak
        if (r.hit && (s == 25 || s > 0 && s % 50 == 0)) calls += Call("$s IN A ROW", big = s % 100 == 0)
        val isLow = !noFail && energy.now < Energy.LOW
        if (isLow && !low) calls += Call("ENERGY LOW", kind = Kind.LOW)
        // Not again for every note around the border.
        if (isLow) low = true else if (energy.now > Energy.LOW * 2) low = false
        while (stars < 5 && points >= most * STARS[stars]) { stars++; calls += Call("*".repeat(stars), kind = Kind.STAR) }
    }

    /** Whole stars so far, and how much of the next. */
    val star: Float get() {
        val x = if (most == 0L) 0.0 else points.toDouble() / most
        val k = STARS.indexOfFirst { x < it }
        if (k < 0) return 5f
        val a = if (k == 0) 0.0 else STARS[k - 1]
        return (k + (x - a) / (STARS[k] - a)).toFloat()
    }

    /** Points still wanting for the next star. */
    val toNext: Long get() = STARS.firstOrNull { points < most * it }?.let { Math.ceil((most * it - points) / 10).toLong() * 10 } ?: 0

    /** All notes, and five stars. */
    val gold get() = full && judged > 0 && star >= 5f && again == 0

    /** Goes on after energy ran out: the points begin again, the song does not. */
    fun goOn() { again++; energy.again(); score = Score(); bonus = 0; stars = 0; low = false; calls.clear() }

    companion object {
        /** The share of the most points for each star. */
        val STARS = doubleArrayOf(0.05, 0.12, 0.21, 0.34, 0.55)
        /** For every note of a section, when all of them were hit. */
        private const val EACH = 50L
        /** A section with fewer strikes than this is no feat. */
        private const val FEWEST = 4

        private fun judged(notes: List<fingersonfire.chart.Note>) = notes.any { !it.has(Tech.IGNORE) }

        /** The chart's own sections, or stretches of eight bars where it has none. */
        fun sections(p: Part): List<Section> = p.sections.filter { it.end > it.start }.ifEmpty {
            val bars = p.beats.filter { it.bar >= 0 }.map { it.time }
            if (bars.size < 2) listOf(Section("song", 1, 0.0, p.length + 1)) else (bars.indices step 8).map { k -> Section("part", k / 8 + 1, if (k == 0) 0.0 else bars[k], bars.getOrNull(k + 8) ?: (p.length + 1)) }
        }

        /** The points of a run in which every note is hit as it should be. */
        fun most(p: Part): Long {
            val s = Score()
            val bars = p.beats.filter { it.bar >= 0 }.map { it.time }
            var b = 0
            for ((k, x) in p.strikes.withIndex()) {
                if (!judged(x.notes)) continue
                while (b < bars.size && bars[b] <= x.time) { s.at(bars[b]); if (b + 1 < bars.size) s.bar(bars[b], bars[b + 1] - bars[b]); b++ }
                s.at(x.time)
                s.add(Result(k, Grade.BLAZING, 0.0, null, null))
            }
            val all = sections(p).sumOf { q -> p.strikes.count { judged(it.notes) && it.time >= q.start && it.time < q.end }.let { if (it >= FEWEST) it * EACH else 0 } }
            return s.points + all
        }
    }
}

/** A row of the table: three letters, the points, whole stars (6 for gold), and the share of notes hit. */
data class Entry(val name: String, val points: Long, val stars: Int, val clean: Int, val house: Boolean = false)

/** The five best of one part, level and way of playing. A new one starts with the house's own, so that there is something to beat. */
object Table {
    const val SIZE = 5
    fun of(kept: List<Entry>, most: Long): List<Entry> = (kept + listOf(0.45, 0.25, 0.08).mapIndexed { k, x -> Entry(listOf("NBZ", "SIX", "FRT")[k], (most * x / 10).toLong() * 10, Arcade.STARS.count { x >= it }, 0, true) }).sortedWith(compareByDescending<Entry> { it.points }.thenBy { it.house }).take(SIZE)

    /** The place a score would take, from 0, or -1. */
    fun place(table: List<Entry>, points: Long): Int { if (points <= 0) return -1; val k = table.indexOfFirst { points > it.points }; return if (k >= 0) k else if (table.size < SIZE) table.size else -1 }
}
