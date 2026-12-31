package fingersonfire.fx

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Keeps flashes within what is safe, area by area. WCAG 2.3.1 allows at most three in any second: a flash is a
 * rise and a fall in brightness of a tenth or more, and it counts when a quarter of any stretch of the picture
 * about a third as wide and as high does it together.
 *
 * What effects add is worked out on a coarse map before it is drawn. As long as an area has flashes to spare,
 * everything is let through; after that, only as much as stays below a tenth there. The figures are a little
 * stricter than the rule, for the map is an estimate; `tools/film.sh` measures the drawn picture itself.
 */
class FlashMap(private val rise: Float = RISE, private val enough: Int = ENOUGH, private val window: Double = WINDOW, private val many: Int = MOST) {
    private val asked = FloatArray(W * H)
    private val base = FloatArray(W * H)
    private val high = FloatArray(W * H)
    /** 1 while a cell is up, -1 while it is down. */
    private val way = ByteArray(W * H) { -1 }
    private val sum = IntArray((W + 1) * (H + 1))
    private val times = Array((W - ACROSS + 1) * (H - DOWN + 1)) { DoubleArray(many) { -10.0 } }
    /** When the last flashes of each area were over, or began if they are not: a flash counts when it is complete. */
    private val next = IntArray(times.size)
    private val full = BooleanArray(times.size)
    private val up = BooleanArray(times.size)
    /** The fewest cells lit since an area went down, or the most since it came up. */
    private val turn = IntArray(times.size)
    private var gain = 1f
    private val most = FloatArray(W * H) { CEILING }

    /** How bright effects may get at a place of the picture, both from 0 to 1 from the bottom left: beside the road more than over it. */
    fun ceilings(at: (Float, Float) -> Float) { for (k in 0 until W * H) most[k] = at((k % W + 0.5f) / W, (k / W + 0.5f) / H) }

    /** Light that is there whatever this map allows: the notes themselves. It uses up flashes like any other, and effects have to make room. */
    private val own = FloatArray(W * H)

    /** Forgets what this frame asked for. */
    fun clear() { asked.fill(0f); own.fill(0f) }

    /** Light of [amount] over an oval at [x], [y] of the picture, both from 0 to 1, [w] and [h] to its edges. */
    fun add(x: Float, y: Float, w: Float, h: Float, amount: Float, fixed: Boolean = false) {
        val asked = if (fixed) own else asked
        val rx = abs(w) * W
        val ry = abs(h) * H
        val cx = x * W
        val cy = y * H
        if (rx <= 0f || ry <= 0f || amount <= 0f) return
        // What is smaller than a cell lights only its share of it.
        val share = amount * min(1f, 2 * rx) * min(1f, 2 * ry)
        val left = max(0, (cx - rx).toInt())
        val right = min(W - 1, (cx + rx).toInt())
        if (left > right) return
        val width = max(rx, 0.5f)
        val height = max(ry, 0.5f)
        for (j in max(0, (cy - ry).toInt())..min(H - 1, (cy + ry).toInt())) {
            val dy = (j + 0.5f - cy) / height
            val dy2 = dy * dy
            if (dy2 >= 1.2f) continue
            for (i in left..right) {
                val dx = (i + 0.5f - cx) / width
                val d = dx * dx + dy2
                if (d < 1.2f) asked[j * W + i] += share * (1.2f - d) / 1.2f
            }
        }
    }

    private fun shown(k: Int, g: Float): Float { val a = asked[k] * g; return own[k] + a * most[k] / (most[k] + a) }

    /** How much of it may be drawn at [seconds], from 0 to 1. */
    fun allow(seconds: Double): Float {
        var g = 1f
        // Areas that have had their flashes: the largest share of the light that adds no other.
        var anyFull = false
        for (a in times.indices) {
            full[a] = times[a].all { seconds - it < window }
            if (full[a]) anyFull = true
        }
        if (anyFull) while (g > 0.04f && breaks(g)) g *= 0.75f
        if (g <= 0.04f) g = 0f
        // It comes back slowly: a sudden return would itself be a flash.
        gain = min(g, gain + 0.08f)
        settle(gain, seconds)
        return gain
    }

    // Build the area sums in one pass without boxing a cell index for each predicate call.
    private inline fun count(rises: (Int) -> Boolean) {
        for (j in 0 until H) {
            var row = 0
            for (i in 0 until W) {
                if (rises(j * W + i)) row++
                sum[(j + 1) * (W + 1) + i + 1] = sum[j * (W + 1) + i + 1] + row
            }
        }
    }
    private fun within(i: Int, j: Int): Int = sum[(j + DOWN) * (W + 1) + i + ACROSS] - sum[j * (W + 1) + i + ACROSS] - sum[(j + DOWN) * (W + 1) + i] + sum[j * (W + 1) + i]

    private fun breaks(g: Float): Boolean {
        // All that would be up, not only what rises now: else an area could light up a few cells at a time.
        count { k -> shown(k, g) > base[k] + rise }
        for (j in 0..H - DOWN) for (i in 0..W - ACROSS) { val a = j * (W - ACROSS + 1) + i; if (full[a] && !up[a] && within(i, j) >= turn[a] + enough) return true }
        // Within an area that is up already, cells that have gone down may not come up again together either.
        count { k -> way[k] < 0 && shown(k, g) > base[k] + rise }
        for (j in 0..H - DOWN) for (i in 0..W - ACROSS) { val a = j * (W - ACROSS + 1) + i; if (full[a] && up[a] && within(i, j) >= enough) return true }
        return false
    }

    /** Takes note of what is drawn after all. */
    private fun settle(g: Float, seconds: Double) {
        for (k in 0 until W * H) {
            val v = shown(k, g)
            if (way[k] < 0) { if (v > base[k] + rise) { way[k] = 1; high[k] = v } else base[k] = min(base[k], v) }
            else if (v < high[k] - rise) { way[k] = -1; base[k] = v } else high[k] = max(high[k], v)
        }
        count { k -> way[k] > 0 }
        for (j in 0..H - DOWN) for (i in 0..W - ACROSS) {
            val a = j * (W - ACROSS + 1) + i
            val lit = within(i, j)
            // Up or down is when a quarter of the area has gone that way, wherever it was before.
            if (up[a]) { if (lit <= turn[a] - enough) { up[a] = false; turn[a] = lit; times[a][(next[a] + many - 1) % many] = seconds } else turn[a] = max(turn[a], lit) }
            else if (lit >= turn[a] + enough) { up[a] = true; turn[a] = lit; times[a][next[a]] = seconds; next[a] = (next[a] + 1) % many } else turn[a] = min(turn[a], lit)
        }
    }

    /** What was let through in a cell of the map, for measuring how good the estimate is. */
    fun guess(k: Int) = shown(k, gain)

    companion object {
        const val W = 32
        const val H = 18
        private const val ACROSS = 11
        private const val DOWN = 6
        /** Of an area's 66 cells; the rule says a quarter, 16 and a half. */
        private const val ENOUGH = 8
        private const val MOST = 1
        /** One large flash and then a rest, rather than three at once: the rest leaves room for the estimate being off. With these figures none of 192 demands, of every speed and place, got a third flash through in a second; see `limits` in EffectTest.kt. */
        private const val WINDOW = 0.75
        /** The rule says a tenth. The estimate is right on average and off by about 0.05 in single cells, so fewer cells than the rule names are enough. */
        const val RISE = 0.07f
        /** Effects are held below this; see the shader that lays them over the road. */
        const val CEILING = 0.42f
    }
}
