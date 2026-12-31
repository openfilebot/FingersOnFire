package fingersonfire.game

import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh
import fingersonfire.audio.*
import fingersonfire.chart.*
import fingersonfire.explore.hands
import fingersonfire.practice.Easier

/**
 * "Night Drive", a song that comes with the game, so that it can be played without an account. It is written
 * here, bar by bar, and its sound is made when it is opened: drums and keys, bass, rhythm and lead guitar,
 * each its own stem.
 */
object NightDrive {
    const val ID = "night-drive"
    const val TITLE = "Night Drive"
    const val ARTIST = "FingersOnFire"
    private const val BPM = 112.0
    private const val STEP = 60 / BPM / 4
    private const val BAR = STEP * 16
    /** Silence ahead of the first bar. */
    private const val START = 1.0

    // A bar holds sixteen steps. A note is step/string/fret/length and its techniques: h hammer-on, p pull-off,
    // s slide to the next note's fret, b bend by a whole step, v vibrato, m palm mute, x dead, o harmonic.
    private const val RIFF_1 = "0/2/7/2 2/3/5/2 4/3/7/4v 8/3/5/2 10/2/7/2 12/2/5/2 14/2/7/2"
    private const val RIFF_2 = "0/2/7/6v 8/2/5/1 9/2/7/1h 10/3/5/2 12/2/7/4"
    private const val RIFF_3 = "0/3/5/2 2/3/7/2 4/4/5/4v 8/4/8/2 10/4/5/2 12/3/7/2 14/3/5/2"
    private const val RIFF_4 = "0/3/7/4b 4/3/5/2 6/2/7/2 8/2/5/6v"
    private const val PICK_AM = "0/1/7/2 2/2/7/2 4/3/5/2 6/4/5/2 8/3/5/2 10/2/7/2 12/3/5/2 14/2/7/2"
    private const val PICK_F = "0/2/3/2 2/3/2/2 4/4/1/2 6/5/1/2 8/4/1/2 10/3/2/2 12/4/1/2 14/3/2/2"
    private const val PICK_G = "0/2/5/2 2/3/4/2 4/4/3/2 6/5/3/2 8/4/3/2 10/3/4/2 12/4/3/2 14/3/4/2"
    private const val TUNE_F = "0/5/8/6 6/5/5/2 8/5/5/6v 14/5/7/2s8"
    private const val TUNE_C = "0/5/8/4 4/5/7/2 6/5/5/2 8/4/8/8v"
    private const val TUNE_G = "0/5/7/6 6/5/5/2 8/4/8/4 12/4/5/4"
    private const val TUNE_AM = "0/5/5/10v 12/3/5/2 14/3/7/2"
    private const val SOLO_1 = "0/4/8/4b 4/5/5/2 6/4/8/2 8/4/5/2 10/3/7/2 12/3/5/1 13/3/7/1h 14/3/5/1p 15/2/7/1"
    private const val SOLO_2 = "0/3/7/4b 4/4/5/2 6/3/7/2 8/3/5/2 10/2/7/2 12/2/5/2 14/2/7/2"
    private const val SOLO_3 = "0/5/8/2 2/5/5/2 4/4/8/2 6/4/5/2 8/5/8/2 10/5/5/2 12/4/8/2 14/4/5/2"
    private const val SOLO_4 = "0/5/10/4b 4/5/10/2 6/5/7/2 8/4/8/4 12/4/5/4v"
    private const val SOLO_5 = "0/1/12/4o 4/2/12/4o 8/3/12/4o 12/4/12/4o"
    private const val SOLO_6 = "0/3/7/1 1/3/5/1p 2/2/7/1 3/3/5/1 4/3/7/1 5/3/5/1p 6/2/7/1 7/3/5/1 8/3/7/1 9/3/5/1p 10/2/7/1 11/2/5/1 12/2/7/4v"

    private enum class C(val label: String, val notes: String, val bass: Pair<Int, Int>, val pitch: Int, val minor: Boolean) {
        AM("A5", "0/5 1/7 2/7", 0 to 5, 45, true), F("F5", "0/1 1/3 2/3", 0 to 1, 41, false), CC("C5", "1/3 2/5 3/5", 1 to 3, 48, false), G("G5", "0/3 1/5 2/5", 0 to 3, 43, false), DM("D5", "1/5 2/7 3/7", 1 to 5, 50, true)
    }
    private enum class Feel { QUIET, VERSE, CHORUS, SOLO }
    private class Bar(val chord: C, val lead: String, val feel: Feel)
    private class Block(val name: String, val bars: List<Bar>)

