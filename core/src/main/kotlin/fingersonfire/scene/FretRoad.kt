package fingersonfire.scene

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import fingersonfire.chart.*
import fingersonfire.explore.hands
import fingersonfire.gfx.*
import fingersonfire.rules.Grade

/**
 * The neck as a guitarist sees it: frets go across, strings lie one above the other. Notes come along the road over
 * the fret they are played at and as high as their string, and are struck where they reach the fretboard that stands
 * at the player's edge. A chord is one thing, a frame around its shape with its name beside it.
 *
 * The road moves sideways with the hand, and draws together when the next two seconds need more of the neck.
 * [lowBelow] puts the low string at the bottom, as a chart on paper has it; otherwise it is at the top, as the
 * player sees it when looking down.
 */
class FretRoad(g: Gfx, part: Part, width: Int, height: Int, gear: Gear, strings: Array<FloatArray>, private val lowBelow: Boolean = false) : Highway(g, part, width, height, gear, strings) {
    override val line = -3.5f
    override val half = 5.7f
    override val edges = 0.09f to 1.75f
    /** The fretboard stands nearer than a lying road's strike line: the same effect looks half as large again. */
    override val reach = 1.1f

    private val glass = g.shader(Shaders.NECK_VS, Shaders.GLASS_FS)
    private val wood = g.shader(Shaders.BOARD_VS, Shaders.BOARD_FS)
    private val across = g.shader(Shaders.ACROSS_VS, Shaders.STRING_FS)
    private val framed = g.shader(Shaders.FRAME_VS, Shaders.FRAME_FS)
    private val frames = Batch(intArrayOf(4, 4, 4), 120)
    private val window = Batch(intArrayOf(4, 4, 4), 4)
    /** The neck's edge, below the board, with the numbers of the frets on it. */
    private val edge = Batch(intArrayOf(4, 4, 4), 1).also { it.next(); it.put(0f, -0.76f, -3.5f, 9.6f).put(0f, 0f, 0f, 1f).put(0.76f, 0f, 1f, 0f) }
    private val wires = Batch(intArrayOf(4, 4), 6)
    private val front = Batch(intArrayOf(4, 4, 4, 4), 400)
    private val figures = Batch(intArrayOf(4, 4, 4, 4), 300)
    private val fretBatches = arrayOf(frames, window, wires, front, figures)
    private val tint = FloatArray(18).also { t -> for (s in 0..5) look.strings[s].copyInto(t, s * 3) }
    private val glow = FloatArray(6)
    private val rows = FloatArray(6) { row(it) }

    /** Where the hand is over the song: the chart's own word, or else where the notes are. */
    private var handsOf: Part? = null
    private var hands: List<Hand> = emptyList()
    private var orderedHands = false
    private fun hands(): List<Hand> {
        if (handsOf !== this.part) {
            handsOf = this.part
            hands = this.part.hands.ifEmpty { hands(this.part.strikes, this.part.length) }
                .ifEmpty { listOf(Hand(0.0, this.part.length, 1, 4)) }
            // Nested holds can end out of order. Only trim both ends when both are sorted.
            orderedHands = (1 until hands.size).all { i ->
                val a = hands[i - 1]; val b = hands[i]
                a.start <= b.start && a.end <= b.end
            }
        }
        return hands
    }
    private fun hand(t: Double): Hand { val h = hands(); val k = h.binarySearchBy(t + 0.02) { it.start }.let { if (it < 0) -it - 2 else it }; return h[k.coerceIn(0, h.size - 1)] }

    // ---- where things are
    private fun row(s: Int) = FOOT + STEP * if (lowBelow) s else 5 - s
    /** The middle of what is seen of the neck, and how much it is drawn together. */
    private var pan = 0f
    private var scale = 1f
    private fun at(neck: Float) = (neck - pan) * scale * if (leftHanded) -1 else 1
    private fun wire(f: Int) = at(WIRES[f.coerceIn(0, WIRES.size - 1)])
    private fun fret(f: Int) = if (f <= 0) at(-0.35f) else at((WIRES[min(f, WIRES.size - 1) - 1] + WIRES[min(f, WIRES.size - 1)]) / 2)

