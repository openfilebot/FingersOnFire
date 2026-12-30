package fingersonfire.own

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * A QR code (ISO 18004) of a text, for a phone to read off the screen: bytes, medium error correction, up to
 * version 20. [size] modules a side; [dark] says which are dark.
 */
class Qr(text: String) {
    private val version: Int
    val size: Int
    private val on: Array<BooleanArray>
    private val fixed: Array<BooleanArray>

    fun dark(x: Int, y: Int) = on[y][x]

    init {
        val data = text.toByteArray()
        version = (1..20).firstOrNull { data.size + (if (it < 10) 2 else 3) <= room(it) } ?: throw IllegalArgumentException("too long for a code")
        size = version * 4 + 17
        on = Array(size) { BooleanArray(size) }
        fixed = Array(size) { BooleanArray(size) }
        patterns()
        lay(protect(pack(data)))
        // The mask that leaves the fewest confusing patches.
        val best = (0..7).minByOrNull { mask(it); val p = penalty(); mask(it); p }!!
        mask(best)
        format(best)
    }

    private fun raw(v: Int): Int { var n = (16 * v + 128) * v + 64; if (v >= 2) { val a = v / 7 + 2; n -= (25 * a - 10) * a - 55; if (v >= 7) n -= 36 }; return n / 8 }
    private fun room(v: Int) = raw(v) - EXTRA[v] * BLOCKS[v]

    private fun pack(b: ByteArray): ByteArray {
        val bits = ArrayList<Boolean>()
        fun put(v: Int, n: Int) { for (k in n - 1 downTo 0) bits += v shr k and 1 != 0 }
        put(4, 4)
        put(b.size, if (version < 10) 8 else 16)
        for (x in b) put(x.toInt() and 255, 8)
        val most = room(version) * 8
        put(0, min(4, most - bits.size))
        while (bits.size % 8 != 0) bits += false
        var pad = 0xEC
        while (bits.size < most) { put(pad, 8); pad = pad xor 0xFD }
        return ByteArray(bits.size / 8) { i -> var v = 0; for (k in 0..7) v = v shl 1 or if (bits[i * 8 + k]) 1 else 0; v.toByte() }
    }

    /** Splits the data into blocks, adds to each what repairs it, and mixes them so that a stain hits each a little. */
    private fun protect(data: ByteArray): ByteArray {
        val n = BLOCKS[version]; val extra = EXTRA[version]; val total = raw(version)
        val short = n - total % n; val long = total / n
        val by = divisor(extra)
        var at = 0
        val blocks = List(n) { i -> val d = data.copyOfRange(at, at + long - extra + if (i < short) 0 else 1); at += d.size; d to remainder(d, by) }
        val out = java.io.ByteArrayOutputStream()
        for (i in 0..long - extra) for ((d, _) in blocks) if (i < d.size) out.write(d[i].toInt())
        for (i in 0 until extra) for ((_, e) in blocks) out.write(e[i].toInt())
        return out.toByteArray()
    }

    private fun times(a: Int, b: Int): Int { var z = 0; for (i in 7 downTo 0) { z = z shl 1 xor (z ushr 7) * 0x11D; z = z xor (b ushr i and 1) * a }; return z }
    private fun divisor(n: Int): IntArray { val r = IntArray(n); r[n - 1] = 1; var root = 1; repeat(n) { for (j in r.indices) { r[j] = times(r[j], root); if (j + 1 < n) r[j] = r[j] xor r[j + 1] }; root = times(root, 2) }; return r }
    private fun remainder(d: ByteArray, by: IntArray): ByteArray {
        val r = IntArray(by.size)
        for (b in d) { val f = (b.toInt() and 255) xor r[0]; r.copyInto(r, 0, 1); r[r.size - 1] = 0; for (i in r.indices) r[i] = r[i] xor times(by[i], f) }
        return ByteArray(r.size) { r[it].toByte() }
    }

    private fun set(x: Int, y: Int, v: Boolean) { if (x in 0 until size && y in 0 until size) { on[y][x] = v; fixed[y][x] = true } }

