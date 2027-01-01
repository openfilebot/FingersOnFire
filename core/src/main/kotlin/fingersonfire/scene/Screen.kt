package fingersonfire.scene

import java.util.BitSet
import kotlin.math.max
import kotlin.math.min
import fingersonfire.chart.Part
import fingersonfire.game.FrameProfile
import fingersonfire.chart.fill
import fingersonfire.gfx.*
import fingersonfire.rules.Grade

/** The drawing thread owns both grades and the overview. A replacement or loop
 * clear removes the old contribution before adding the new one. */
class ChartGrades(override val size: Int) : AbstractList<Grade?>() {
    private val values = arrayOfNulls<Grade>(size)
    private var part: Part? = null
    private val graded = BitSet(size)
    internal var hits = IntArray(0)
        private set
    internal var total = IntArray(0)
        private set

    override fun get(index: Int) = values[index]

    internal fun lastGradedBefore(end: Int) = graded.previousSetBit(end - 1)

    /** Sorted strikes: visit only graded notes in the suffix, updating the overview as usual. */
    internal fun clearAfter(chart: Part, cutoff: Double) {
        var k = lastGradedBefore(chart.strikes.size)
        while (k >= 0 && chart.strikes[k].time > cutoff) {
            this[k] = null
            k = lastGradedBefore(k)
        }
    }

    fun fill(grade: Grade?) {
        values.fill(grade)
        graded.set(0, size, grade != null)
        part = null // Rebuild once on the next chart draw.
    }

    operator fun set(index: Int, grade: Grade?) {
        val old = values[index]
        if (old == grade) return
        val delta = (if (grade == null) 0 else 1) - (if (old == null) 0 else 1)
        if (delta != 0) graded.set(index, grade != null)
        values[index] = grade
        val p = part ?: return
        val bin = bin(p, index)
        total[bin] += delta
        if (old != null && old.points > 0) hits[bin]--
        if (grade != null && grade.points > 0) hits[bin]++
    }

    private fun bin(p: Part, i: Int) =
        ((p.strikes[i].time / p.length) * total.size).toInt().coerceIn(0, total.lastIndex)

    internal fun prepare(p: Part, bins: Int) {
        if (part === p && total.size == bins) return
        part = p
        hits = IntArray(bins)
        total = IntArray(bins)
        if (graded.isEmpty) return
        for (i in values.indices) {
            val grade = values[i] ?: continue
            val bin = bin(p, i)
            total[bin]++
            if (grade.points > 0) hits[bin]++
        }
    }
}

/** One entry per display: the rival can disappear without the points changing. */
internal class ScoreText {
    private var lastPoints = 0L
    private var lastPlus = false
    private var text = ""

    fun label(points: Long, leadingPlus: Boolean = false): String {
        if (text.isEmpty() || points != lastPoints || leadingPlus != lastPlus) {
            val grouped = "%,d".fill(points)
            text = if (leadingPlus) "+$grouped" else grouped
            lastPoints = points
            lastPlus = leadingPlus
        }
        return text
    }
}

/** Drawing-thread text only. Preserve truncation even during negative lead-in. */
internal class ChartTimeText {
    private var minutes = 0
    private var seconds = 0
    private var totalMinutes = 0
    private var totalSeconds = 0
    private var spoken = ""
    private var visible = ""

    fun label(now: Double, length: Double, onScreen: Boolean = false): String {
        val m = (now / 60).toInt()
        val s = (now % 60).toInt()
        val tm = (length / 60).toInt()
        val ts = (length % 60).toInt()
        if (spoken.isEmpty() || m != minutes || s != seconds || tm != totalMinutes || ts != totalSeconds) {
            val elapsed = "%d:%02d".fill(m, s)
            val total = "%d:%02d".fill(tm, ts)
            spoken = "$elapsed of $total"
            visible = "$elapsed / $total"
            minutes = m; seconds = s; totalMinutes = tm; totalSeconds = ts
        }
        return if (onScreen) visible else spoken
    }
}

/** The whole picture while playing: the world with its glow, the song chart along the top, and the figures. */
class Screen(private val g: Gfx, part: Part, private val width: Int, private val height: Int, gear: Gear, strings: Array<FloatArray> = Look.CLASSIC, neck: Neck = Neck.FRETS) {
    /** How the neck lies: frets across with the low string at the top or at the bottom, or strings as lanes. */
    enum class Neck { FRETS, FRETS_LOW_BELOW, LANES }