    /** The strike a note is in decides where an open string is shown: under the hand that plays it. */
    private var under_ = Hand(0.0, 1.0, 1, 4)
    private fun middle(h: Hand) = (wire(h.fret - 1) + wire(h.fret + h.width - 1)) / 2
    override fun px(n: Note) = if (n.fret == 0) middle(under_) else fret(n.fret)
    override fun py(n: Note) = row(n.string)

    /** The way the view takes through the song, [GRID] places a second: the lowest and the highest wire that is needed, and the middle of the hand. */
    private var way = Array(3) { FloatArray(0) }
    private var wayOf: Part? = null

    /**
     * Worked out once for a song. What is needed at a moment is all that the hand reaches until two seconds later; that
     * goes in steps, and is then smoothed twice over the time around, so that the view glides and never jumps.
     */
    private fun survey() {
        val h = hands()
        val n = ((this.part.length + 3) * GRID).toInt() + 2
        val raw = Array(3) { FloatArray(n) }
        var first = 0
        for (i in 0 until n) {
            val t = i.toDouble() / GRID - 1
            while (first < h.size - 1 && h[first + 1].start <= t) first++
            var a = Float.MAX_VALUE; var b = 0f; var k = first
            while (k < h.size && (h[k].start < t + 2.2 || b == 0f)) { a = min(a, WIRES[(h[k].fret - 1).coerceIn(0, 23)]); b = max(b, WIRES[(h[k].fret + h[k].width - 1).coerceIn(1, 24)]); k++ }
            raw[0][i] = a; raw[1][i] = b
            raw[2][i] = h[first].let { WIRES[(it.fret - 1).coerceIn(0, 23)] + WIRES[(it.fret + it.width - 1).coerceIn(1, 24)] } / 2
        }
        way = Array(3) { smooth(smooth(raw[it])) }
        wayOf = this.part
    }

    private fun smooth(x: FloatArray): FloatArray {
        var sum = 0.0
        val before = DoubleArray(x.size + 1).also { b -> for (i in x.indices) { sum += x[i]; b[i + 1] = sum } }
        // The hand's move is met half way: a little is known ahead.
        return FloatArray(x.size) { i -> val a = max(0, i - SMOOTH + LEAD); val b = min(x.size, i + SMOOTH + LEAD + 1); if (b <= a) x.last() else ((before[b] - before[a]) / (b - a)).toFloat() }
    }

    /** Looks where the hand will be: the same for the same moment, however it is reached. */
    private fun aim(now: Double) {
        if (wayOf !== this.part) survey()
        val at = ((now + 1) * GRID).coerceIn(0.0, way[0].size - 1.001)
        val k = at.toInt()
        val f = (at - k).toFloat()
        fun of(w: FloatArray) = w[k] + (w[k + 1] - w[k]) * f
        val lo = of(way[0]); val hi = of(way[1])
        scale = min(1f, (2 * half - 2.2f) / (hi - lo)).coerceAtLeast(0.5f)
        // The hand of the moment counts most, as long as what comes stays on the road.
        val room = max(0f, (half - 0.9f) / scale - (hi - lo) / 2)
        val mid = (lo + hi) / 2
        pan = of(way[2]).coerceIn(mid - room, mid + room)
        // The nut stays at the side: there is nothing to see beyond it.
        pan = max(pan, 3.7f / scale)
    }

