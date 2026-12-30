package fingersonfire.game

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import fingersonfire.audio.GuitarSynth
import fingersonfire.audio.Pluck
import fingersonfire.chart.Part
import fingersonfire.explore.Change
import fingersonfire.explore.Harmony
import fingersonfire.explore.Strung
import fingersonfire.explore.Words
import fingersonfire.listen.Tuned
import fingersonfire.listen.Tuner
import fingersonfire.scene.Screen
import fingersonfire.ui.TuneScreen

/**
 * Getting in tune, one way for every case: each open string in turn, the low one first, to whatever is wanted. The
 * next is asked for only when this one is right. When the tuning had to change, all are gone through once more,
 * because one string's pull moves the others.
 *
 * [part] is what is about to be played, or null to keep the tuning the guitar is in. With [starts], something is
 * waiting to be played as soon as the guitar is ready. With neither, this is the tuner on its own, where any tuning
 * may be chosen.
 *
 * As a step of the cable setup it is named by [step], may be skipped, and is brought to [wanted].
 */
internal class TuneUp(private val d: Desk, val bass: Boolean, private val part: Part?, private val starts: Boolean, private val step: String? = null, wanted: Strung? = null) {
    sealed interface Out {
        object Back : Out
        object Skip : Out
        /** Every string has been heard in tune. */
        object Ready : Out
        /** The song should be moved by so much instead. */
        class Move(val by: Int) : Out
    }

    private val free = part == null && !starts
    private val used = part?.used ?: (0..5).toSet()
    private val count = if (bass) max(4, (part?.used?.maxOrNull() ?: 0) + 1) else 6
    private var is_ = d.strung(bass)
    private var to = wanted ?: part?.let { Strung.of(it) } ?: if (free) is_.copy(capo = 0) else is_
    /** Every string is gone through, so what changes counts all of them; moving the song only those it plays. */
    private var change = Change(is_, to, (0 until count).toList())
    private var movable = Change(is_, to, used).song
    private val done = BooleanArray(count)
    private var current = 0
    private var again = false
    private var tuner = make()
    private var steady = 0
    private var last: Tuned? = null
    private var lastAt = -9.0
    private var over = -1.0
    private var hearing = false
    /** Every string has been right, in this visit. */
    var verified = false
        private set
    /** The string just finished still rings: until something new is plucked, that is not the next one. In Hz, and how loud it is. */
    private var ringing = 0.0
    private var softest = 0.0

    /** A string as it sounds when open, with the capo where it belongs. */
    private fun sounds(s: Strung, k: Int) = s.open[k] + s.capo * 100
    private fun name(cents: Int) = Harmony.name((cents / 100.0).roundToInt())
    private fun make() = Tuner(d.rate, List(count) { sounds(to, it) / 100.0 }).also { it.only = 0 }

    fun input(x: FloatArray, n: Int) = tuner.input(x, n)

    private fun ask(k: Int) {
        current = k
        steady = 0
        last = null
        if (k >= 0) tuner.only = k
    }

    private fun restart(wanted: Strung) {
        to = wanted
        change = Change(is_, to, (0 until count).toList())
        movable = Change(is_, to, used).song
        done.fill(false)
        again = false
        over = -1.0
        ringing = 0.0
        tuner = make()
        ask(0)
    }

    private fun heard(): Tuned? {
        val t = tuner.now
        if (ringing == 0.0) return t
        if (t != null && abs(1200 * log2(t.hz / ringing)) < 50 && tuner.level < 1.25 * softest) { softest = min(softest, tuner.level); return null }
        ringing = 0.0
        return t
    }

    private fun listen() {
        // A reading from before the input was lost says nothing about the guitar now.
        if (!d.host.cableReady) { last = null; steady = 0; tuner.only = current; return }
        val t = heard()
        if (t != null) { last = t; lastAt = d.seconds } else if (d.seconds - lastAt > 1.2) last = null
        // Right for a moment is not in tune yet: the needle passes the middle on its way.
        steady = if (t != null && abs(t.cents) <= CLOSE) steady + 1 else if (t != null || last == null) 0 else steady
        if (t == null || steady < HOLD) return
        ringing = t.hz
        softest = tuner.level
        done[current] = true
        is_ = Strung(is_.open.mapIndexed { k, v -> if (k == current) to.open[k] else v }, to.capo)
        d.strung(bass, is_)
        d.idle.sound(CHIME, 0.35f)
        var next = done.indexOfFirst { !it }
        if (next < 0 && !again && change.strings.isNotEmpty()) { again = true; done.fill(false); next = 0 }
        ask(next)
        if (next < 0) { verified = true; if (!free) over = d.seconds + 0.9 }
    }

