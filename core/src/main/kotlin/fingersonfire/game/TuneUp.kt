package fingersonfire.game

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.roundToInt
import fingersonfire.audio.GuitarSynth
import fingersonfire.audio.Pluck
import fingersonfire.chart.Part
import fingersonfire.explore.Change
import fingersonfire.explore.Harmony
import fingersonfire.explore.Strung
import fingersonfire.explore.Words
import fingersonfire.listen.Tuned
import fingersonfire.listen.Tuner
import fingersonfire.ui.TuneScreen

/**
 * Getting the guitar from the tuning it is in to the one that is wanted: first what to do about it, then string
 * by string, then all of them once more, because one string's pull moves the others.
 *
 * Which string is meant is always known on the way, so that a string far from its note is not taken for another.
 * [part] is null for the tuner on its own, where any tuning may be chosen. With [starts], something is waiting to
 * be played as soon as the guitar is ready.
 */
internal class TuneUp(private val d: Desk, private val part: Part?, private val starts: Boolean) {
    sealed interface Out {
        object Back : Out
        /** The guitar is as the part wants it, or the player says so. */
        object Ready : Out
        /** The song should be moved by so much instead. */
        class Move(val by: Int) : Out
    }
    private enum class Step { ASK, STRING, ALL }

    private val bass = part?.info?.bass == true
    private var is_ = d.strung(bass)
    private var to = part?.let { Strung.of(it) } ?: is_.copy(capo = 0)
    private val used = part?.used ?: (0..5).toSet()
    private val shown = if (bass) max(4, (used.maxOrNull() ?: 0) + 1) else 6
    private var change = Change(is_, to, used)
    private var step = if (starts || part != null && !change.none) Step.ASK else Step.ALL
    private var left = ArrayDeque<Int>()
    private var tuner = make()
    private val done = BooleanArray(6)
    private var steady = 0
    private var last: Tuned? = null
    private var lastAt = -9.0
    private var over = -1.0
    private var hearing = false

    private fun make() = Tuner(d.rate, to.open.take(shown).map { it / 100.0 })
    private fun name(cents: Int) = Harmony.name((cents / 100.0).roundToInt())

    fun input(x: FloatArray, n: Int) = tuner.input(x, n)

    /** Begins with the strings that have to change; without any, with all of them. */
    private fun begin() {
        change = Change(is_, to, used)
        tuner = make()
        done.fill(false)
        steady = 0
        last = null
        left = ArrayDeque(change.strings)
        next()
    }

    private fun next() {
        steady = 0
        last = null
        step = if (left.isEmpty()) Step.ALL else Step.STRING
        tuner.only = left.firstOrNull() ?: -1
    }

    /** String [s] is right now. */
    private fun right(s: Int) {
        done[s] = true
        is_ = is_.copy(open = is_.open.mapIndexed { k, v -> if (k == s) to.open[k] else v })
        d.strung(bass, is_)
        d.idle.sound(CHIME, 0.35f)
    }

    /** The whole guitar is right, or is said to be. */
    private fun ready() { is_ = to; d.strung(bass, is_) }

    /** The string just finished still rings: until something new is plucked, that is not the next one. In Hz, and how loud it is. */
    private var ringing = 0.0
    private var softest = 0.0

    private fun heard(): Tuned? {
        val t = tuner.now
        if (ringing == 0.0) return t
        if (t != null && abs(1200 * kotlin.math.log2(t.hz / ringing)) < 50 && tuner.level < 1.25 * softest) { softest = min(softest, tuner.level); return null }
        ringing = 0.0
        return t
    }

    private fun listen() {
        val t = heard()
        if (t != null) { last = t; lastAt = d.seconds } else if (d.seconds - lastAt > 1.2) last = null
        // Right for a moment is not in tune yet: the needle passes the middle on its way.
        steady = if (t != null && abs(t.cents) <= CLOSE) steady + 1 else if (t != null || last == null) 0 else steady
        val s = t?.string ?: return
        if (step == Step.ALL && done[s] && abs(t.cents) > 3 * CLOSE) done[s] = false
        if (steady < HOLD || done[s] && step == Step.ALL) return
        right(s)
        steady = 0
        ringing = t.hz
        softest = tuner.level
        if (step == Step.STRING) { left.removeFirst(); if (left.isEmpty()) done.fill(false); next() }
        else if (over < 0 && used.all { done[it] || it >= shown }) over = d.seconds + 0.9
    }

    /** Another string than the one that is meant, by the way it was tuned: outside the way from the old note to the new one. */
    private fun other(t: Tuned): Int? {
        val s = t.string
        val sounds = to.open[s] + t.cents
        if (sounds > min(is_.open[s], to.open[s]) - 130 && sounds < max(is_.open[s], to.open[s]) + 130) return null
        return (0 until shown).filter { it != s && abs(is_.open[it] - sounds) < 60 }.minByOrNull { abs(is_.open[it] - sounds) }
    }