    // ---- what is on it
    override fun fill(now: Double, show: Show) {
        for (b in fretBatches) b.clear()
        aim(now)
        val seconds = far / pace
        val here = hand(now)

        // Lanes: a line for every fret wire, brighter where the hand will be.
        for (f in 0 until WIRES.size) { val x = wire(f); if (abs(x) < half + 0.2f) along(x, line, far, look.b, if (f == 0) 0.5f else 0.13f, if (f == 0) 0.035f else 0.018f) }
        val positions = hands()
        val firstHand = if (orderedHands) positions.firstMatching { it.end >= now } else 0
        for (i in firstHand until positions.size) {
            val h = positions[i]
            if (orderedHands && h.start > now + seconds) break
            if (h.end < now || h.start > now + seconds) continue
            val a = max(line, line + ((h.start - now) * pace).toFloat()); val b = min(far, line + ((h.end - now) * pace).toFloat())
            if (b - a < 0.05f) continue
            val l = wire(h.fret - 1); val r = wire(h.fret + h.width - 1)
            under.light((l + r) / 2, 0.012f, (a + b) / 2, 7, look.b, 0.055f, abs(r - l) / 2, (b - a) / 2)
            along(l, a, b, look.c, 0.55f, 0.03f); along(r, a, b, look.c, 0.55f, 0.03f)
            for (f in h.fret until h.fret + h.width - 1) along(wire(f), a, b, look.b, 0.30f, 0.02f)
        }
        // Bars and beats across it, with the frets of the hand written on each bar.
        val firstBeat = this.part.beats.firstMatching { line + ((it.time - now) * pace).toFloat() >= line }
        for (i in firstBeat until this.part.beats.size) {
            val b = this.part.beats[i]
            val z = line + ((b.time - now) * pace).toFloat()
            if (z > far) break
            under.light(0f, 0.014f, z, 5, look.b, if (b.bar >= 0) 0.40f else 0.12f, half * 0.95f, if (b.bar >= 0) 0.05f else 0.03f)
            // Not where a chord stands: it carries its own.
            if (b.bar >= 0 && z > line + 2f && this.part.strikes.binarySearchBy(b.time - 0.08) { it.time }.let { val k = if (it < 0) -it - 1 else it; this.part.strikes.getOrNull(k)?.let { s -> s.time < b.time + 0.08 && s.notes.size > 1 } != true }) { val h = hand(b.time); for (f in h.fret until h.fret + h.width) sign(numberLabel(f), fret(f), 0.05f, z - 0.42f, 0.42f, 0.75f, 0.80f, 1f, 0.42f, 0.35f) }
        }

        val first = this.part.strikes.binarySearchBy(now - 1.2) { it.time }.let { if (it < 0) -it - 1 else it }
        var last = this.part.strikes.binarySearchBy(now + seconds) { it.time }.let { if (it < 0) -it - 2 else it }
        while (last >= max(0, first - 3)) { strike(last, this.part.strikes[last], now, show); last-- }
        under_ = here
        board(now, here, show)
    }

    /** A line along the road. */
    private fun along(x: Float, from: Float, to: Float, c: FloatArray, light: Float, w: Float) = under.light(x, 0.012f, (from + to) / 2, 5, c, light, (to - from) / 2, w, (PI / 2).toFloat())
    /** A line standing up. */
    private fun Batch.post(x: Float, y0: Float, y1: Float, z: Float, c: FloatArray, light: Float, w: Float) { if (next()) put(x, (y0 + y1) / 2 - w, z, 5f).put(c[0], c[1], c[2], light).put((y1 - y0) / 2, w, (PI / 2).toFloat(), 0f).put(2f, 0f, 0f, 0f) }
    private fun Batch.level(x0: Float, x1: Float, y: Float, z: Float, c: FloatArray, light: Float, w: Float) { if (next()) put((x0 + x1) / 2, y - w, z, 5f).put(c[0], c[1], c[2], light).put(abs(x1 - x0) / 2, w, 0f, 0f).put(2f, 0f, 0f, 0f) }
    private fun Batch.frame(x0: Float, x1: Float, z: Float, high: Float, c: FloatArray, alpha: Float, edge: Float, dark: Float, inside: Float) { if (next()) put((x0 + x1) / 2, 0f, z, abs(x1 - x0) / 2).put(c[0], c[1], c[2], alpha).put(high, edge, dark, inside) }

