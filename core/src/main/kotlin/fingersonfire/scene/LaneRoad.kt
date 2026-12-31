package fingersonfire.scene

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import fingersonfire.chart.*
import fingersonfire.gfx.*
import fingersonfire.rules.Grade

/**
 * The neck lying down: strings are lanes, low string on the left; notes come from the horizon to the strike line;
 * and nearest the player lies the fretboard, showing the frets under the hand and which of them to press.
 */
class LaneRoad(g: Gfx, part: Part, width: Int, height: Int, gear: Gear, strings: Array<FloatArray>) : Highway(g, part, width, height, gear, strings) {
    override val line = 0f
    override val half = HALF
    override val edges = 0.03f to 1.02f
    override val reach = 2.1f
    private val neck = g.shader(Shaders.NECK_VS, Shaders.NECK_FS)
    private val laneTint = FloatArray(18)
    private val laneLit = FloatArray(6)

    private fun x(string: Int) = (Lanes.of(string, leftHanded) - 2.5f) * LANE
    override fun px(n: Note) = x(n.string)
    override fun py(n: Note) = 0f

    override fun glare() {
        for (s in 0 until 6) if (lit[s] > 0.02f) { val c = look.strings[s]; val a = lit[s] * LANE_LIGHT * (0.2126f * c[0] + 0.7152f * c[1] + 0.0722f * c[2]); var z = -3f; while (z < 12f) { lights(x(s), 0f, z, LANE * 0.5f, 0f, 1.6f, a * exp(-max(z, 0f) * 0.16f)); z += 3f } }
    }

    override fun road(world: Int, now: Double, time: Double, beat: Float, show: Show) {
        g.state(Blend.ALPHA)
        g.use(neck)
        common(time, beat, show)
        g.matrix("uVP", vp)
        g.set("uBox", -HALF, HALF, NEAR, far)
        g.set("uScroll", (now * pace % 1000).toFloat())
        g.set("uHalf", HALF)
        for (l in 0 until 6) { val s = Lanes.of(l, leftHanded); look.strings[s].copyInto(laneTint, l * 3); laneLit[l] = lit[s] * let }
        g.set("uLane", *laneTint)
        g.set("uLit", *laneLit)
        g.draw(quad)

        light(under, time)
        g.state(Blend.ALPHA)
        g.use(strings)
        g.matrix("uVP", vp)
        g.set("uTime", time.toFloat() % 100)
        g.set("uNear", NEAR)
        g.set("uFar", far)
        stringBatch.draw(g, strip)
        trails(time)
        light(over, time)
        effects(world, time)
        // The notes go on top of all of it.
        gems(false)
        words(signBatch)
    }

    /** The string whose ring on the strike line lies under a place on the picture, or -1. */
    override fun ring(px: Float, py: Float): Int {
        if (vp[15] == 0f && vp[0] == 0f) return -1
        fun row(r: Int, x: Float) = vp[r] * x + vp[12 + r]
        val w = row(3, 0f)
        val y = (0.5f - row(1, 0f) / w * 0.5f) * height
        if (abs(py - y) > height * 0.11f) return -1
        return (0 until 6).firstOrNull { s -> abs((row(0, x(s)) / w * 0.5f + 0.5f) * width - px) < abs(row(0, x(0)) - row(0, x(1))) / w * 0.25f * width } ?: -1
    }

    override fun fill(now: Double, show: Show) {
        val seconds = far / pace

        // Bars and beats across the road.
        val firstBeat = part.beats.firstMatching { ((it.time - now) * pace).toFloat() >= 0f }
        for (i in firstBeat until part.beats.size) {
            val b = part.beats[i]
            val z = ((b.time - now) * pace).toFloat()
            if (z > far) break
            under.light(0f, 0.01f, z, 5, look.b, if (b.bar >= 0) 0.42f else 0.13f, HALF * 0.97f, if (b.bar >= 0) 0.06f else 0.035f)
        }

        val hand = part.hands.lastOrNull { it.start <= now + 0.05 } ?: part.hands.firstOrNull()
        val low = max(1, (hand?.fret ?: 1).let { if ((hand?.width ?: 4) >= ROWS) it else it })
        val first = part.strikes.binarySearchBy(now - 1.2) { it.time }.let { if (it < 0) -it - 1 else it }
        val end = part.strikes.firstMatching { it.time > now + seconds }
        for (k in end - 1 downTo max(0, first - 3)) {
            strike(k, part.strikes[k], now, show, low)
        }
        plates(now)
        board(now, low, show)
        for (l in 0 until 6) {
            val c = look.strings[l]
            if (stringBatch.next()) stringBatch.put(x(l), 0.050f - l * 0.0055f, shake[l] * 0.07f, 0f).put(c[0], c[1], c[2], 0.10f + shake[l] * 0.7f)
        }
    }

