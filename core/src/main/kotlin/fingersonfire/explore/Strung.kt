package fingersonfire.explore

import kotlin.math.abs
import kotlin.math.roundToInt
import fingersonfire.chart.Part
import fingersonfire.chart.PartInfo
import fingersonfire.chart.fill

/** How a guitar is tuned: every open string without the capo, low first, in hundredths of a half step, and the capo. */
data class Strung(val open: List<Int>, val capo: Int = 0) {
    fun text() = open.joinToString(" ") + "|$capo"

    /** In half steps from standard, and how far all of it lies from concert pitch. */
    private fun plain(bass: Boolean): Pair<List<Int>, Int> {
        val c = open.map { it - (it / 100.0).roundToInt() * 100 }.sorted().let { it[it.size / 2] }
        return open.mapIndexed { s, v -> ((v - c) / 100.0).roundToInt() - (if (bass) Part.BASS else Part.GUITAR)[s] } to c
    }

    fun name(bass: Boolean): String {
        val (t, c) = plain(bass)
        return Words.tuning(t, bass) + (if (abs(c) >= Change.LEAST) ", %d cents %s".fill(abs(c), if (c > 0) "high" else "low") else "") + if (capo > 0) ", capo on $capo" else ""
    }

    /** After "is" or "was last": "in Drop D", "tuned a half step down". */
    fun said(bass: Boolean) = name(bass).let { if ("step down" in it) "tuned a ${it.replaceFirstChar(Char::lowercase)}" else "in $it" }

    /** This guitar, for listening to it and for showing its neck. */
    fun info(bass: Boolean) = plain(bass).let { (t, c) -> PartInfo("free", "Free", bass, t, capo, "", null, c.toDouble()) }

    companion object {
        fun standard(bass: Boolean) = Strung((if (bass) Part.BASS else Part.GUITAR).map { it * 100 })
        fun of(p: Part) = Strung(p.opens, p.info.capo)
        fun of(t: List<Int>) = Strung(Part.GUITAR.mapIndexed { s, v -> (v + t.getOrElse(s) { 0 }) * 100 })

        /** What was kept, or null when it makes no sense. */
        fun read(s: String?): Strung? {
            val (a, b) = (s ?: return null).split('|').takeIf { it.size == 2 } ?: return null
            val o = a.split(' ').map { it.toIntOrNull() ?: return null }
            return if (o.size == 6 && o.all { it in 0..12_700 }) Strung(o, (b.toIntOrNull() ?: 0).coerceIn(0, 24)) else null
        }
    }
}

/** From the way a guitar is tuned to the way a part wants it. Only the strings the part plays count. */
class Change(val from: Strung, val to: Strung, used: Collection<Int>) {
    val used = used.sorted()
    fun by(s: Int) = to.open[s] - from.open[s]

    /** The strings that have to be changed, low first. */
    val strings = this.used.filter { abs(by(it)) >= LEAST }
    val capo = from.capo != to.capo
    val none get() = strings.isEmpty() && !capo

    /** How far the song itself would have to be moved, in hundredths of a half step, to fit the guitar as it is; null when that would not do. */
    val song: Int? = run {
        val all = this.used.map { -by(it) }
        if (capo || all.isEmpty() || all.max() - all.min() >= LEAST) return@run null
        all.average().roundToInt().takeIf { abs(it) in LEAST..FURTHEST }
    }

    /** The furthest a string would have to be tightened. */
    val up = strings.maxOfOrNull { by(it) } ?: 0

    companion object {
        /** Less than this is not worth a word. */
        const val LEAST = 12
        const val FURTHEST = 500
    }
}