    private fun strike(k: Int, s: Strike, now: Double, show: Show) {
        val z = line + ((s.time - now) * pace).toFloat()
        val grade = show.grades[k]
        val since = if (grade != null) (now - show.at[k]).toFloat() else 0f
        val hit = grade != null && grade.points > 0
        val seen = show.seen(k)
        val h = hand(s.time)
        under_ = h
        val notes = s.notes
        val chord = notes.size > 1
        val a = fade(z) * seen
        // A chord played again right away comes as its empty frame: the hand is there already.
        val again = chord && s.repeat && show.chosen != k
        var low = h.fret
        var high = max(h.fret + h.width - 1, 0)
        for (i in notes.indices) {
            val f = notes[i].fret
            if (f <= 0) continue
            low = min(low, f)
            high = max(high, f)
        }
        val x0 = wire(low - 1); val x1 = wire(high)
        if (chord && !hit && z > line - 2.5f && a > 0f) {
            val lost = grade != null
            val c = if (lost) GREY else mix(look.b, WHITE, 0.25f)
            val near = exp(-max(0f, z - line) * 0.12f)
            // Where it meets the fretboard the hand's own window takes over. Bright frames sweeping over the board one after another would flash.
            val a = seen * (0.10f + 0.90f * ((z - line - 0.5f) / 5f).coerceIn(0f, 1f)) * if (z < line) max(0f, 1 + (z - line) / 0.8f) else 1f
            frames.frame(x0, x1, z, if (again) HIGH * 0.42f else HIGH, c, a * if (lost) 0.4f else if (again) 0.45f else 0.85f, 0.035f + 0.01f * near, if (again) 0.20f else 0.45f, if (again) 0.06f else 0.06f)
            s.shape?.name?.takeIf { it.isNotBlank() && !again && !lost && font.has(it) }?.let { sign(it, min(x0, x1) - 0.32f - font.width(it, NAME) / 2, HIGH * 0.86f, z, NAME, 1f, 1f, 1f, a, UPRIGHT) }
            // One label per fret in first-string order, without a list and set per chord.
            if (!again && !lost) labels@ for (i in notes.indices) {
                val f = notes[i].fret
                if (f <= 0) continue
                for (j in 0 until i) if (notes[j].fret == f) continue@labels
                sign(numberLabel(f), fret(f), 0.17f, z - 0.05f, 0.42f, 1f, 0.80f, 0.30f, a * ((z - line - 1.5f) / 3f).coerceIn(0f, 1f), UPRIGHT)
            }
        }
        if (grade == null && !again) landed(k, s, z, show)
        for (i in notes.indices) {
            val n = notes[i]
            val c = look.strings[n.string]
            val y = row(n.string)
            val x = px(n)
            val end = line + ((s.time + n.sustain - now) * pace).toFloat()
            val held = hit && z <= line && end > line
            if (n.sustain > 0.12 && end > line && (seen > 0f || hit)) {
                val to = if (n.slideTo >= 0) n.slideTo else n.slideOff
                if (trailBatch.next()) trailBatch.put(x, max(line, z), end, if (n.fret == 0) abs(x1 - x0) / 2 * 0.96f else 0.22f).put(c[0], c[1], c[2], (if (grade == null || hit) 0.7f else 0.25f) * if (n.fret == 0) 0.35f else 1f)
                    .put((n.bend * 0.30).toFloat(), if (n.has(Tech.VIBRATO)) 0.12f else 0f, if (held) 1f else 0f, if (to >= 0) 1f else 0f).put(y - 0.12f, if (to > 0) fret(to) - x else 0f, 0.35f, 0f)
                if (to > 0 && end > line + 0.4f) sign(numberLabel(to), fret(to), y + 0.36f, end, 0.38f, 1f, 1f, 1f, 0.85f * fade(end), UPRIGHT)
            }
            if (held) { shines(x, y, line + 0.5f, 0.3f, 0.25f, c, 0.6f); shake[n.string] = 1f; lit[n.string] = max(lit[n.string], 0.8f); burstHeld(n, c, now, k) }
            if (hit && n.sustain > 0.3) release(n, c, ((now - s.time - n.sustain) / show.speed).toFloat(), k)
            if (grade != null && !hit) lost(n, c, since / show.speed.toFloat(), k)
            if (hit && since in 0f..1.6f) burst(n, c, since / show.speed.toFloat(), grade, k)
            if (hit || z < line - 2f || again || a <= 0f) continue
            if (show.chosen == k) over.light(x, y - 0.55f, z, 1, WHITE, 1.8f, 0.62f, 0.55f, 0f, 0.10f, 2f)
            // A note that has arrived rests on its string until it is struck or missed.
            gem(n, c, x, y, max(z, line), if (grade != null) a * 0.7f else a, grade != null, chord, x0, x1)
        }
    }