    private fun block(name: String, feel: Feel, vararg bars: Pair<C, String>) = Block(name, bars.map { Bar(it.first, it.second, feel) })
    private val INTRO = block("intro", Feel.QUIET, C.AM to RIFF_1, C.AM to RIFF_2, C.F to RIFF_3, C.G to RIFF_4)
    private val VERSE = block("verse", Feel.VERSE, C.AM to PICK_AM, C.AM to PICK_AM, C.F to PICK_F, C.G to PICK_G, C.AM to PICK_AM, C.AM to RIFF_2, C.F to PICK_F, C.G to RIFF_4)
    private val CHORUS = block("chorus", Feel.CHORUS, C.F to TUNE_F, C.CC to TUNE_C, C.G to TUNE_G, C.AM to TUNE_AM, C.F to TUNE_F, C.CC to TUNE_C, C.G to TUNE_G, C.AM to RIFF_2)
    private val SOLO = block("solo", Feel.SOLO, C.AM to SOLO_1, C.F to SOLO_2, C.CC to SOLO_3, C.G to SOLO_4, C.AM to SOLO_1, C.F to SOLO_2, C.DM to SOLO_6, C.G to SOLO_5)
    private val OUTRO = block("outro", Feel.QUIET, C.AM to RIFF_1, C.AM to RIFF_2, C.F to RIFF_3, C.AM to "0/2/7/16v")
    private val SONG = listOf(INTRO, VERSE, CHORUS, VERSE, CHORUS, SOLO, CHORUS, OUTRO)
    private val BARS = SONG.flatMap { it.bars }
    val LENGTH = START + BARS.size * BAR + 2.0

    private fun time(bar: Int, step: Int) = START + bar * BAR + step * STEP

    private fun notes(bar: Int, s: String): List<Strike> = s.split(' ').map { n ->
        val f = n.split('/')
        val step = f[0].toInt()
        val long = f[3].takeWhile { it.isDigit() }.toInt()
        val how = f[3].dropWhile { it.isDigit() }
        val slide = how.substringAfter('s', "").toIntOrNull() ?: -1
        var tech = 0
        if ('h' in how) tech = tech or Tech.HAMMER
        if ('p' in how) tech = tech or Tech.PULL
        if ('v' in how) tech = tech or Tech.VIBRATO
        if ('m' in how) tech = tech or Tech.PALM_MUTE
        if ('x' in how) tech = tech or Tech.MUTE
        if ('o' in how) tech = tech or Tech.HARMONIC
        val fret = f[2].toInt()
        Strike(time(bar, step), listOf(Note(f[1].toInt(), fret, if (long > 2 || slide >= 0) long * STEP * 0.92 else 0.0, tech, slide, bend = if ('b' in how) 2.0 else 0.0, finger = if (fret in 5..8) fret - 4 else -1)))
    }

    private fun lead() = BARS.flatMapIndexed { b, bar -> notes(b, bar.lead) }

    private fun rhythm() = BARS.flatMapIndexed { b, bar ->
        val c = bar.chord
        val shape = c.notes.split(' ').map { it.split('/').let { (s, f) -> s.toInt() to f.toInt() } }
        fun chord(step: Int, long: Int, again: Boolean = false, tech: Int = 0) = Strike(time(b, step), shape.mapIndexed { k, (s, f) -> Note(s, f, if (long > 2) long * STEP * 0.92 else 0.0, tech, finger = if (k == 0) 1 else k + 2) },
            Shape(c.label, List(6) { s -> shape.firstOrNull { it.first == s }?.second ?: -1 }, List(6) { -1 }), again)
        fun chug(step: Int) = Strike(time(b, step), listOf(Note(shape[0].first, shape[0].second, 0.0, Tech.PALM_MUTE, finger = 1)))
        when (bar.feel) {
            Feel.QUIET -> listOf(chord(0, 16))
            Feel.VERSE -> listOf(chord(0, 2), chug(2), chug(4), chug(6), chord(8, 2, true), chug(10), chug(12), chug(14))
            Feel.CHORUS -> listOf(chord(0, 6), chord(6, 2, true), chord(8, 4, true), chord(12, 2, true), chord(14, 2, true))
            Feel.SOLO -> listOf(chord(0, 4), chord(4, 1, true, Tech.MUTE), chug(6), chord(8, 4, true), chord(12, 1, true, Tech.MUTE), chord(14, 2, true))
        }
    }