    private fun patterns() {
        for (i in 0 until size) { set(6, i, i % 2 == 0); set(i, 6, i % 2 == 0) }
        for ((cx, cy) in listOf(3 to 3, size - 4 to 3, 3 to size - 4)) for (dy in -4..4) for (dx in -4..4) { val d = max(abs(dx), abs(dy)); set(cx + dx, cy + dy, d != 2 && d != 4) }
        if (version >= 2) {
            val n = version / 7 + 2
            val step = (version * 8 + n * 3 + 5) / (n * 4 - 4) * 2
            val at = IntArray(n) { if (it == 0) 6 else size - 7 - (n - 1 - it) * step }
            for (i in at.indices) for (j in at.indices) if (!(i == 0 && j == 0 || i == 0 && j == n - 1 || i == n - 1 && j == 0)) for (dy in -2..2) for (dx in -2..2) set(at[i] + dx, at[j] + dy, max(abs(dx), abs(dy)) != 1)
        }
        format(0)
        if (version >= 7) {
            var r = version
            repeat(12) { r = r shl 1 xor (r ushr 11) * 0x1F25 }
            val bits = version shl 12 or r
            for (i in 0..17) { val v = bits ushr i and 1 != 0; val a = size - 11 + i % 3; val b = i / 3; set(a, b, v); set(b, a, v) }
        }
    }

    /** Which correction and mask are used, twice. Medium correction is written as 0. */
    private fun format(mask: Int) {
        var r = mask
        repeat(10) { r = r shl 1 xor (r ushr 9) * 0x537 }
        val bits = (mask shl 10 or r) xor 0x5412
        fun bit(i: Int) = bits ushr i and 1 != 0
        for (i in 0..5) set(8, i, bit(i))
        set(8, 7, bit(6)); set(8, 8, bit(7)); set(7, 8, bit(8))
        for (i in 9..14) set(14 - i, 8, bit(i))
        for (i in 0..7) set(size - 1 - i, 8, bit(i))
        for (i in 8..14) set(8, size - 15 + i, bit(i))
        set(8, size - 8, true)
    }

    private fun lay(b: ByteArray) {
        var i = 0
        var right = size - 1
        while (right >= 1) {
            if (right == 6) right = 5
            for (v in 0 until size) for (j in 0..1) {
                val x = right - j
                val y = if (right + 1 and 2 == 0) size - 1 - v else v
                if (!fixed[y][x] && i < b.size * 8) { on[y][x] = b[i ushr 3].toInt() ushr (7 - (i and 7)) and 1 != 0; i++ }
            }
            right -= 2
        }
    }

    private fun mask(m: Int) {
        for (y in 0 until size) for (x in 0 until size) if (!fixed[y][x]) {
            val flip = when (m) { 0 -> (x + y) % 2 == 0; 1 -> y % 2 == 0; 2 -> x % 3 == 0; 3 -> (x + y) % 3 == 0; 4 -> (x / 3 + y / 2) % 2 == 0; 5 -> x * y % 2 + x * y % 3 == 0; 6 -> (x * y % 2 + x * y % 3) % 2 == 0; else -> ((x + y) % 2 + x * y % 3) % 2 == 0 }
            if (flip) on[y][x] = !on[y][x]
        }
    }

    private fun penalty(): Int {
        var p = 0
        for (way in 0..1) for (a in 0 until size) {
            var run = 0
            var bits = 0
            for (b in 0 until size) {
                val v = if (way == 0) on[a][b] else on[b][a]
                val before = b > 0 && v == if (way == 0) on[a][b - 1] else on[b - 1][a]
                run = if (before) run + 1 else 1
                if (run == 5) p += 3 else if (run > 5) p++
                bits = (bits shl 1 or if (v) 1 else 0) and 0x7FF
                // What looks like the corner marks would confuse a reader.
                if (b >= 10 && (bits == 0x05D || bits == 0x5D0)) p += 40
            }
        }
        for (y in 0 until size - 1) for (x in 0 until size - 1) if (on[y][x] == on[y][x + 1] && on[y][x] == on[y + 1][x] && on[y][x] == on[y + 1][x + 1]) p += 3
        val share = on.sumOf { r -> r.count { it } } * 20.0 / (size * size)
        return p + (abs(share - 10).toInt()) * 10
    }

    private companion object {
        val EXTRA = intArrayOf(0, 10, 16, 26, 18, 24, 16, 18, 22, 22, 26, 30, 22, 22, 24, 24, 28, 28, 26, 26, 26)
        val BLOCKS = intArrayOf(0, 1, 1, 1, 2, 2, 4, 4, 4, 5, 5, 5, 8, 9, 9, 10, 10, 11, 13, 14, 16)
    }
}