    private fun view(): TuneScreen.View {
        val t = last
        val strings = (0 until shown).map { s ->
            val by = change.by(s)
            TuneScreen.Peg(name(change.from.open[s]), name(to.open[s]), if (s !in used) "not played" else if (abs(by) < Change.LEAST) (if (step == Step.ASK) "stays" else "") else "${if (by < 0) "down" else "up"} ${short(by)}", s in change.strings, done[s], if (step == Step.STRING) s == left.first() else step == Step.ALL && t?.string == s)
        }
        val wanted = to.name(bass)
        val what = if (bass) "bass" else "guitar"
        val capo = if (!change.capo) "" else if (to.capo == 0) " Take the capo off." else " Put ${if (change.from.capo > 0) "the" else "a"} capo on fret ${to.capo}${if (change.strings.isEmpty()) "." else " once it is tuned."}"
        return when (step) {
            Step.ASK -> {
                val n = change.strings.size
                val lead = if (change.none) "Your $what was last tuned like this." else
                    "Your $what was last ${change.from.said(bass)}." + (if (n == 0) "" else if (n == 1) " One string changes." else if (n == used.size) " Every string${if (n < shown) " it plays" else ""} changes." else " $n strings change.") + capo
                val by = change.song
                val move = if (by == null) null else "The song sounds ${Words.steps(by)} ${if (by > 0) "higher" else "lower"}, at the same speed. Your $what stays as it is."
                val care = if (change.up > 200) "That is higher than most strings stand. They may break." else if (change.up >= 150) "Go up slowly: tight strings can break." else null
                TuneScreen.View("This part is ${to.said(bass)}", lead, strings, choices = TuneScreen.Choices(if (change.none) "Tune again" else if (n == 0) "It is on now".takeIf { to.capo > 0 } ?: "It is off now" else "Tune it now", move, care, move != null && (change.up > 200 || n > 0 && change.strings.all { abs(change.by(it)) < 95 })))
            }
            Step.STRING -> {
                val s = left.first()
                val by = change.by(s)
                val wrong = t?.let(::other)
                val say = when {
                    t == null -> "Play the ${Words.STRINGS[s]} string and let it ring" to 0
                    wrong != null -> "That sounds like the ${Words.STRINGS[wrong]} string. This is about the ${Words.STRINGS[s]} string" to 0
                    abs(t.cents) <= CLOSE -> "There. Hold it" to 2
                    else -> "${if (t.cents > 0) "Loosen" else "Tighten"} it: ${Words.steps(t.cents.roundToInt())} to go" to 1
                }
                TuneScreen.View("The ${Words.STRINGS[s]} string, ${if (by < 0) "down" else "up"} to ${name(to.open[s])}", "String ${change.strings.size - left.size + 1} of ${change.strings.size}. ${wanted}." + if (by > 200) " Go slowly: it may break." else "", strings, name(to.open[s]), say.first, say.second, if (wrong == null) t?.cents else null, canSkip = true)
            }
            Step.ALL -> {
                val say = when {
                    over > 0 -> "In tune" to 2
                    t == null -> "Play one string and let it ring" to 0
                    abs(t.cents) <= CLOSE -> "In tune" to 2
                    else -> (if (t.cents < 0) "Too low: tighten the string" else "Too high: loosen the string") to 1
                }
                TuneScreen.View(if (part == null) "Tuner" else wanted, if (part == null) "" else if (change.strings.isEmpty()) "Every string, one after another.$capo" else "Now each string once more: one string's pull moves the others.$capo", strings, t?.let { name(to.open[it.string]) } ?: "-", say.first, say.second, t?.cents,
                    tunings = if (part == null) Words.TUNINGS.keys.toList() else null, tuning = Words.TUNINGS.entries.firstOrNull { Strung.of(it.value).open == to.open }?.key ?: "", finish = if (starts) "Play" else null)
            }
        }
    }

    private fun short(c: Int) = abs(c).let { if (it < 95) "$it cents" else if (it % 100 in 5..95) "%.1f".format(java.util.Locale.ROOT, it / 100.0) else "${(it + 50) / 100}" }

    fun frame(): Out? {
        if (step != Step.ASK) listen()
        val v = view()
        val wish = TuneScreen().draw(d.ui, v, d.strings)
        if (over > 0 && d.seconds > over) { ready(); over = -1.0; if (starts) return Out.Ready }
        when (wish) {
            TuneScreen.Wish.Back -> return Out.Back
            TuneScreen.Wish.Tune -> if (change.strings.isEmpty() && change.capo) { ready(); return Out.Ready } else begin()
            TuneScreen.Wish.Move -> return Out.Move(change.song ?: 0)
            TuneScreen.Wish.Already, TuneScreen.Wish.Finish -> { ready(); return Out.Ready }
            TuneScreen.Wish.Skip -> { left.removeFirst(); next() }
            TuneScreen.Wish.Hear -> hear()
            is TuneScreen.Wish.To -> { to = Strung.of(Words.TUNINGS.getValue(wish.name)); begin() }
            is TuneScreen.Wish.String -> if (step == Step.ALL) { left = ArrayDeque(listOf(wish.k)); next() }
            null -> {}
        }
        return null
    }

    /** The note that is wanted, on the built-in guitar. */
    private fun hear() {
        val s = left.firstOrNull() ?: last?.string ?: return
        if (hearing) return
        hearing = true
        d.away(null, { GuitarSynth(d.rate, 5).render(listOf(Pluck(0.0, s, to.open[s] / 100.0, 2.4)), 2.5) }) { d.idle.sound(it, 0.6f); hearing = false }
    }

    private val CHIME = FloatArray(d.rate / 3) { i -> val t = i.toDouble() / d.rate; (listOf(880.0, 1320.0).withIndex().sumOf { (k, hz) -> if (t < k * 0.07) 0.0 else sin(2 * PI * hz * (t - k * 0.07)) * exp(-(t - k * 0.07) * 14) } * 0.35).toFloat() }

    private companion object {
        /** In tune, in hundredths of a half step, for so many frames. */
        const val CLOSE = 4.0
        const val HOLD = 22
    }
}
