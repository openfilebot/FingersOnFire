package fingersonfire.practice

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import fingersonfire.chart.Part
import fingersonfire.chart.Strike
import fingersonfire.chart.Tech

/**
 * Makes a part easier by leaving notes out, for charts that have no easier levels of their own. What stays
 * is what carries the tune: strikes on the beat and long ones first. Every bar keeps its share, so a hard
 * passage gets no harder than the rest, and chords thin out to their lowest notes.
 */
object Easier {
    /** [share] of the strikes, from 0 to 1. */
    fun of(part: Part, share: Double): Part {
        if (share >= 0.999 || part.strikes.isEmpty()) return part
        val bars = part.beats.filter { it.bar >= 0 }.map { it.time }.ifEmpty { listOf(0.0) }
        fun bar(t: Double) = bars.indexOfLast { it <= t + 0.02 }
        val worth = part.strikes.map { s ->
            val k = part.beats.indexOfLast { it.time <= s.time + 0.02 }
            val beat = part.beats.getOrNull(k)
            val next = part.beats.getOrNull(k + 1)
            // How strong the moment is: the bar's first beat, other beats, halves, then what lies between.
            val at = if (beat == null || next == null) 0.0 else (s.time - beat.time) / (next.time - beat.time)
            val strong = if (at < 0.06 || at > 0.94) (if (beat?.bar ?: -1 >= 0 && at < 0.06) 1.0 else 0.75) else if (abs(at - 0.5) < 0.06) 0.45 else 0.15
            strong + 0.4 * (s.notes.maxOf { it.sustain }).coerceAtMost(1.0) + (if (s.notes.size > 1) 0.1 else 0.0) - (if (s.notes.all { it.has(Tech.LEGATO) }) 0.3 else 0.0)
        }
        val keep = BooleanArray(part.strikes.size)
        for (group in part.strikes.indices.groupBy { bar(part.strikes[it].time) }.values)
            for (k in group.sortedByDescending { worth[it] }.take(max(1, (group.size * share).roundToInt()))) keep[k] = true
        val notes = if (share < 0.35) 1 else if (share < 0.7) 2 else 6
        val out = ArrayList<Strike>()
        part.strikes.forEachIndexed { k, s ->
            if (!keep[k]) return@forEachIndexed
            val before = keep.getOrElse(k - 1) { false }
            val left = s.notes.take(notes).map { n ->
                // A hammer-on needs the note it comes from.
                val tech = if (!before) n.tech and (Tech.LEGATO or Tech.LINK).inv() else n.tech and Tech.LINK.inv()
                n.copy(tech = tech)
            }
            out += s.copy(notes = left, shape = if (left.size == s.notes.size) s.shape else null)
        }
        return Part(part.info, part.length, out, part.hands, part.shapes, part.beats, part.sections, part.tones, part.phrases)
    }
}