    private fun bass() = BARS.flatMapIndexed { b, bar ->
        val (s, f) = bar.chord.bass
        fun one(step: Int, string: Int, fret: Int, long: Int = 2) = Strike(time(b, step), listOf(Note(string, fret, if (long > 2) long * STEP * 0.92 else 0.0)))
        val next = BARS.getOrNull(b + 1)?.chord?.bass
        when (bar.feel) {
            Feel.QUIET -> listOf(one(0, s, f, 12), one(12, s, f, 4))
            Feel.VERSE -> listOf(0, 3, 6, 8, 11).map { one(it, s, f) } + one(14, s + 1, f + 2)
            else -> (0 until 14 step 2).map { if (it == 6 || it == 10) one(it, s + 2, f + 2) else one(it, s, f) } + if (next != null && next != bar.chord.bass && next.first == s && abs(next.second - f) >= 2) one(14, s, (f + next.second) / 2) else one(14, s, f)
        }
    }

    private fun part(id: String, name: String, bass: Boolean, strikes: List<Strike>, tones: List<ToneChange>): Part {
        val beats = (0..BARS.size * 4).map { Beat(START + it * BAR / 4, if (it % 4 == 0) it / 4 else -1) }
        var at = 0
        val seen = HashMap<String, Int>()
        val sections = SONG.map { b -> Section(b.name, seen.merge(b.name, 1, Int::plus)!!, time(at, 0), time(at + b.bars.size, 0)).also { at += b.bars.size } }
        return Part(PartInfo(id, name, bass, List(6) { 0 }, 0, "", null), LENGTH, strikes, hands(strikes, LENGTH), emptyList(), beats, sections, tones, emptyList())
    }

    fun parts(): List<Part> {
        fun tones(f: (Feel) -> String): List<ToneChange> { var at = 0; val out = ArrayList<ToneChange>(); for (b in SONG) { val t = f(b.bars[0].feel); if (out.lastOrNull()?.name != t) out += ToneChange(max(0.0, time(at, 0) - 0.05), t); at += b.bars.size }; return out }
        return listOf(
            part("lead", "Lead", false, lead(), tones { if (it == Feel.VERSE) "Clean" else "Lead" }),
            part("rhythm", "Rhythm", false, rhythm(), tones { if (it == Feel.QUIET) "Clean" else "Crunch" }),
            part("bass", "Bass", true, bass(), listOf(ToneChange(0.0, "Bass"))),
        )
    }

    // ---- its sound
    fun open(rate: Int): Opened = browse(rate, true).also { it.prepare() }

    fun browse(rate: Int, needCover: Boolean): Opened {
        val parts = parts()
        val tones = (Tone.BUILT_IN + Tone.BASS).associateBy { it.name }
        val audio = lazy {
            makeMix(parts, rate, tones) to listOf("Drums and keys", "Bass", "Rhythm guitar", "Lead guitar")
        }
        return Opened(TITLE, ARTIST, parts, emptyList(), audio, if (needCover) cover() else null, tones) { p, share -> Easier.of(p, share) }
    }

    private fun makeMix(parts: List<Part>, rate: Int, tones: Map<String, Tone>): Mix {
        // Side by side: each is a second or two of work, and has nothing to do with the others.
        val stems = listOf({ band(rate) }, { stem(parts[2], rate, tones, 0.70f, 0f) }, { stem(parts[1], rate, tones, 0.55f, -0.35f) }, { stem(parts[0], rate, tones, 0.72f, 0.25f) })
            .map { make -> FutureTask(make).also { Thread(it, "stem").start() } }.map { try { it.get() } catch (e: ExecutionException) { throw e.cause ?: e } }
        return Mix(stems).also { it.attacks }
    }

