package fingersonfire.explore

import fingersonfire.chart.Note
import fingersonfire.chart.Part
import fingersonfire.chart.Tech
import fingersonfire.chart.fill

/** What there is to say about a note or chord, in plain words. */
object Words {
    val STRINGS = listOf("low E", "A", "D", "G", "B", "high E")
    private val FINGERS = listOf("thumb", "first finger", "second finger", "third finger", "little finger")

    fun pitch(midi: Int) = "${Harmony.name(midi)}${midi / 12 - 1}"

    fun place(n: Note) = (if (n.fret == 0) "open ${STRINGS[n.string]} string" else "fret ${n.fret}, ${STRINGS[n.string]} string") + if (n.finger in 0..4 && n.fret > 0) ", ${FINGERS[n.finger]}" else ""

    /** How it is played, for each technique; empty for a plain picked note. */
    fun how(n: Note): List<String> = buildList {
        if (n.has(Tech.HAMMER)) add("Hammer-on: bring the finger down hard, without picking.")
        if (n.has(Tech.PULL)) add("Pull-off: pluck the string with the finger that leaves it, without picking.")
        if (n.has(Tech.TAP)) add("Tap: strike the fret with the picking hand.")
        if (n.has(Tech.PALM_MUTE)) add("Palm mute: rest the side of the picking hand on the strings at the bridge.")
        if (n.has(Tech.MUTE)) add("Dead note: touch the string without pressing, and pick.")
        if (n.has(Tech.HARMONIC)) add("Harmonic: touch the string right above the fret wire, pick, and let go.")
        if (n.has(Tech.PINCH)) add("Pinch harmonic: let the thumb brush the string just after the pick.")
        if (n.bend > 0) add("Bend: push the string until it sounds ${steps(n.bend)} higher.")
        if (n.slideTo >= 0) add("Slide to fret ${n.slideTo} without letting go.")
        else if (n.slideOff >= 0) add("Slide away towards fret ${n.slideOff} and let it fade.")
        if (n.has(Tech.VIBRATO)) add("Vibrato: rock the string evenly.")
        if (n.has(Tech.TREMOLO)) add("Tremolo: pick down and up as fast as you can, evenly.")
        if (n.has(Tech.SLAP)) add("Slap: strike the string with the side of the thumb.")
        if (n.has(Tech.POP)) add("Pop: pull the string up and let it snap back.")
        if (n.has(Tech.ACCENT)) add("Accent: play it louder than its neighbours.")
    }

    private fun steps(half: Double) = when (half) { 1.0 -> "a half step"; 2.0 -> "a whole step"; 0.5 -> "a quarter step"; 3.0 -> "one and a half steps"; else -> "%.1f half steps".fill(half) }

    /** A strike in one line: "A3" or "Am: A E A C E". */
    fun title(part: Part, k: Int): String { val s = part.strikes[k]; val names = s.notes.map { Harmony.name(part.pitch(it)) }
        return if (s.notes.size == 1) pitch(part.pitch(s.notes[0])) else (s.shape?.name?.takeIf { it.isNotBlank() }?.let { "$it  " } ?: "") + names.joinToString(" ") }

    /** Tunings with a name, in half steps from standard, low string first. */
    val TUNINGS = linkedMapOf(
        "Standard" to listOf(0, 0, 0, 0, 0, 0), "Drop D" to listOf(-2, 0, 0, 0, 0, 0), "Half step down" to List(6) { -1 }, "Whole step down" to List(6) { -2 }, "Drop C sharp" to listOf(-3, -1, -1, -1, -1, -1), "Drop C" to listOf(-4, -2, -2, -2, -2, -2),
        "DADGAD" to listOf(-2, 0, 0, 0, -2, -2), "Open G" to listOf(-2, -2, 0, 0, 0, -2), "Open D" to listOf(-2, 0, 0, -1, -2, -2), "Open E" to listOf(0, 2, 2, 1, 0, 0), "Drop B" to listOf(-5, -3, -3, -3, -3, -3), "B standard" to List(6) { -5 },
    )

    /** The name of a tuning, or its notes when it has none. */
    fun tuning(t: List<Int>, bass: Boolean): String {
        val n = if (bass) 4 else 6
        val six = List(6) { t.getOrElse(it) { 0 } }
        return TUNINGS.entries.firstOrNull { it.value.take(n) == six.take(n) }?.key ?: six.take(n).mapIndexed { s, v -> Harmony.name(v + (if (bass) Part.BASS else Part.GUITAR)[s]) }.joinToString(" ")
    }
    fun tuning(p: Part): String = Strung.of(p).name(p.info.bass)

    /** So many hundredths of a half step in words: "2 half steps", "1.4 half steps", "35 cents". */
    fun steps(cents: Int): String { val c = kotlin.math.abs(cents); return if (c < 95) "$c cents" else if (c % 100 <= 4 || c % 100 >= 96) ((c + 50) / 100).let { if (it == 1) "one half step" else "$it half steps" } else "%.1f half steps".fill(c / 100.0) }

    fun opens(p: Part) = (if (p.info.bass) Part.BASS else Part.GUITAR).mapIndexed { s, v -> v + p.info.tuning.getOrElse(s) { 0 } }
}
