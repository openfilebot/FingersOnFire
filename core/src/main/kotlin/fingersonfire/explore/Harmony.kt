package fingersonfire.explore

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import fingersonfire.chart.Lanes
import fingersonfire.chart.Part
import fingersonfire.chart.Tech

private val NAMES = arrayOf("C", "C#", "D", "Eb", "E", "F", "F#", "G", "Ab", "A", "Bb", "B")

data class Key(val root: Int, val minor: Boolean) {
    val name get() = NAMES[root] + if (minor) " minor" else " major"
    /** Pitch classes of its scale. */
    val scale: Set<Int> = (if (minor) listOf(0, 2, 3, 5, 7, 8, 10) else listOf(0, 2, 4, 5, 7, 9, 11)).map { (it + root) % 12 }.toSet()
}

data class Chord(val root: Int, val kind: Kind) {
    enum class Kind(val label: String, vararg steps: Int) {
        MAJOR("", 0, 4, 7), MINOR("m", 0, 3, 7), FIFTH("5", 0, 7), SEVENTH("7", 0, 4, 7, 10), MINOR7("m7", 0, 3, 7, 10), MAJOR7("maj7", 0, 4, 7, 11), SUS4("sus4", 0, 5, 7), SUS2("sus2", 0, 2, 7), DIM("dim", 0, 3, 6);
        val steps = steps.toList()
    }
    val name get() = NAMES[root] + kind.label
    val notes: Set<Int> = kind.steps.map { (it + root) % 12 }.toSet()
}

/** How a note sits with what is sounding now. */
enum class Fit { ROOT, CHORD, SCALE, TENSION }

/**
 * The key and chords of a song, worked out from every part's notes. It is what makes "the notes that fit now"
 * possible: a chart says what to play, not what else would work.
 */
class Harmony(parts: List<Part>) {
    private class Sound(val from: Double, val to: Double, val pitch: Int)

    private val sounds = parts.flatMap { p ->
        p.strikes.flatMapIndexed { k, s ->
            val next = p.strikes.getOrNull(k + 1)?.time ?: (s.time + 1)
            s.notes.filter { !it.has(Tech.MUTE) }.map { n -> Sound(s.time, s.time + max(n.sustain, min(1.2, next - s.time)), p.pitch(n)) }
        }
    }.sortedBy { it.from }
    private val bars: List<Double> = parts.firstOrNull { p -> p.beats.count { it.bar >= 0 } > 1 }?.beats?.filter { it.bar >= 0 }?.groupBy { it.bar }?.values?.map { it.first().time }?.sorted()
        ?: generateSequence(0.0) { it + 2 }.takeWhile { it < (sounds.maxOfOrNull { s -> s.to } ?: 0.0) + 2 }.toList()

    private class Stretch(val from: Double, val to: Double, val chord: Chord?)
    private val chords: List<Stretch>
    val key: Key?

    init {
        // Chords change on half bars at the quickest; equal neighbours are one.
        val halves = bars.zipWithNext { a, b -> listOf(a, (a + b) / 2) }.flatten() + listOfNotNull(bars.lastOrNull())
        val out = ArrayList<Stretch>()
        for ((a, b) in halves.zipWithNext()) {
            val c = chordOf(weights(a - 0.03, b - 0.03), lowest(a, b))
            val last = out.lastOrNull()
            if (last != null && (last.chord == c || c == null)) out[out.size - 1] = Stretch(last.from, b, last.chord) else out += Stretch(a, b, c)
        }
        chords = out
        key = keyOf(weights(Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY))?.let(::home)
    }

    /**
     * A major key and its relative minor have the same notes. Which one it is shows in the chord that feels like
     * home: the one the song begins on, ends on and stays on longest.
     */
    private fun home(k: Key): Key {
        val other = if (k.minor) Key((k.root + 3) % 12, false) else Key((k.root + 9) % 12, true)
        val named = chords.filter { it.chord != null }
        if (named.isEmpty()) return k
        val all = named.sumOf { it.to - it.from }
        fun pull(x: Key): Double {
            fun fits(c: Chord?) = c != null && c.root == x.root && (c.kind == Chord.Kind.FIFTH || x.minor == (c.kind == Chord.Kind.MINOR || c.kind == Chord.Kind.MINOR7))
            return (if (fits(named.first().chord)) 0.5 else 0.0) + (if (fits(named.last().chord)) 0.4 else 0.0) + named.filter { fits(it.chord) }.sumOf { it.to - it.from } / all
        }
        return if (pull(other) > pull(k) + 0.15) other else k
    }

    fun chordAt(t: Double): Chord? = chords.lastOrNull { it.from <= t + 0.02 }?.chord

    /** The chord after the one at [t], and when it comes. */
    fun nextChord(t: Double): Pair<Double, Chord>? = chords.firstOrNull { it.from > t + 0.02 && it.chord != null && it.chord != chordAt(t) }?.let { it.from to it.chord!! }

    fun fit(pitch: Int, t: Double): Fit {
        val p = Math.floorMod(pitch, 12)
        val c = chordAt(t)
        return when {
            c != null && p == c.root -> Fit.ROOT
            c != null && p in c.notes -> Fit.CHORD
            key != null && p in key.scale -> Fit.SCALE
            else -> Fit.TENSION
        }
    }

    private fun weights(a: Double, b: Double): DoubleArray {
        val w = DoubleArray(12)
        for (s in sounds) { if (s.from >= b) break; val d = min(b, s.to) - max(a, s.from); if (d > 0) w[Math.floorMod(s.pitch, 12)] += min(d, 1.5) }
        return w
    }