    private val highway: Highway = if (neck == Neck.LANES) LaneRoad(g, part, width, height, gear, strings) else FretRoad(g, part, width, height, gear, strings, neck == Neck.FRETS_LOW_BELOW)
    private val look = highway.look
    private val paletteB = FloatArray(3)
    private val paletteC = FloatArray(3)
    // box() copies RGB into the panel batch immediately; no instance retains this buffer.
    private val chartColor = FloatArray(3)
    private val clearBlack = floatArrayOf(0f, 0f, 0f, 1f)
    private val pixels = Mat4.pixels(width.toFloat(), height.toFloat())

    val road get() = highway
    internal val chartTime = ChartTimeText()
    private val playerScore = ScoreText()
    private val rivalScore = ScoreText()

    // Keep just the current value: a long streak must not grow the cache.
    private class Counter(private val format: (Int) -> String) {
        private var value = 0
        private var text = ""
        fun label(n: Int): String {
            if (value != n || text.isEmpty()) {
                text = format(n)
                value = n
            }
            return text
        }
    }
    private val streak = Counter { it.toString() }
    private val multiplier = Counter { "X$it" }
    private val speed = Counter { "$it%" }
    private var caption = ""
    private var captionLabel = ""

    /** The one effect to show for every hit, or null for the usual choice. */
    var only: String? by highway::show1
    private val font = StrokeFont()
    private val fontPic = g.texture(StrokeFont.SIZE, StrokeFont.SIZE, font.pixels, single = true)
    private val quad = g.mesh(intArrayOf(2), Shapes.QUAD, Shapes.QUAD_INDICES)
    private val panel = g.shader(Shaders.PANEL_VS, Shaders.PANEL_FS)
    private val text = g.shader(Shaders.TEXT_VS, Shaders.TEXT_FS)
    private val down = g.shader(Shaders.FULL_VS, Shaders.DOWN_FS)
    private val up = g.shader(Shaders.FULL_VS, Shaders.UP_FS)
    private val finish = g.shader(Shaders.FULL_VS, Shaders.FINISH_FS)
    private val smooth = g.shader(Shaders.FULL_VS, Shaders.SMOOTH_FS)
    private val flat = g.target(width, height, depth = false)
    private val world = g.target(width, height, depth = true)
    private val glow = IntArray(LEVELS) { g.target(max(1, width shr (it + 1)), max(1, height shr (it + 1)), depth = false) }
    private val panels = Batch(intArrayOf(4, 4, 4, 4), 800)
    private val letters = Batch(intArrayOf(4, 4, 4, 4), 1200)
    private val u = height / 900f
    private val chartTop = 12 * u
    private val chartHigh = 62 * u
    private var density = dense(part)
    private var sectionLabels = labels(part)

    /** The part on the road. Another may be put there at any time. */
    var part: Part = part
        set(p) { field = p; highway.part = p; density = dense(p); sectionLabels = labels(p) }

    /** Where the song chart lies: left, top, width and height. */
    val chartAt = floatArrayOf(24 * u, chartTop, width - 48 * u, chartHigh)

    // The viewport and font are fixed for this screen. Test the original name
    // for fit before uppercasing, just as when drawing the label directly.
    private fun labels(part: Part): Array<String?> {
        val left = 24 * u
        val wide = width - 2 * left
        fun at(t: Double) = left + (t / part.length).toFloat() * wide
        return Array(part.sections.size) { i ->
            val s = part.sections[i]
            if (font.has(s.name) && at(s.end) - at(s.start) > font.width(s.name, 11 * u, 0.06f) + 10 * u)
                s.name.uppercase() else null
        }
    }

    private fun dense(part: Part): FloatArray {
        val n = min(260, (width / (6 * u)).toInt())
        val d = FloatArray(n)
        for (s in part.strikes) d[((s.time / part.length) * n).toInt().coerceIn(0, n - 1)] += 1f + 0.35f * (s.notes.size - 1)
        val top = max(1f, d.max())
        return FloatArray(n) { d[it] / top }
    }