    private fun gem(n: Note, c: FloatArray, x: Float, y: Float, z: Float, a: Float, lost: Boolean, chord: Boolean, x0: Float, x1: Float) {
        val near = exp(-max(0f, z - line) * 0.30f)
        val r = if (lost) 0.25f else c[0]; val gr = if (lost) 0.22f else c[1]; val b = if (lost) 0.26f else c[2]
        val seen = a * if (lost) 0.45f else 1f
        val glow = if (lost) 0f else 0.25f - near * 0.20f + if (n.has(Tech.ACCENT)) 0.9f else 0f
        if (n.fret == 0 && !n.has(Tech.HARMONIC)) {
            // An open string is played wherever the hand is: a bar across all of it.
            batches[5].let { if (it.next()) it.put(x, y, z, abs(x1 - x0) / 2 * 0.97f).put(r, gr, b, glow + 0.5f).put(0.05f, 0.055f, seen, 0f) }
            if (!lost) over.level(x0, x1, y, z - 0.02f, c, 0.35f * seen, 0.13f)
            if (!chord) { sign("0", (if (leftHanded) max(x0, x1) + 0.35f else min(x0, x1) - 0.35f), y, z, 0.44f, 1f, 1f, 1f, seen, UPRIGHT); shadow(x, z, c, abs(x1 - x0) / 2 * 0.9f, seen) }
            return
        }
        val kind = when { n.has(Tech.HARMONIC or Tech.PINCH) -> 1; n.has(Tech.HAMMER) -> 2; n.has(Tech.PULL) -> 3; n.has(Tech.TAP) -> 4; n.has(Tech.MUTE or Tech.PALM_MUTE) -> 5; else -> 0 }
        val w = (if (kind == 0) 0.46f else if (kind == 5) 0.42f else 0.36f) * (0.55f + 0.45f * scale)
        shines(x, y, z, w * 1.15f, 0.26f, c, 0.75f * seen)
        batches[kind].let { if (it.next()) it.put(x, y, z, w).put(r, gr, b, glow).put(0.16f, if (kind == 0 || kind == 5) 0.185f else 0.25f, seen, 0f) }
        if (n.has(Tech.MUTE)) sign("X", x, y, z - 0.2f, 0.36f, 1f, 1f, 1f, seen, UPRIGHT)
        if (n.has(Tech.PALM_MUTE)) sign("PM", x, y + 0.34f, z, 0.24f, 0.8f, 0.85f, 1f, seen * 0.9f, UPRIGHT)
        if (n.bend > 0) sign(if (n.bend % 2 == 0.0) "+${(n.bend / 2).toInt()}" else "+${(n.bend / 2).toInt()}/2".replace("+0/2", "1/2").replace("+1/2", "+1 1/2"), x, y + 0.40f, z, 0.32f, 1f, 0.9f, 0.5f, seen, UPRIGHT)
        if (chord) return
        // A note by itself stands on a stem, so that its fret can be told from afar; the fret is written at its foot.
        if (!lost) { over.post(x, 0f, y - 0.18f, z, c, 0.55f * seen, 0.022f); shadow(x, z, c, 0.6f, seen) }
        sign(numberLabel(n.fret), x, 0.20f, z - 0.08f, 0.50f, 1f, 1f, 1f, seen * 0.9f * ((z - line - 1.0f) / 3f).coerceIn(0f, 1f), UPRIGHT)
    }

    /** Tells the flash limiter of a light of the neck's own that comes near. */
    private fun shines(x: Float, y: Float, z: Float, w: Float, h: Float, c: FloatArray, light: Float) { if (z < line + 9f) lights(x, y, z, w, h, 0f, light * (0.2126f * c[0] + 0.7152f * c[1] + 0.0722f * c[2]), true) }

    private fun shadow(x: Float, z: Float, c: FloatArray, w: Float, a: Float) = under.light(x, 0.02f, z, 0, c, 0.30f * a * ((z - line) / 4f).coerceIn(0f, 1f), w, 0.6f)

    /** Where the last passes struck each note: a dot nearer than it is early, further late. Rushing shows as a drift. */
    private fun landed(k: Int, s: Strike, z: Float, show: Show) {
        val marks = show.landed.getOrNull(k) ?: return
        for (n in s.notes) marks.takeLast(5).forEachIndexed { i, ms -> under.light(px(n) + 0.55f + 0.11f * i, 0.04f, z - (ms / 1000 * pace / show.speed.toFloat()), 0, if (abs(ms) < 45) GREEN else AMBER, 1.6f, 0.10f, 0.10f) }
    }

