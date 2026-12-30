package fingersonfire.explore

import kotlin.math.max
import fingersonfire.chart.Hand
import fingersonfire.chart.Note
import fingersonfire.chart.Part
import fingersonfire.chart.Tech

/** The same phrase, played about another fret. [part] is the whole part with that stretch changed. */
class Place(val fret: Int, val part: Part)

/** Finds other places on the neck where a phrase can be played. Every pitch and every moment stays. */
object Elsewhere {
    private val ABOUT = listOf(1, 3, 5, 7, 9, 12, 15)

    /** From strike [from] until [end]; the one the chart has is not among them. */
    fun of(part: Part, from: Int, end: Int): List<Place> {
        val strikes = part.strikes.subList(from, end)
        if (strikes.isEmpty()) return emptyList()
        val opens = (if (part.info.bass) Part.BASS else Part.GUITAR).mapIndexed { s, p -> p + part.info.tuning.getOrElse(s) { 0 } + part.info.capo }
        // A harmonic lives where it is, and what is muted has no pitch to keep.
        fun fixed(n: Note) = n.has(Tech.HARMONIC or Tech.PINCH or Tech.MUTE)
        val movable = strikes.map { s -> s.notes.none(::fixed) }
        val wanted = strikes.mapIndexedNotNull { k, s -> if (movable[k]) s.time to s.notes.map { part.pitch(it) } else null }
        if (wanted.isEmpty()) return emptyList()
        val seen = hashSetOf(strikes.map { s -> s.notes.map { it.string to it.fret } })
        val out = ArrayList<Place>()
        for (near in ABOUT) {
            val spots = Fretting(opens).place(wanted, near).iterator()
            val moved = strikes.mapIndexed { k, s ->
                val w = (if (movable[k]) spots.next() else null) ?: return@mapIndexed s
                val byPitch = s.notes.sortedBy { part.pitch(it) }
                if (w.size != byPitch.size) return@mapIndexed s
                val notes = w.zip(byPitch) { spot, n ->
                    // Frets are counted from the nut, also with a capo on.
                    val fret = if (spot.fret == 0) 0 else spot.fret + part.info.capo
                    val by = fret - n.fret
                    n.copy(string = spot.string, fret = fret, slideTo = if (n.slideTo >= 0) max(0, n.slideTo + by) else -1, slideOff = if (n.slideOff >= 0) max(0, n.slideOff + by) else -1, finger = -1)
                }
                s.copy(notes = notes.sortedBy { it.string }, shape = null)
            }
            if (!seen.add(moved.map { s -> s.notes.map { it.string to it.fret } })) continue
            val a = strikes.first().time - 0.02
            val b = part.strikes.getOrNull(end)?.time ?: part.length
            val hands = part.hands.mapNotNull { h -> if (h.end <= a || h.start >= b) h else if (h.start < a) h.copy(end = a) else null } + hands(moved, b) + listOfNotNull(part.hands.lastOrNull { it.start < b && it.end > b }?.copy(start = b))
            out += Place(near, Part(part.info, part.length, part.strikes.subList(0, from) + moved + part.strikes.subList(end, part.strikes.size), hands.sortedBy { it.start }, part.shapes.filter { it.end <= a || it.start >= b }, part.beats, part.sections, part.tones, part.phrases))
        }
        return out
    }
}

/** Where the hand must sit for these strikes: it moves only when a fret is out of reach. */
internal fun hands(s: List<fingersonfire.chart.Strike>, length: Double): List<Hand> {
    val out = ArrayList<Hand>()
    for (one in s) {
        val f = one.notes.map { it.fret }.filter { it > 0 }
        if (f.isEmpty()) continue
        val h = out.lastOrNull()
        if (h != null && f.min() >= h.fret && f.max() < h.fret + h.width) continue
        if (h != null) out[out.size - 1] = h.copy(end = one.time)
        out += Hand(one.time, length, max(1, f.min()), max(4, f.max() - f.min() + 1))
    }
    return out
}
