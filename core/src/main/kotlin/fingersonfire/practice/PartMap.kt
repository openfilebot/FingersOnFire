package fingersonfire.practice

import kotlin.math.abs
import kotlin.math.max
import fingersonfire.chart.Part
import fingersonfire.chart.Tech

/** A stretch of the song, in seconds and in strikes ([firstStrike] up to but not including [endStrike]). */
data class Span(val from: Double, val to: Double, val firstStrike: Int, val endStrike: Int) {
    val strikes get() = endStrike - firstStrike
}

/** One thing to learn: a riff or passage, and every place it is played. */
class Piece(val name: String, val places: List<Span>)

/**
 * Splits a part where the music repeats. A riff played fourteen times is one piece with fourteen places.
 * Bars are compared by strings, frets and rhythm, so riffs that share only a rhythm stay apart.
 */
class PartMap(part: Part) {
    private class Hit(val at: Double, val code: Int)
    private class Bar(val from: Double, val to: Double, val first: Int, val end: Int, val hits: List<Hit>)

    val pieces: List<Piece>

    /** Each piece by the order in which its places come. */
    val order: List<Pair<Piece, Span>>

    init {
        val bars = bars(part)
        val borders = part.sections.map { it.start }
        val group = IntArray(bars.size) { -1 }
        val starts = ArrayList<IntArray>() // first bar, length, group
        var groups = 0
        var i = 0
        while (i < bars.size) {
            if (bars[i].hits.isEmpty()) { i++; continue }
            // A known piece coming round again, the longest first.
            val known = starts.filter { matches(bars, it[0], i, it[1]) }.maxByOrNull { it[1] }
            val length: Int
            val id: Int
            if (known != null) {
                length = known[1]
                id = known[2]
            } else {
                // Else the longest stretch that returns later, or up to four bars that do not.
                val again = LENGTHS.firstOrNull { n -> (i + n..bars.size - n).any { matches(bars, i, it, n) } }
                length = again ?: run {
                    var n = 1
                    while (n < 4 && i + n < bars.size && bars[i + n].hits.isNotEmpty() && borders.none { abs(it - bars[i + n].from) < 0.05 } &&
                        starts.none { matches(bars, it[0], i + n, it[1]) } && LENGTHS.none { l -> (i + n + l..bars.size - l).any { matches(bars, i + n, it, l) } }) n++
                    n
                }
                id = groups++
            }
            starts += intArrayOf(i, length, id)
            for (k in i until i + length) group[k] = id
            i += length
        }
        val spans = starts.map { (at, n, id) -> id to Span(bars[at].from, bars[at + n - 1].to, bars[at].first, bars[at + n - 1].end) }
        pieces = (0 until groups).map { id -> Piece(name(id), spans.filter { it.first == id }.map { it.second }) }
        order = spans.map { pieces[it.first] to it.second }
    }

    private fun name(id: Int) = if (id < 26) "Part ${'A' + id}" else "Part ${'A' + id / 26 - 1}${'A' + id % 26}"

    private fun matches(bars: List<Bar>, a: Int, b: Int, n: Int): Boolean {
        if (a == b || b + n > bars.size || a + n > bars.size || (b > a && b < a + n)) return false
        if ((0 until n).all { bars[a + it].hits.isEmpty() }) return false
        return (0 until n).all { alike(bars[a + it], bars[b + it]) >= ALIKE }
    }

    private fun alike(a: Bar, b: Bar): Double {
        if (a.hits.isEmpty() && b.hits.isEmpty()) return 1.0
        val left = b.hits.toMutableList()
        val same = a.hits.count { h -> left.firstOrNull { it.code == h.code && abs(it.at - h.at) < 1.0 / 20 }?.also { left -= it } != null }
        return same.toDouble() / max(a.hits.size, b.hits.size)
    }

    private fun bars(part: Part): List<Bar> {
        val s = part.strikes
        if (s.isEmpty()) return emptyList()
        var lines = part.beats.filter { it.bar >= 0 }.groupBy { it.bar }.values.map { it.first().time }.sorted()
        if (lines.size < 2) lines = generateSequence(s[0].time) { it + 2 }.takeWhile { it <= part.length + 2 }.toList()
        val usual = lines.zipWithNext { a, b -> b - a }.sorted().let { it[it.size / 2] }
        // Notes ahead of the first bar line or after the last belong to bars too.
        while (lines.first() > s.first().time + 0.02) lines = listOf(lines.first() - usual) + lines
        while (lines.last() <= s.last().time + 0.02) lines = lines + (lines.last() + usual)
        var k = 0
        return lines.zipWithNext { from, to ->
            val first = k
            val hits = ArrayList<Hit>()
            while (k < s.size && s[k].time < to - 0.02) {
                for (n in s[k].notes) hits += Hit((s[k].time - from) / (to - from), n.string * 64 + if (n.has(Tech.MUTE)) 63 else n.fret)
                k++
            }
            Bar(from, to, first, k, hits)
        }
    }

    private companion object {
        val LENGTHS = intArrayOf(4, 2, 1)
        const val ALIKE = 0.8
    }
}