    private fun lowest(a: Double, b: Double): Int? = sounds.filter { it.from >= a - 0.03 && it.from < b - 0.03 }.minByOrNull { it.pitch * 100 + ((it.from - a) * 10).toInt() }?.let { Math.floorMod(it.pitch, 12) }

    companion object {
        // How much each step belongs to a key, from listening tests by Krumhansl and Kessler.
        private val MAJOR = doubleArrayOf(6.35, 2.23, 3.48, 2.33, 4.38, 4.09, 2.52, 5.19, 2.39, 3.66, 2.29, 2.88)
        private val MINOR = doubleArrayOf(6.33, 2.68, 3.52, 5.38, 2.60, 3.53, 2.54, 4.75, 3.98, 2.69, 3.34, 3.17)

        internal fun keyOf(w: DoubleArray): Key? {
            if (w.sum() <= 0) return null
            fun like(profile: DoubleArray, root: Int): Double {
                val mw = w.average(); val mp = profile.average()
                var xy = 0.0; var xx = 0.0; var yy = 0.0
                for (k in 0..11) { val x = w[(k + root) % 12] - mw; val y = profile[k] - mp; xy += x * y; xx += x * x; yy += y * y }
                return if (xx == 0.0) 0.0 else xy / sqrt(xx * yy)
            }
            return (0..11).flatMap { r -> listOf(Key(r, false) to like(MAJOR, r), Key(r, true) to like(MINOR, r)) }.maxByOrNull { it.second }!!.first
        }

        /** The chord that explains most of the sound with least that is missing; the bass has a say in the root. */
        internal fun chordOf(w: DoubleArray, bass: Int?): Chord? {
            val total = w.sum()
            if (total <= 0) return null
            var best: Chord? = null
            var top = 0.45
            for (r in 0..11) for (k in Chord.Kind.entries) {
                val c = Chord(r, k)
                val inside = c.notes.sumOf { w[it] } / total
                val there = c.notes.count { w[it] > 0.06 * total }.toDouble() / c.notes.size
                val s = inside * 0.62 + there * 0.38 - 0.035 * c.notes.size + (if (bass == r) 0.10 else 0.0) + 0.08 * w[r] / total
                if (s > top) { top = s; best = c }
            }
            return best
        }

        fun name(pitch: Int) = NAMES[Math.floorMod(pitch, 12)]
    }
}

/** A place on the neck: string from 0, the lowest, and fret. */
data class Spot(val string: Int, val fret: Int)

/** Finds where on the neck to play given pitches with the least movement of the hand. */
class Fretting(private val opens: List<Int>, private val frets: Int = 22) {
    /**
     * A spot for every pitch of every strike, or null where a strike cannot be played. [near] asks for hands
     * about that fret, to find other places for a phrase.
     */
    fun place(strikes: List<Pair<Double, List<Int>>>, near: Int? = null): List<List<Spot>?> {
        val options = strikes.map { (_, p) -> ways(p) }
        // The cheapest path through the ways of each strike: hand movement matters more the less time there is.
        val cost = options.map { DoubleArray(it.size) }
        val from = options.map { IntArray(it.size) { -1 } }
        var last = -1
        for (i in options.indices) {
            if (options[i].isEmpty()) continue
            for (j in options[i].indices) {
                val w = options[i][j]
                var own = strain(w) + if (near != null) kotlin.math.abs(hand(w, near) - near) * 1.5 + w.count { it.fret == 0 } * (if (near > 4) 15 else 0) else hand(w, 3) * 0.05
                if (last >= 0) {
                    val time = max(0.08, strikes[i].first - strikes[last].first)
                    var least = Double.MAX_VALUE
                    for (k in options[last].indices) {
                        val move = kotlin.math.abs(hand(w, hand(options[last][k], 3)) - hand(options[last][k], hand(w, 3)))
                        val c = cost[last][k] + max(0, move - 1) * (0.6 + 0.25 / time)
                        if (c < least) { least = c; from[i][j] = k }
                    }
                    own += least
                }
                cost[i][j] = own
            }
            last = i
        }
        val out = arrayOfNulls<List<Spot>>(strikes.size)
        var i = last
        var j = if (last >= 0) cost[last].indices.minByOrNull { cost[last][it] }!! else -1
        while (i >= 0 && j >= 0) {
            out[i] = options[i][j]
            j = from[i][j]
            do i-- while (i >= 0 && options[i].isEmpty())
        }
        return out.toList()
    }

    private fun hand(w: List<Spot>, open: Int) = w.filter { it.fret > 0 }.minOfOrNull { it.fret } ?: open
    private fun strain(w: List<Spot>): Double { val f = w.map { it.fret }.filter { it > 0 }; return if (f.isEmpty()) 0.0 else (f.max() - f.min()) * 0.5 + f.average() * 0.02 }

    private fun ways(pitches: List<Int>): List<List<Spot>> {
        val sorted = pitches.distinct().sorted()
        if (sorted.isEmpty() || sorted.size > Lanes.COUNT) return emptyList()
        val out = ArrayList<List<Spot>>()
        fun next(i: Int, string: Int, so: List<Spot>) {
            if (out.size > 60) return
            if (i == sorted.size) { out += so; return }
            for (s in string until Lanes.COUNT) {
                val f = sorted[i] - opens[s]
                if (f !in 0..frets) continue
                val used = (so.map { it.fret } + f).filter { it > 0 }
                if (used.isNotEmpty() && used.max() - used.min() > 4) continue
                next(i + 1, s + 1, so + Spot(s, f))
            }
        }
        next(0, 0, emptyList())
        return out
    }
}