    /** A guitar part played on the built-in guitar, through the sounds it asks for. */
    private fun stem(p: Part, rate: Int, tones: Map<String, Tone>, gain: Float, pan: Float): Pcm {
        val n = (LENGTH * rate).toInt()
        val dry = FloatArray(n)
        val g = Guide(p, rate, 1.0)
        val made = HashMap<Any, FloatArray>()
        for (k in p.strikes.indices) { val w = made.getOrPut(g.name(k)) { g.wave(k) }; val at = (p.strikes[k].time * rate).toInt(); for (i in 0 until min(w.size, n - at)) dry[at + i] += w[i] * 0.4f }
        val chain = ToneChain(rate).also { it.tone = tones.getValue(p.tones[0].name) }
        val out = ShortArray(n * 2)
        val x = FloatArray(480)
        val y = FloatArray(960)
        var i = 0
        while (i + 480 <= n) {
            p.tones.lastOrNull { it.time * rate <= i + 480 }?.let { chain.tone = tones.getValue(it.name) }
            dry.copyInto(x, 0, i, i + 480)
            y.fill(0f)
            chain.add(x, 480, y, gain)
            for (k in 0 until 480) { out[2 * (i + k)] = pcm(y[2 * k] * min(1f, 1 - pan)); out[2 * (i + k) + 1] = pcm(y[2 * k + 1] * min(1f, 1 + pan)) }
            i += 480
        }
        return Pcm(rate, out)
    }

    private fun pcm(v: Float) = (tanh(v) * 32000).toInt().toShort()

    private fun band(rate: Int): Pcm {
        val n = (LENGTH * rate).toInt()
        val l = FloatArray(n)
        val r = FloatArray(n)
        val random = java.util.Random(12)
        fun hit(w: FloatArray, t: Double, gain: Float, pan: Float = 0f) { val at = (t * rate).toInt(); for (i in 0 until min(w.size, n - at)) { l[at + i] += w[i] * gain * min(1f, 1 - pan); r[at + i] += w[i] * gain * min(1f, 1 + pan) } }
        fun noise(seconds: Double, fall: Double, bright: Double) = FloatArray((seconds * rate).toInt()).also { w -> var low = 0.0; for (i in w.indices) { val x = random.nextGaussian(); low += (x - low) * (1 - bright); w[i] = ((x - low) * exp(-i / (fall * rate))).toFloat() * 0.3f } }
        fun drum(seconds: Double, from: Double, to: Double, drop: Double, fall: Double) = FloatArray((seconds * rate).toInt()).also { w -> var a = 0.0; for (i in w.indices) { val t = i.toDouble() / rate; a += 2 * PI * (to + (from - to) * exp(-t / drop)) / rate; w[i] = (sin(a) * exp(-t / fall) * min(1.0, i / 40.0)).toFloat() } }
        val kick = drum(0.32, 170.0, 48.0, 0.025, 0.11)
        val snare = drum(0.22, 260.0, 185.0, 0.02, 0.06).also { w -> val z = noise(0.22, 0.055, 0.75); for (i in w.indices) w[i] = w[i] * 0.6f + z[i] * 1.5f }
        val hat = noise(0.06, 0.014, 0.12)
        val open = noise(0.30, 0.09, 0.12)
        val crash = noise(1.8, 0.45, 0.25)
        val toms = listOf(190.0, 150.0, 110.0).map { drum(0.35, it * 1.5, it, 0.03, 0.12) }
        var section = 0
        var inSection = 0
        BARS.forEachIndexed { b, bar ->
            val block = SONG[section]
            val last = inSection == block.bars.size - 1
            if (inSection == 0 && bar.feel != Feel.VERSE) hit(crash, time(b, 0), 0.75f, 0.2f)
            if (bar.feel != Feel.QUIET || section == 0 && inSection >= 2) {
                val kicks = if (bar.feel == Feel.VERSE) listOf(0, 8, 11) else if (bar.feel == Feel.QUIET) listOf(0, 8) else listOf(0, 6, 8, 14)
                for (s in kicks) hit(kick, time(b, s), 0.85f)
                if (!last) for (s in listOf(4, 12)) hit(snare, time(b, s), 0.62f, -0.05f)
                for (s in 0 until 16 step if (bar.feel == Feel.SOLO) 1 else 2) hit(if (bar.feel == Feel.CHORUS && s % 4 == 2) open else hat, time(b, s), if (s % 4 == 0) 0.55f else 0.34f, 0.3f)
                if (last) { hit(snare, time(b, 4), 0.62f); for ((k, s) in listOf(8, 9, 10, 11, 12, 13, 14, 15).withIndex()) hit(if (k < 2) snare else toms[(k - 2) / 2], time(b, s), 0.55f, 0.4f - k * 0.12f) }
            }
            if (++inSection == block.bars.size) { inSection = 0; section++ }
        }
        // Keys: a soft chord under everything, and in chorus and solo a quick run up and down it.
        for ((b, bar) in BARS.withIndex()) {
            val c = bar.chord
            val steps = listOf(0, if (c.minor) 3 else 4, 7, 12)
            val from = (time(b, 0) * rate).toInt()
            val long = (BAR * rate).toInt()
            for ((v, s) in steps.withIndex()) {
                val hz = midiHz(c.pitch + 12.0 + s)
                for (side in 0..1) {
                    val w = hz * (if (side == 0) 0.9972 else 1.0028) / rate
                    var ph = v * 0.23 + side * 0.4
                    var low = 0.0
                    var low2 = 0.0
                    val out = if (side == 0) l else r
                    for (i in 0 until min(long, n - from)) {
                        ph += w; if (ph >= 1) ph -= 1.0
                        val saw = 2 * ph - 1
                        low += (saw - low) * 0.055
                        low2 += (low - low2) * 0.055
                        out[from + i] += (low2 * 0.075 * min(1.0, i / (0.05 * rate)) * min(1.0, (long - i) / (0.05 * rate))).toFloat()
                    }
                }
            }
            if (bar.feel == Feel.CHORUS || bar.feel == Feel.SOLO) for (s in 0 until 16) {
                val k = intArrayOf(0, 1, 2, 3, 2, 1)[s % 6]
                val hz = midiHz(c.pitch + 24.0 + steps[k])
                val at = (time(b, s) * rate).toInt()
                for (i in 0 until min((0.16 * rate).toInt(), n - at)) { val t = i.toDouble() / rate; val x = (sin(2 * PI * hz * t) + 0.33 * sin(2 * PI * 3 * hz * t) * exp(-t * 20)) * exp(-t * 17) * min(1.0, i / 60.0) * 0.085; if (s % 2 == 0) { l[at + i] += x.toFloat(); r[at + i] += (x * 0.4).toFloat() } else { r[at + i] += x.toFloat(); l[at + i] += (x * 0.4).toFloat() } }
            }
        }
        // A bar's worth of fading at the very end is the last chord's own; nothing else is left hanging.
        return Pcm(rate, ShortArray(n * 2) { pcm((if (it % 2 == 0) l else r)[it / 2] * 0.66f) })
    }

