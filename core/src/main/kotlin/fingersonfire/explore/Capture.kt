package fingersonfire.explore

import kotlin.math.max
import kotlin.math.min
import fingersonfire.chart.Beat
import fingersonfire.chart.Note
import fingersonfire.chart.Part
import fingersonfire.chart.PartInfo
import fingersonfire.chart.Strike
import fingersonfire.listen.NoteChecker
import fingersonfire.listen.PluckFinder
import fingersonfire.listen.PluckListener
import fingersonfire.listen.Tape

/** Something played: when, in seconds of input, and which pitches. */
data class Played(val at: Double, val pitches: List<Int>)

/**
 * Listens to free playing. It names each note or chord as it comes, and keeps the last half minute so that
 * "what did I just play?" can be answered with a highway of it. Only notes are kept, never sound, and only
 * in memory.
 */
class Capture(private val rate: Int, private val info: PartInfo, private val told: (Played) -> Unit = {}) : PluckListener {
    private val tape = Tape(rate, 4.0)
    private val checker = NoteChecker(rate, info.bass).also { it.tuning = info.cents }
    private val finder = PluckFinder(rate, info.bass, this)
    private val waiting = ArrayDeque<Long>()
    private val notes = ArrayDeque<Played>()
    var threshold by finder::threshold

    override fun pluck(frame: Long, level: Float, sure: Boolean) { if (sure) waiting.addLast(frame) }

    fun input(x: FloatArray, n: Int) {
        tape.write(x, n)
        finder.feed(x, n)
        while (waiting.isNotEmpty() && waiting.first() + checker.needed <= tape.end) {
            val f = waiting.removeFirst()
            val p = checker.hearAll(tape, f)
            if (p.isEmpty()) continue
            val one = Played(f / rate.toDouble(), p)
            notes.addLast(one)
            while (notes.first().at < one.at - KEEP) notes.removeFirst()
            told(one)
        }
    }

    fun forget() = notes.clear()
    val last: List<Played> get() = notes.toList()

    /** The last phrase, or everything kept, as a part that can be shown, looped and practised. Null when there is none. */
    fun asPart(phraseOnly: Boolean = false): Part? {
        var p = notes.toList()
        if (phraseOnly) p = p.indices.reversed().takeWhile { it == p.size - 1 || p[it + 1].at - p[it].at < PAUSE }.reversed().map { p[it] }
        if (p.isEmpty()) return null
        val start = p[0].at - 1.0
        val opens = (0 until 6).map { s -> (if (info.bass) Part.BASS else Part.GUITAR)[s] + info.tuning.getOrElse(s) { 0 } }
        val spots = Fretting(opens).place(p.map { it.at to it.pitches })
        val strikes = p.mapIndexedNotNull { i, one -> spots[i]?.let { w ->
            val next = p.getOrNull(i + 1)?.at ?: (one.at + 1)
            Strike(one.at - start, w.map { Note(it.string, it.fret, sustain = (next - one.at).let { d -> if (d > 0.6) min(d, 4.0) * 0.8 else 0.0 }) }.sortedBy { it.string })
        } }
        if (strikes.isEmpty()) return null
        val length = strikes.last().time + 2
        return Part(info.copy(name = "What you played"), length, strikes, hands(strikes, length), emptyList(), beats(strikes, length), emptyList(), emptyList(), emptyList())
    }

    /** A pulse that fits the playing best, between 70 and 160 beats a minute. */
    private fun beats(s: List<Strike>, length: Double): List<Beat> {
        val at = s.map { it.time }
        var best = 0.5
        var top = -1.0
        var b = 60 / 160.0
        while (b <= 60 / 70.0) {
            // Notes on quarters of the beat count, those on the beat itself more.
            val score = at.sumOf { t -> val q = (t - at[0]) / b * 4; val d = kotlin.math.abs(q - Math.round(q)); (if (Math.round(q) % 4 == 0L) 1.0 else if (Math.round(q) % 2 == 0L) 0.75 else 0.5) * max(0.0, 1 - d * b / 4 / 0.025) }
            if (score > top + 1e-9) { top = score; best = b }
            b *= 1.002
        }
        val first = at[0] % best
        return generateSequence(0) { it + 1 }.map { k -> Beat(first + k * best, if ((k - Math.round((at[0] - first) / best).toInt()).mod(4) == 0) k / 4 else -1) }.takeWhile { it.time < length }.toList()
    }

    private companion object { const val KEEP = 30.0; const val PAUSE = 2.0 }
}

/** The same riff elsewhere: compares how pitches move and when, so a riff is found in any key and place. */
object RiffSearch {
    class Match(val part: Part, val from: Double, val to: Double, val likeness: Double)

    private fun moves(p: Part, from: Int, n: Int): List<Pair<Int, Double>>? {
        if (from + n > p.strikes.size) return null
        val s = p.strikes.subList(from, from + n)
        val low = s.map { x -> x.notes.minOf { p.pitch(it) } }
        val beat = (s.last().time - s.first().time) / (n - 1)
        if (beat <= 0) return null
        return (1 until n).map { (low[it] - low[it - 1]) to (s[it].time - s[it - 1].time) / beat }
    }

    /** Places in [others] that go like strikes [from] until [end] of [part], best first. */
    fun find(part: Part, from: Int, end: Int, others: List<Part>, least: Double = 0.8): List<Match> {
        val n = end - from
        if (n < 4) return emptyList()
        val want = moves(part, from, n) ?: return emptyList()
        val out = ArrayList<Match>()
        for (o in others) {
            var k = 0
            while (k + n <= o.strikes.size) {
                val here = moves(o, k, n)
                val same = if (o === part && k < end && k + n > from || here == null) 0.0 else want.indices.count { want[it].first == here[it].first && kotlin.math.abs(want[it].second - here[it].second) < 0.3 }.toDouble() / want.size
                if (same >= least) { out += Match(o, o.strikes[k].time, o.strikes[k + n - 1].end, same); k += n } else k++
            }
        }
        return out.sortedByDescending { it.likeness }
    }
}