    /** Another string than the one that is meant: outside the way from the old note to the new one, and close to where that other one stands. */
    private fun other(t: Tuned): Int? {
        val heard = sounds(to, current) + t.cents
        val a = sounds(is_, current)
        val b = sounds(to, current)
        if (heard > min(a, b) - 130 && heard < max(a, b) + 130) return null
        return (0 until count).filter { it != current && abs(sounds(is_, it) - heard) < 60 }.minByOrNull { abs(sounds(is_, it) - heard) }
    }

    private fun lead(): String {
        val what = if (bass) "bass" else "guitar"
        val words = ArrayList<String>()
        if (part != null) words += "This part is ${to.said(bass)}."
        if (step != null) words += "This is standard tuning."
        if (!change.none) words += "Your $what was last ${change.from.said(bass)}."
        if (change.capo) words += if (to.capo == 0) "Take the capo off." else "Put a capo on fret ${to.capo}."
        if (change.up > 200) words += "That is higher than most strings stand. They may break." else if (change.up >= 150) words += "Go up slowly: tight strings can break."
        if (again) words += "Once more: one string's pull moves the others."
        if (current >= 0) words += "String ${current + 1} of $count."
        return words.joinToString(" ")
    }

    private fun view(): TuneScreen.View {
        val t = last
        val wrong = if (current < 0) null else t?.let(::other)
        val string = if (current < 0) "" else Words.STRINGS[current]
        val title = when {
            current < 0 -> if (starts && step == null) "Ready to play" else "In tune"
            name(to.open[current]) == name(Strung.standard(bass).open[current]) -> "Play the open $string string"
            else -> "Tune the $string string to ${name(sounds(to, current))}"
        }
        val say = when {
            current < 0 -> "Every string is in tune" to 2
            !d.host.cableReady -> d.host.cable to 0
            t == null -> "Pluck it and let it ring" to 0
            wrong != null -> "That sounds like the ${Words.STRINGS[wrong]} string. This is about the $string string" to 0
            abs(t.cents) <= CLOSE -> "There. Hold it" to 2
            else -> "${if (t.cents > 0) "Loosen" else "Tighten"} it: ${Words.steps(t.cents.roundToInt())} to go" to 1
        }
        // Only while nothing has been touched.
        val by = movable.takeIf { part != null && !again && done.none { it } }
        val move = by?.let { "The song sounds ${Words.steps(it)} ${if (it > 0) "higher" else "lower"}, at the same speed. Your ${if (bass) "bass" else "guitar"} stays as it is." }
        return TuneScreen.View(
            title, lead(), List(count) { name(sounds(to, it)) }, List(count) { Words.STRINGS[it] }, current, done.toList(),
            say.first, say.second, if (current < 0 || wrong != null) null else t?.cents, move,
            if (free) Words.TUNINGS.keys.toList() else null, Words.TUNINGS.entries.firstOrNull { Strung.of(it.value).open == to.open }?.key ?: "", step,
        )
    }

    fun frame(): Out? {
        if (current >= 0) listen()
        when (val wish = TuneScreen().draw(d.ui, view(), d.strings, d.neck == Screen.Neck.FRETS_LOW_BELOW, d.settings.leftHanded)) {
            TuneScreen.Wish.Back -> return Out.Back
            TuneScreen.Wish.Skip -> return Out.Skip
            TuneScreen.Wish.Move -> return Out.Move(movable ?: 0)
            TuneScreen.Wish.Hear -> hear()
            is TuneScreen.Wish.To -> restart(Strung.of(Words.TUNINGS.getValue(wish.name)))
            null -> {}
        }
        return if (over > 0 && d.seconds > over) Out.Ready else null
    }

    /** The note that is wanted, on the built-in guitar. */
    private fun hear() {
        val s = current
        if (hearing || s < 0) return
        hearing = true
        val pitch = sounds(to, s) / 100.0
        d.away(null, { GuitarSynth(d.rate, 5).render(listOf(Pluck(0.0, s, pitch, 2.4)), 2.5) }) { d.idle.sound(it, 0.6f); hearing = false }
    }

    private val CHIME = FloatArray(d.rate / 3) { i -> val t = i.toDouble() / d.rate; (listOf(880.0, 1320.0).withIndex().sumOf { (k, hz) -> if (t < k * 0.07) 0.0 else sin(2 * PI * hz * (t - k * 0.07)) * exp(-(t - k * 0.07) * 14) } * 0.35).toFloat() }

    private companion object {
        /** In tune, in hundredths of a half step, for so many frames. */
        const val CLOSE = 4.0
        const val HOLD = 22
    }
}