    /** The cover, drawn: a road to a low sun. */
    fun cover(): fingersonfire.model.Picture {
        val n = 256
        val b = ByteArray(n * n * 4)
        for (y in 0 until n) for (x in 0 until n) {
            val u = (x - n / 2) / (n / 2f)
            val v = y / n.toFloat()
            var c = floatArrayOf(0.10f + 0.55f * v, 0.03f + 0.10f * v, 0.25f + 0.25f * v)
            val d = kotlin.math.hypot(u.toDouble(), (v - 0.46) * 2)
            if (d < 0.62 && v < 0.56 && !(v > 0.38 && (v * 40).toInt() % 3 == 0)) c = floatArrayOf(1f, 0.35f + 0.5f * (0.56f - v) / 0.4f, 0.35f)
            if (v >= 0.56f) {
                val z = 1 / (v - 0.54f)
                val road = abs(u) * z / 12
                c = floatArrayOf(0.05f, 0.02f, 0.10f)
                val lane = abs(abs(u * z * 1.2f) % 2f - 1f)
                if (road < 1.05f && lane > 0.94f) c = floatArrayOf(0.95f, 0.25f, 0.6f)
                if ((z * 2.2f) % 1f < 0.08f * z.pow(0.3f) * 0.5f) c = FloatArray(3) { min(1f, c[it] + floatArrayOf(0.25f, 0.12f, 0.5f)[it]) }
            }
            for (k in 0..2) b[(y * n + x) * 4 + k] = (c[k].coerceIn(0f, 1f) * 255).toInt().toByte()
            b[(y * n + x) * 4 + 3] = -1
        }
        return fingersonfire.model.Picture(n, n, b)
    }
}