    private fun strike(k: Int, s: Strike, now: Double, show: Show, low: Int) {
        val z = ((s.time - now) * pace).toFloat()
        val grade = show.grades[k]
        val since = if (grade != null) (now - show.at[k]).toFloat() else 0f
        val hit = grade != null && grade.points > 0
        val notes = s.notes
        // A chord's notes are one thing: a bar joins them.
        if (notes.size > 1 && !hit && z > -2.5f && show.seen(k) > 0f) {
            val a = min(x(notes.first().string), x(notes.last().string)); val b = max(x(notes.first().string), x(notes.last().string))
            batches[5].let { if (it.next()) it.put((a + b) / 2, 0.02f, z, (b - a) / 2 + 0.2f).put(0.55f, 0.6f, 0.75f, 0.5f).put(0.10f, 0.10f, fade(z), 0f) }
            s.shape?.name?.takeIf { it.isNotBlank() && !s.repeat && font.has(it) }?.let { sign(it, a - 0.95f, 0.3f, z, 0.5f, 1f, 1f, 1f, fade(z)) }
        }
        if (grade == null) landed(k, s, z, show)
        for (n in notes) {
            val c = look.strings[n.string]
            val end = ((s.time + n.sustain - now) * pace).toFloat()
            val held = hit && z <= 0f && end > 0f
            if (n.sustain > 0.12 && end > 0f && (show.seen(k) > 0f || hit)) {
                if (trailBatch.next()) trailBatch.put(x(n.string), max(0f, z), end, 0.30f).put(c[0], c[1], c[2], if (grade == null || hit) 1f else 0.25f)
                    .put((n.bend * 0.45).toFloat(), if (n.has(Tech.VIBRATO)) 0.16f else 0f, if (held) 1f else 0f, if (n.slideTo >= 0 || n.slideOff >= 0) 1f else 0f).put(0f, 0f, 0f, 0f)
                val to = if (n.slideTo >= 0) n.slideTo else n.slideOff
                if (to >= 0 && end > 0.4f) sign("$to", x(n.string), 0.35f, end, 0.46f, 1f, 1f, 1f, 0.85f * fade(end))
            }
            if (held) { shake[n.string] = 1f; lit[n.string] = max(lit[n.string], 0.8f); burstHeld(n, c, now, k) }
            if (hit && n.sustain > 0.3) release(n, c, ((now - s.time - n.sustain) / show.speed).toFloat(), k)
            if (grade != null && !hit) lost(n, c, since / show.speed.toFloat(), k)
            if (hit && since in 0f..1.6f) burst(n, c, since / show.speed.toFloat(), grade, k)
            if (hit) continue
            if (z < -2.8f) continue
            if (show.chosen == k) over.light(x(n.string), 0.12f, z, 1, WHITE, 2.2f, 0.80f, 0.70f, 0f, 0.10f)
            gem(n, c, z, grade, low, show.seen(k))
        }
    }

    private fun gem(n: Note, c: FloatArray, z: Float, grade: Grade?, low: Int, seen: Float) {
        if (seen <= 0f) return
        val lost = grade != null
        val a = fade(z) * seen * if (lost) 0.45f else 1f
        val r = if (lost) 0.25f else c[0]; val gr = if (lost) 0.22f else c[1]; val b = if (lost) 0.26f else c[2]
        val px = x(n.string)
        val y = 0.10f + if (z > 0) 0f else 0f
        val approach = exp(-max(0f, z) * 0.35f)
        val open = n.fret == 0 && !n.has(Tech.HARMONIC)
        val kind = when { n.has(Tech.HARMONIC or Tech.PINCH) -> 1; n.has(Tech.HAMMER) -> 2; n.has(Tech.PULL) -> 3; n.has(Tech.TAP) -> 4; n.has(Tech.MUTE or Tech.PALM_MUTE) -> 5; else -> 0 }
        val w = if (open) 0.60f else if (kind == 5) 0.44f else 0.52f
        batches[kind].let { if (it.next()) it.put(px, y, z, w).put(r, gr, b, (if (lost) 0f else 0.25f + approach * 0.28f + if (n.has(Tech.ACCENT)) 0.9f else 0f)).put(if (open) 0.12f else 0.24f, 0.40f, a, 0f) }
        if (!lost) under.light(px, 0.02f, z, 0, c, (0.30f + 0.16f * approach) * seen, LANE * 0.62f, 1.0f)
        val top = y + (if (open) 0.12f else 0.24f) + 0.16f
        val size = if (n.fret > 9) 0.52f else 0.62f
        if (n.has(Tech.MUTE)) sign("X", px, top, z, 0.6f, 1f, 1f, 1f, a) else sign("${n.fret}", px, top, z, size, 1f, 1f, 1f, a)
        if (n.has(Tech.PALM_MUTE)) sign("PM", px, top - 0.05f, z - 0.72f, 0.26f, 0.8f, 0.85f, 1f, a * 0.9f)
        if (n.bend > 0) sign(if (n.bend % 2 == 0.0) "+${(n.bend / 2).toInt()}" else "+${(n.bend / 2).toInt()}/2".replace("+0/2", "1/2").replace("+1/2", "+1 1/2"), px, top + 0.62f, z, 0.34f, 1f, 0.9f, 0.5f, a)
    }

