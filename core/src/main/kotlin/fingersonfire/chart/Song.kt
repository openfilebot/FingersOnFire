package fingersonfire.chart

import kotlin.math.max
import kotlin.math.roundToInt

/** Playing techniques, as bits. */
object Tech {
    const val HAMMER = 1
    const val PULL = 1 shl 1
    const val PALM_MUTE = 1 shl 2
    const val MUTE = 1 shl 3
    const val HARMONIC = 1 shl 4
    const val PINCH = 1 shl 5
    const val TAP = 1 shl 6
    const val TREMOLO = 1 shl 7
    const val SLAP = 1 shl 8
    const val POP = 1 shl 9
    const val ACCENT = 1 shl 10
    const val LINK = 1 shl 11
    const val IGNORE = 1 shl 12
    const val VIBRATO = 1 shl 13

    /** Notes that sound without a pluck of their own. */
    const val LEGATO = HAMMER or PULL or TAP
}

/** A point on a bend: seconds after the note starts, and half steps up. */
data class BendPoint(val after: Double, val steps: Double)

/** One string struck once. Strings count from 0, the lowest. Times are seconds. */
data class Note(
    val string: Int,
    val fret: Int,
    val sustain: Double = 0.0,
    val tech: Int = 0,
    val slideTo: Int = -1,
    /** A slide that trails off without a target pitch. */
    val slideOff: Int = -1,
    val bend: Double = 0.0,
    val bendCurve: List<BendPoint> = emptyList(),
    /** 1 index to 4 little finger, 0 thumb, -1 not given. */
    val finger: Int = -1,
) {
    fun has(bits: Int) = tech and bits != 0
}

/** A chord shape, low string first; -1 is a string that is not played. */
data class Shape(val name: String, val frets: List<Int>, val fingers: List<Int>)

/** Everything struck at one moment: a single note or a chord. Notes are ordered low string first. */
data class Strike(val time: Double, val notes: List<Note>, val shape: Shape? = null, val repeat: Boolean = false) {
    val end: Double get() = time + (notes.maxOfOrNull { it.sustain } ?: 0.0)
}

/** Where the fretting hand sits: [width] frets from [fret]. */
data class Hand(val start: Double, val end: Double, val fret: Int, val width: Int)

data class HeldShape(val start: Double, val end: Double, val shape: Shape, val arpeggio: Boolean)

/** [bar] is the bar number from 0 on a downbeat, -1 on other beats. */
data class Beat(val time: Double, val bar: Int)

data class Section(val name: String, val number: Int, val start: Double, val end: Double)

data class ToneChange(val time: Double, val name: String)

/** A phrase and the hardest level the chart has for it; 0 means there is only one. */
data class Phrase(val start: Double, val end: Double, val top: Int)

data class Syllable(val start: Double, val end: Double, val text: String)

data class Stem(val id: String, val name: String, val file: String, val on: Boolean)

data class PartInfo(
    val id: String,
    val name: String,
    val bass: Boolean,
    /** Half steps from standard tuning, low string first. */
    val tuning: List<Int>,
    val capo: Int,
    val file: String,
    /** Why the part cannot be played here, in words for the player; null when it can. */
    val problem: String?,
    /** How far the recording lies from concert pitch, in hundredths of a half step. */
    val cents: Double = 0.0,
)

class Part(
    val info: PartInfo,
    val length: Double,
    val strikes: List<Strike>,
    val hands: List<Hand>,
    val shapes: List<HeldShape>,
    val beats: List<Beat>,
    val sections: List<Section>,
    val tones: List<ToneChange>,
    val phrases: List<Phrase>,
) {
    val noteCount: Int get() = strikes.sumOf { it.notes.size }

    /** The strings this part plays. */
    val used: Set<Int> by lazy { strikes.flatMapTo(sortedSetOf()) { s -> s.notes.map { it.string } } }

    /** Open strings as they have to be tuned, without the capo, in hundredths of a half step. */
    val opens: List<Int> get() = (if (info.bass) BASS else GUITAR).mapIndexed { s, v -> (v + info.tuning.getOrElse(s) { 0 }) * 100 + info.cents.roundToInt() }

    /** The same fingering on a guitar tuned [by] higher, in hundredths of a half step. */
    fun moved(by: Int): Part {
        if (by == 0) return this
        val all = info.cents + by
        val half = (all / 100).roundToInt()
        return Part(info.copy(tuning = List(max(info.tuning.size, Lanes.COUNT)) { info.tuning.getOrElse(it) { 0 } + half }, cents = all - half * 100), length, strikes, hands, shapes, beats, sections, tones, phrases)
    }

    /** MIDI pitch a note starts at. Open strings sound at the capo; natural harmonics above their fret. */
    fun pitch(n: Note): Int {
        val open = (if (info.bass) BASS else GUITAR)[n.string] + info.tuning.getOrElse(n.string) { 0 }
        if (n.has(Tech.HARMONIC)) HARMONICS[n.fret - info.capo]?.let { return open + info.capo + it }
        return open + if (n.fret == 0) info.capo else n.fret
    }

    companion object {
        val GUITAR = listOf(40, 45, 50, 55, 59, 64)
        val BASS = listOf(28, 33, 38, 43, 47, 52)
        private val HARMONICS = mapOf(3 to 31, 4 to 28, 5 to 24, 7 to 19, 9 to 28, 12 to 12, 16 to 28, 19 to 19, 24 to 24)
    }
}