    /** The fretboard: wood, wires and strings, the hand's place on it, and what to press next with which finger. */
    private fun board(now: Double, here: Hand, show: Show) {
        for (s in 0 until 6) { val c = look.strings[s]; if (wires.next()) wires.put(row(s), 0.034f - s * 0.0042f, shake[s] * 0.040f, 0f).put(c[0], c[1], c[2], 0.10f + shake[s] * 0.16f) }
        val next = this.part.strikes.binarySearchBy(now - 0.12) { it.time }.let { if (it < 0) -it - 1 else it }
        for (f in 0 until WIRES.size) {
            val x = wire(f)
            if (abs(x) > 9.5f) continue
            val inside = f in here.fret - 1..here.fret + here.width - 1
            front.post(x, 0.02f, HIGH - 0.02f, line, if (f == 0) WHITE else SILVER, if (f == 0) 0.55f else if (inside) 0.34f else 0.15f, if (f == 0) 0.08f else 0.030f)
            if (f == 0) continue
            val mine = f in here.fret until here.fret + here.width
            figures.sign(numberLabel(f), fret(f), -0.36f, line, 0.42f, if (mine) 1f else 0.55f, if (mine) 0.70f else 0.60f, if (mine) 0.14f else 0.75f, if (mine) 0.55f else 0.26f, UPRIGHT)
            if (f % 12 in DOTS) front.light(fret(f), HIGH / 2 - 0.10f, line, 0, WHITE, if (mine) 0.30f else 0.14f, 0.13f, 0.13f, 0f, 0f, 2f)
            if (f % 12 == 0) for (y in floatArrayOf(0.30f, 0.70f)) front.light(fret(f), HIGH * y - 0.10f, line, 0, WHITE, if (mine) 0.30f else 0.14f, 0.13f, 0.13f, 0f, 0f, 2f)
        }
        window.frame(wire(here.fret - 1), wire(here.fret + here.width - 1), line, HIGH, look.c, 0.60f, 0.040f, 0f, 0.02f)

        // The next three things to play, the nearest filling up until it is due.
        var shown = 0
        var k = next
        while (k < this.part.strikes.size && shown < 3) {
            val s = this.part.strikes[k]
            val wait = (s.time - now).toFloat()
            if (wait > 1.6f) break
            shown++
            val seen = (if (shown == 1) 1f else if (shown == 2) 0.32f else 0.12f) * show.seen(k)
            k++
            if (seen == 0f || shown > 1 && s.repeat) continue
            under_ = hand(s.time)
            val filled = (1 - wait / 1.0f).coerceIn(0f, 1f)
            for (n in s.notes) {
                val c = look.strings[n.string]
                val y = row(n.string)
                if (n.fret == 0) { front.level(wire(under_.fret - 1), wire(under_.fret + under_.width - 1), y, line, c, 0.9f * seen, 0.10f); continue }
                val w = 0.50f * (0.6f + 0.4f * scale)
                if (plate != null) batches[6].let { if (it.next()) it.put(fret(n.fret), y, line, w).put(c[0], c[1], c[2], 0.2f + filled * seen).put(0.08f, 0.21f, seen, 0f) }
                shines(fret(n.fret), y, line, w, 0.21f, c, (0.15f + 0.45f * filled) * seen)
                front.light(fret(n.fret), y - 0.21f, line, 3, c, 1.1f * seen, w, 0.21f, 0f, filled, 2f)
                if (shown == 1 && n.finger > 0) figures.sign(numberLabel(n.finger), fret(n.fret), y, line - 0.02f, 0.34f, 1f, 1f, 1f, 0.95f, UPRIGHT)
            }
        }
        under_ = here
    }

    /** What is written on the fretboard is drawn after it, in a batch of its own. */
    private fun Batch.sign(s: String, x: Float, y: Float, z: Float, height: Float, r: Float, gr: Float, b: Float, alpha: Float, tilt: Float) = letters(this, s, x, y, z, height, r, gr, b, alpha, tilt)