    /** Where the last passes struck each note: a dot before it is early, after it late. Rushing shows as a drift. */
    private fun landed(k: Int, s: Strike, z: Float, show: Show) {
        val marks = show.landed.getOrNull(k) ?: return
        for (n in s.notes) marks.takeLast(5).forEachIndexed { i, ms -> under.light(x(n.string) + 0.62f + 0.11f * i, 0.04f, z - (ms / 1000 * pace / show.speed.toFloat()) , 0, if (abs(ms) < 45) GREEN else AMBER, 1.6f, 0.10f, 0.10f) }
    }

    /** The strike line: a plate on each string, waking as its note comes near. */
    private fun plates(now: Double) {
        over.light(0f, 0.06f, 0f, 5, look.c, 0.9f, HALF * 0.98f, 0.05f)
        under.light(0f, 0.02f, 0f, 4, look.c, 0.30f, HALF * 1.5f, 0.9f, 0f)
        val first = part.strikes.firstMatching { it.time > now - 0.05 }
        for (l in 0 until 6) {
            var near = 0f
            for (i in first until part.strikes.size) {
                val s = part.strikes[i]
                if (s.time >= now + 0.6) break
                if (s.notes.any { it.string == l }) {
                    near = exp(-abs(s.time - now) * 5).toFloat()
                    break
                }
            }
            if (plate != null) { val c = look.strings[l]; if (batches[6].next()) batches[6].put(x(l), 0.0f, 0f, 0.62f + near * 0.06f).put(c[0], c[1], c[2], 0.1f + near).put(0.14f, 0.56f, 1f, 0f) }
            over.light(x(l), 0.08f, 0f, 1, look.strings[l], (0.55f + near * 0.9f) * if (plate != null) 0.4f else 1f, 0.60f + near * 0.06f, 0.50f + near * 0.06f, 0f, 0.09f)
            under.light(x(l), 0.03f, 0f, 0, look.strings[l], 0.22f + near * 0.15f, 0.7f, 0.6f)
        }
    }

    /** The fretboard at the player's edge: the frets under the hand, a row each, and the ones to press filling up. */
    private fun board(now: Double, low: Int, show: Show) {
        for (r in 0 until ROWS) {
            val z = BOARD - r * ROW
            under.light(0f, 0.03f, z - ROW / 2, 5, look.b, 0.16f, HALF * 0.97f, 0.022f)
            val fret = low + r
            val dot = fret % 12 in setOf(3, 5, 7, 9) || fret % 12 == 0
            sign("$fret", -HALF - 0.42f, 0.05f, z, 0.36f, if (dot) 1f else 0.62f, if (dot) 0.95f else 0.66f, if (dot) 0.8f else 0.75f, if (dot) 1f else 0.7f, 0.5f)
        }
        under.light(0f, 0.03f, BOARD + ROW / 2, 5, look.b, 0.30f, HALF * 0.97f, 0.03f)
        var shown = 0
        var last = -1.0
        val first = part.strikes.firstMatching { it.time >= now - 0.12 }
        for (at in first until part.strikes.size) {
            val s = part.strikes[at]
            if (s.time > now + 1.6 || shown >= 3) break
            if (s.time != last) shown++
            last = s.time
            val wait = (s.time - now).toFloat()
            val k = (if (shown == 1) 1f else if (shown == 2) 0.34f else 0.13f) * show.seen(at)
            if (k == 0f) continue
            for (n in s.notes) {
                val c = look.strings[n.string]
                if (n.fret == 0) { over.light(x(n.string), 0.06f, BOARD + 0.02f, 1, c, 1.1f * k, 0.46f, 0.26f, 0f, 0.12f); continue }
                val row = n.fret - low
                val inside = row in 0 until ROWS
                val z = BOARD - row.coerceIn(0, ROWS - 1) * ROW
                over.light(x(n.string), 0.06f, z, 3, c, (if (inside) 1.7f else 0.8f) * k, LANE * 0.42f, ROW * 0.44f, 0f, (1 - wait / 1.0f).coerceIn(0f, 1f))
                if (shown == 1) {
                    val f = if (n.finger > 0) n.finger else 0
                    if (!inside) sign(if (row < 0) "<${n.fret}" else ">${n.fret}", x(n.string), 0.1f, z, 0.4f, 1f, 1f, 1f, 1f) else if (f > 0) sign("$f", x(n.string), 0.1f, z, 0.38f, 1f, 1f, 1f, 0.95f)
                }
            }
        }
    }
}