    /** Draws a whole frame onto the screen; the interface may be drawn over it. */
    fun draw(now: Double, time: Double, show: Show, profile: FrameProfile? = null) {
        g.begin(world, width, height, clearBlack)
        highway.draw(world, now, time, show, profile)
        bloom()
        g.begin(flat, width, height)
        g.state(Blend.NONE)
        g.use(finish)
        g.texture("uPic", 0, world)
        g.texture("uGlow", 1, glow[0])
        g.set("uTime", (time % 10).toFloat())
        g.set("uGlowGain", 0.62f)
        g.set("uFringe", 0.005f)
        g.set("uLimit", 1f)
        // Running out of energy: red from the edges, swelling once in a second and a half, or still for those who want no flashes.
        val low = show.run?.takeIf { it.low }?.let { if (highway.calm) 0.17f else 0.17f + 0.06f * kotlin.math.sin(time * 2 * Math.PI / 1.5).toFloat() } ?: 0f
        g.set("uEdge", low, low * 0.03f, low * 0.08f)
        g.draw(quad)
        g.begin(0, width, height, clearBlack)
        g.use(smooth)
        g.texture("uPic", 0, flat)
        g.set("uPixel", 1f / width, 1f / height)
        g.draw(quad)
        panels.clear()
        letters.clear()
        displayColor(look.b, paletteB)
        displayColor(look.c, paletteC)
        chart(now, show)
        if (show.run?.over != true) figures(now, show)
        show.run?.let { arcade(it) }
        g.state(Blend.ALPHA)
        g.use(panel)
        g.matrix("uVP", pixels)
        panels.draw(g, quad)
        g.use(text)
        g.matrix("uVP", pixels)
        g.texture("uFont", 0, fontPic)
        g.set("uShade", 0.5f)
        letters.draw(g, quad)
    }

    private fun bloom() {
        g.state(Blend.NONE)
        g.use(down)
        for (k in 0 until LEVELS) {
            g.begin(glow[k], width shr (k + 1), height shr (k + 1))
            g.texture("uPic", 0, if (k == 0) world else glow[k - 1])
            g.set("uPixel", 1f / (width shr k), 1f / (height shr k))
            g.set("uCut", if (k == 0) 0.62f else 0f)
            g.draw(quad)
        }
        g.state(Blend.ADD)
        g.use(up)
        for (k in LEVELS - 1 downTo 1) {
            g.begin(glow[k - 1], width shr k, height shr k)
            g.texture("uPic", 0, glow[k])
            g.set("uPixel", 1f / (width shr (k + 1)), 1f / (height shr (k + 1)))
            g.set("uGain", 0.85f)
            g.draw(quad)
        }
    }

    private fun box(x: Float, y: Float, w: Float, h: Float, top: FloatArray, a: Float, bottom: FloatArray = top, b: Float = a, corner: Float = 0f, edge: Float = 0f, edgeLight: Float = 0f) {
        if (panels.next()) panels.put(x, y, w, h).put(top[0], top[1], top[2], a).put(bottom[0], bottom[1], bottom[2], b).put(corner, edge, edgeLight, 0f)
    }

    private fun write(s: String, x: Float, y: Float, size: Float, c: FloatArray, a: Float = 1f, align: Float = 0f, slant: Float = 0f, spacing: Float = 0f) {
        var at = x - font.width(s, size, spacing) * align
        for (ch in s) {
            val q = font[ch]
            if (ch != ' ' && letters.next()) letters.put(at, y, size, 0f).put(c[0], c[1], c[2], a).put(q.u0, q.v0, q.u1, q.v1).put(slant, 0f, 0f, 0f)
            at += (q.advance + spacing) * size
        }
    }

