package fingersonfire.gfx

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * The game's own display letters: straight strokes with cut corners, drawn as distances so that they stay
 * sharp at any size. Capitals, figures and signs; other text uses the system's font.
 */
class StrokeFont {
    /** Corners of a letter's cell in the picture, and how far to move on after it (in heights). */
    class Glyph(val u0: Float, val v0: Float, val u1: Float, val v1: Float, val advance: Float)

    private val glyphs = arrayOfNulls<Glyph>(128)
    val pixels = ByteArray(SIZE * SIZE)

    private fun lookup(c: Char) = glyphs.getOrNull(c.code) ?: glyphs.getOrNull(c.uppercaseChar().code)
    operator fun get(c: Char): Glyph = lookup(c) ?: glyphs['?'.code]!!
    fun has(s: String) = s.all { lookup(it) != null }
    fun width(s: String, height: Float, spacing: Float = 0f) = s.sumOf { (this[it].advance + spacing).toDouble() }.toFloat() * height

    init {
        glyphs[' '.code] = Glyph(0f, 0f, 0f, 0f, 0.4f)
        STROKES.lineSequence().filter { it.length > 2 }.forEachIndexed { k, line ->
            val cx = k % COLUMNS * CELL; val cy = k / COLUMNS * CELL
            val strokes = line.drop(2).trim().split(' ').filter { it.isNotEmpty() }.map { s -> s.map { "0123456789abcdefghijklmno".indexOf(it) } }
            val right = strokes.flatten().maxOf { it % 5 }
            for (y in 0 until CELL) for (x in 0 until CELL) {
                // The cell is 1.5 heights wide, with the letter from a quarter to three quarters of the way.
                val px = (x + 0.5f) / CELL * 1.5f - 0.25f; val py = (y + 0.5f) / CELL * 1.5f - 0.25f
                var d = 9f
                for (s in strokes) for (i in 0 until max(1, s.size - 1)) d = min(d, distance(px, py, s[i], s[min(i + 1, s.size - 1)]))
                pixels[(cy + y) * SIZE + cx + x] = ((0.5f - (d - WEIGHT) * 3f) * 255).toInt().coerceIn(0, 255).toByte()
            }
            glyphs[line[0].code] = Glyph(cx / S, cy / S, (cx + CELL) / S, (cy + CELL) / S, right * STEP + 0.3f)
        }
        star(glyphs.count { it != null } - 1)
    }

    /** A filled star, under the name *. */
    private fun star(k: Int) {
        val cx = k % COLUMNS * CELL; val cy = k / COLUMNS * CELL
        val px = FloatArray(10) { 0.5f + (if (it % 2 == 0) 0.54f else 0.225f) * kotlin.math.sin(it * kotlin.math.PI / 5).toFloat() }
        val py = FloatArray(10) { 0.53f - (if (it % 2 == 0) 0.54f else 0.225f) * kotlin.math.cos(it * kotlin.math.PI / 5).toFloat() }
        for (y in 0 until CELL) for (x in 0 until CELL) {
            val qx = (x + 0.5f) / CELL * 1.5f - 0.25f; val qy = (y + 0.5f) / CELL * 1.5f - 0.25f
            var d = 9f; var inside = false
            for (i in 0..9) {
                val j = (i + 1) % 10; val ex = px[j] - px[i]; val ey = py[j] - py[i]
                val t = (((qx - px[i]) * ex + (qy - py[i]) * ey) / (ex * ex + ey * ey)).coerceIn(0f, 1f)
                val dx = qx - px[i] - ex * t; val dy = qy - py[i] - ey * t
                d = min(d, sqrt(dx * dx + dy * dy))
                if ((py[i] > qy) != (py[j] > qy) && qx < px[i] + ex * (qy - py[i]) / ey) inside = !inside
            }
            pixels[(cy + y) * SIZE + cx + x] = ((0.5f + (if (inside) d else -d) * 3f) * 255).toInt().coerceIn(0, 255).toByte()
        }
        glyphs['*'.code] = Glyph(cx / S, cy / S, (cx + CELL) / S, (cy + CELL) / S, 1.12f)
    }

    private fun distance(x: Float, y: Float, a: Int, b: Int): Float {
        val ax = a % 5 * STEP; val ay = a / 5 * 0.25f; val bx = b % 5 * STEP - ax; val by = b / 5 * 0.25f - ay
        val l = bx * bx + by * by
        val t = if (l == 0f) 0f else (((x - ax) * bx + (y - ay) * by) / l).coerceIn(0f, 1f)
        val dx = x - ax - bx * t; val dy = y - ay - by * t
        return sqrt(dx * dx + dy * dy)
    }

    companion object {
        const val SIZE = 1024
        private const val S = 1024f
        private const val CELL = 128
        private const val COLUMNS = 8
        private const val STEP = 0.145f
        private const val WEIGHT = 0.075f

        // Points on a grid of 5 by 5, row by row from the top left: 0 1 2 3 4 / 5 6 7 8 9 / a b c d e / f g h i j / k l m n o
        private const val STROKES = """
0 128imlf51
1 51l
2 5128kn
3 03bcimlf
4 m2fi
5 30acimk
6 315flmica
7 03l
8 128cb51 bflmic
9 db5128imk
A k5128n ad
B 028cimk0 ac
C 315fln
D 028imk0
E 30kn ac
F 30k ac
G 315flndc
H 0k 3n ad
I 0k
J 3imlf
K 0k 3an
L 0kn
M k0c4o
N k0n3
O 128imlf51
P k028ca
Q 128imlf51 hn
R k028ca bn
S 315bcimk
T 04 2m
U 0kn3
V 0m4
W 0lcn4
X 0n 3k
Y 0c4 cm
Z 03kn
. k
, gk
! 0a k
? 5128bg l
: 5 f
- ac
+ ac 6g
/ 3k
% 0 3k n
' 05
# 1l 3n 59 fj
( 15fl
) 06gk
< 2am
> 0ck
= 58 fi
& n517fld
_ kn
"""
    }
}