    override fun road(world: Int, now: Double, time: Double, beat: Float, show: Show) {
        g.state(Blend.ALPHA)
        g.use(glass)
        common(time, beat, show)
        g.matrix("uVP", vp)
        g.set("uBox", -half, half, line, far)
        g.set("uScroll", (now * pace % 1000).toFloat())
        g.set("uHalf", half)
        g.draw(quad)
        light(under, time)

        // The fretboard stands nearest, but what comes is drawn over it: a note has to be seen until it is struck.
        frame(edge)
        g.state(Blend.ALPHA)
        g.use(wood)
        g.matrix("uVP", vp)
        val nut = wire(0)
        val end = wire(WIRES.size - 1)
        g.set("uBox", max(-9.6f, min(nut, end)), min(9.6f, max(nut, end)), 0f, HIGH)
        g.set("uZ", line)
        g.set("uPan", pan * scale)
        g.set("uHigh", HIGH)
        for (s in 0 until 6) glow[s] = lit[s] * let
        g.set("uLane", *tint)
        g.set("uLit", *glow)
        g.set("uRow", *rows)
        val h = hand(now)
        val a = wire(h.fret - 1); val b = wire(h.fret + h.width - 1)
        g.set("uHand", min(a, b), max(a, b))
        g.draw(quad)
        g.use(across)
        g.matrix("uVP", vp)
        g.set("uTime", time.toFloat() % 100)
        g.set("uFar", far)
        g.set("uZ", line)
        g.set("uEnds", max(-9.6f, min(nut, end)), min(9.6f, max(nut, end)))
        wires.draw(g, strip)
        frame(window)
        light(front, time)
        frame(frames)
        trails(time)
        light(over, time)
        effects(world, time)
        gems(true)
        words(signBatch)
        words(figures)
    }

    private fun frame(b: Batch) {
        g.state(Blend.ALPHA)
        g.use(framed)
        g.matrix("uVP", vp)
        g.set("uFar", far)
        b.draw(g, quad)
    }

    /** What a string adds when it is struck lies along the whole board. */
    override fun glare() { for (s in 0 until 6) if (lit[s] > 0.02f) { val c = look.strings[s]; lights(0f, row(s) - 0.2f, line, half, 0.4f, 0f, lit[s] * 0.10f * (0.2126f * c[0] + 0.7152f * c[1] + 0.0722f * c[2])) } }

    override fun ring(px: Float, py: Float): Int {
        if (vp[15] == 0f && vp[0] == 0f) return -1
        fun high(y: Float) = (0.5f - (vp[5] * y + vp[9] * line + vp[13]) / (vp[7] * y + vp[11] * line + vp[15]) * 0.5f) * height
        val s = (0 until 6).minByOrNull { abs(high(row(it)) - py) }!!
        return if (abs(high(row(s)) - py) < abs(high(0f) - high(STEP)) * 0.75f) s else -1
    }

    /** Where on the road a note is at a moment, across it, and how far the road reaches: for looking whether it can be seen. */
    internal fun place(n: Note, at: Double, now: Double): Float { aim(now); under_ = hand(at); return px(n) }
    internal val reaches get() = half
    internal fun looksAt(now: Double): Pair<Float, Float> { aim(now); return pan to scale }

    private fun mix(a: FloatArray, b: FloatArray, t: Float) = FloatArray(3) { a[it] + (b[it] - a[it]) * t }

    private companion object {
        // Hand ranges can extend beyond the largest playable note. Never clamp a label.
        val NUMBER_LABELS = Array(Feedpak.MAX_FRET + 1) { it.toString() }
        fun numberLabel(value: Int) = NUMBER_LABELS.getOrNull(value) ?: value.toString()

        const val STEP = 0.46f
        const val FOOT = 0.42f
        const val HIGH = FOOT * 2 + STEP * 5
        const val NAME = 0.80f
        const val GRID = 60
        /** Half the time that is smoothed over, and how far it looks ahead, in places of the grid. */
        const val SMOOTH = 24
        const val LEAD = 6
        const val UPRIGHT = 1.45f
        val DOTS = setOf(3, 5, 7, 9)
        val SILVER = floatArrayOf(.72f, .66f, .58f)
        val GREY = floatArrayOf(.35f, .33f, .38f)
        /** Where the wires are, from the nut on: a little closer together each time, as on a guitar, but not as much. */
        val WIRES = FloatArray(27).also { w -> var step = 1.66f; for (f in 1 until w.size) { w[f] = w[f - 1] + step; step *= 0.978f } }
    }
}