    /** The song at a glance: how dense each moment is, its sections, how it has gone, and where we are. */
    private fun chart(now: Double, show: Show) {
        val left = 24 * u
        val wide = width - 2 * left
        val bottom = chartTop + chartHigh
        fun at(t: Double) = left + (t / part.length).toFloat() * wide
        box(left - 10 * u, chartTop - 6 * u, wide + 20 * u, chartHigh + 28 * u, INK, 0.80f, INK, 0.62f, 10 * u, 1f, 0.22f)
        part.sections.forEachIndexed { k, s ->
            val a = at(s.start); val b = at(s.end)
            if (k % 2 == 0) box(a, chartTop, b - a, chartHigh, PALE, 0.045f)
            val active = now >= s.start && now < s.end
            if (active) box(a, bottom + 2 * u, b - a - 2 * u, 3 * u, paletteC, 1f, corner = 1.5f * u)
            sectionLabels[k]?.let { write(it, a + 4 * u, bottom + 8 * u, 11 * u, PALE, if (active) 1f else 0.62f, spacing = 0.06f) }
        }
        show.loop?.let { (a, b) -> box(at(a), chartTop - 2 * u, at(b) - at(a), chartHigh + 4 * u, paletteB, 0.20f, corner = 4 * u, edge = 2 * u, edgeLight = 0.8f) }
        val step = wide / density.size
        val here = (now / part.length * density.size)
        // How each stretch went, where it has been played.
        show.grades.prepare(part, density.size)
        val of = show.grades.total
        for (k in density.indices) {
            val h = max(2 * u, density[k] * (chartHigh - 6 * u))
            val c = when {
                of[k] > 0 -> mix(BAD, GOOD, show.grades.hits[k].toFloat() / of[k], chartColor)
                k < here -> DIM
                else -> mix(paletteB, paletteC, density[k], chartColor)
            }
            box(left + k * step + 0.5f * u, bottom - h, step - 1.4f * u, h, c, if (k < here && of[k] == 0) 0.5f else 0.95f, c, 0.55f, 1.5f * u)
        }
        val x = at(now)
        box(x - 7 * u, chartTop - 3 * u, 14 * u, chartHigh + 6 * u, PALE, 0.10f, corner = 6 * u)
        box(x - 1.5f * u, chartTop - 5 * u, 3 * u, chartHigh + 10 * u, WHITE, 1f, corner = 1.5f * u)
    }

    private fun figures(now: Double, show: Show) {
        val y = height * 0.30f
        val hot = mix(paletteB, paletteC, show.heat)
        val run = show.run
        val tall = (if (show.practising) 118 * u else if (show.streak > 0) 224 * u else 108 * u) + if (run != null) 40 * u else 0f
        val streakText = streak.label(show.streak)
        val timesText = multiplier.label(show.times)
        val streakWidth = if (show.streak > 0) font.width(streakText, 64 * u) else 0f
        val wide = max(210 * u, if (show.streak > 0) streakWidth + font.width(timesText, 40 * u) + 72 * u else 0f)
        if (!show.quiet) box(24 * u, y - 38 * u, wide, tall, INK, 0.72f, INK, 0.50f, 12 * u, 1f, 0.25f)
        box(width - 234 * u, y - 38 * u, 210 * u, 158 * u, INK, 0.72f, INK, 0.50f, 12 * u, 1f, 0.25f)
        if (show.quiet) Unit else if (show.practising) {
            write(streakText, 40 * u, y - 2 * u, 58 * u, hot, slant = 0.12f)
            write("IN A ROW", 42 * u, y - 22 * u, 12 * u, PALE, 0.65f, spacing = 0.12f)
        } else {
            write(playerScore.label(show.score), 40 * u, y, 34 * u, WHITE, slant = 0.12f)
            write("SCORE", 42 * u, y - 22 * u, 12 * u, PALE, 0.65f, spacing = 0.12f)
        }
        if (show.streak > 0 && !show.practising) {
            write(streakText, 40 * u, y + 62 * u, 64 * u, hot, slant = 0.12f)
            write("STREAK", 42 * u, y + 140 * u, 12 * u, PALE, 0.65f, spacing = 0.12f)
            write(timesText, 40 * u + streakWidth + 22 * u, y + 84 * u, 40 * u, WHITE, 0.95f, slant = 0.12f)
        }
        if (!show.practising) {
            // Overdrive filling up, or running out.
            val b = y + if (show.streak > 0) 168 * u else 52 * u
            val w = wide - 32 * u
            box(40 * u, b, w, 7 * u, DIM, 0.45f, corner = 3.5f * u)
            if (show.charge > 0.01f) box(40 * u, b, max(7 * u, w * show.charge), 7 * u, if (show.driving) WHITE else paletteB, 1f, if (show.driving) GOLD else paletteC, 1f, 3.5f * u)
        }
        val right = width - 40 * u
        if (run != null) {
            // Stars filling up, one after the other.
            val b = y + if (show.streak > 0) 186 * u else 70 * u
            for (k in 0 until 5) { val full = (run.stars - k).coerceIn(0f, 1f); write("*", 40 * u + k * 34 * u, b, 24 * u, if (full >= 1f) GOLD else PALE, if (full >= 1f) 1f else 0.16f + 0.34f * full) }
            write(rivalScore.label(run.rivalPoints, run.rival.isEmpty()), right, y, 28 * u, WHITE, align = 1f, slant = 0.12f)
            write(if (run.rival.isEmpty()) "TOP OF THE TABLE" else "NEXT: ${run.rival}", right, y - 22 * u, 12 * u, if (run.rival.isEmpty()) GOLD else PALE, 0.8f, 1f, spacing = 0.12f)
        } else {
            write(speed.label((show.speed * 100).toInt()), right, y, 34 * u, WHITE, align = 1f, slant = 0.12f)
            write("SPEED", right, y - 22 * u, 12 * u, PALE, 0.65f, 1f, spacing = 0.12f)
        }
        if (caption != show.caption) {
            caption = show.caption
            captionLabel = if (font.has(caption)) caption.uppercase() else ""
        }
        if (captionLabel.isNotEmpty()) write(captionLabel, right, y + 58 * u, 20 * u, PALE, 0.9f, 1f, spacing = 0.05f)
        write(chartTime.label(now, part.length, onScreen = true), right, y + 92 * u, 16 * u, PALE, 0.7f, 1f, spacing = 0.04f)
    }

    /** Energy where the eyes already are, just above the road's far end, and the words of the moment. */
    private fun arcade(run: Run) {
        val mid = width / 2f
        if (run.energy >= 0f) {
            val w = min(width * 0.34f, 560 * u); val h = 12 * u; val x = mid - w / 2; val y = chartTop + chartHigh + 40 * u
            val e = run.energy.coerceIn(0f, 1f)
            val c = if (e < 0.22f) BAD else if (e < 0.5f) mix(BAD, GOLD, (e - 0.22f) / 0.28f) else mix(GOLD, GOOD, min(1f, (e - 0.5f) / 0.25f))
            box(x - 86 * u, y - 9 * u, w + 100 * u, h + 18 * u, INK, 0.72f, corner = 15 * u, edge = 1f, edgeLight = 0.22f)
            write("ENERGY", x - 72 * u, y, 12 * u, if (run.low) BAD else PALE, 0.9f, spacing = 0.08f)
            box(x, y, w, h, DIM, 0.35f, corner = h / 2)
            box(x, y, max(h, w * e), h, mix(c, WHITE, 0.25f), 1f, c, 1f, h / 2)
        }
        val long = if (run.big) 1.6f else 1.15f
        if (run.age < long && run.call.isNotEmpty()) {
            val t = run.age / long
            // In quickly, out slowly, and never brighter than it was at first.
            val a = min(1f, (1 - t) * 3f) * min(1f, run.age / 0.06f)
            val size = (if (run.big) 66 * u else 40 * u) * (1f + 0.35f * Math.pow(1.0 - min(1f, run.age / 0.18f), 2.0).toFloat())
            val c = when (run.kind) { 1 -> GOLD; 2 -> BAD; 3 -> GOOD; else -> WHITE }
            val s = min(1f, width * 0.5f / font.width(run.call, size, 0.04f))
            write(run.call, mid + 2.5f * u, height * 0.232f + 2.5f * u + (66 * u - size) / 2, size * s, INK, a * 0.9f, 0.5f, 0.14f, 0.04f)
            write(run.call, mid, height * 0.232f + (66 * u - size) / 2, size * s, c, a, 0.5f, 0.14f, 0.04f)
        }
    }

    /** A theme colour as the interface shows it: brighter, and in display light. */
    private fun displayColor(c: FloatArray, out: FloatArray) {
        for (i in 0..2) out[i] = Math.pow(c[i].toDouble(), 1 / 2.2).toFloat()
    }
    private fun mix(a: FloatArray, b: FloatArray, t: Float, out: FloatArray = FloatArray(3)): FloatArray {
        for (i in 0..2) out[i] = a[i] + (b[i] - a[i]) * t
        return out
    }

    private companion object {
        const val LEVELS = 6
        val WHITE = floatArrayOf(1f, 1f, 1f)
        val PALE = floatArrayOf(.80f, .84f, 1f)
        val INK = floatArrayOf(.02f, .015f, .05f)
        val DIM = floatArrayOf(.35f, .36f, .45f)
        val GOOD = floatArrayOf(.25f, .95f, .55f)
        val GOLD = floatArrayOf(1f, .78f, .25f)
        val BAD = floatArrayOf(1f, .22f, .28f)
    }
}
