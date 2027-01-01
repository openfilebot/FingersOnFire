package fingersonfire.fx

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import fingersonfire.chart.FormatException
import fingersonfire.chart.Json
import fingersonfire.chart.list
import fingersonfire.chart.num
import fingersonfire.chart.obj
import fingersonfire.chart.objects
import fingersonfire.chart.text

/** One kind of particle in an effect. Lengths are metres, times seconds, angles degrees. */
class Layer(d: Map<String, Any?>) {
    val shape = SHAPES.indexOf(d["shape"].text().ifEmpty { "glow" }).also { if (it < 0) throw FormatException("Unknown shape in an effect: ${d["shape"].text()}") }
    val colour = d["colour"].text().ifEmpty { "string" }
    val count = d["count"].num(1.0).toInt().coerceIn(1, 120)
    val life = range(d["life"], 0.4, 0.02, 6.0)
    val delay = range(d["delay"], 0.0, 0.0, 4.0)
    val light = d["light"].num(1.0).coerceIn(0.0, 6.0).toFloat()
    val size = range(d["size"], 0.2, 0.005, 12.0, grows = true)
    val long = d["long"].num(1.0).coerceIn(0.02, 40.0).toFloat()
    val speed = range(d["speed"], 0.0, 0.0, 40.0)
    /** Half the angle particles leave in, about straight up. */
    val spread = d["spread"].num(60.0).coerceIn(0.0, 180.0).toFloat() * DEGREE
    val fall = d["fall"].num(0.0).coerceIn(-30.0, 30.0).toFloat()
    val drag = d["drag"].num(0.0).coerceIn(0.0, 20.0).toFloat()
    val depth = d["depth"].num(0.0).coerceIn(0.0, 40.0).toFloat()
    val wide = d["wide"].num(0.0).coerceIn(0.0, 12.0).toFloat()
    val high = d["high"].num(0.15).coerceIn(-1.0, 12.0).toFloat()
    val away = d["away"].num(0.0).coerceIn(-4.0, 40.0).toFloat()
    val spin = d["spin"].num(0.0).coerceIn(-2000.0, 2000.0).toFloat() * DEGREE
    val turn = d["turn"].num(0.0).toFloat() * DEGREE
    val fade = d["fade"].num(1.5).coerceIn(0.0, 8.0).toFloat()
    val flicker = d["flicker"].num(0.0).coerceIn(0.0, 1.0).toFloat()
    val sway = d["sway"].num(0.0).coerceIn(0.0, 4.0).toFloat()
    val detail = d["detail"].num(0.1).coerceIn(0.0, 2.0).toFloat()
    val stand = STANDS.indexOf(d["stand"].text().ifEmpty { "facing" }).coerceAtLeast(0)

    /** 0 is flat on the neck, 1 faces the player, 2 stands upright on it. */
    companion object {
        const val DEGREE = (PI / 180).toFloat()
        val SHAPES = listOf("glow", "ring", "beam", "tile", "streak", "line", "star")
        val STANDS = listOf("flat", "facing", "upright")

        private fun range(v: Any?, other: Double, lo: Double, hi: Double, grows: Boolean = false): FloatArray {
            val l = v.list()
            val a = (if (l.isEmpty()) v.num(other) else l[0].num(other)).coerceIn(lo, hi).toFloat()
            val b = (if (l.size < 2) a.toDouble() else l[1].num(a.toDouble())).coerceIn(lo, hi).toFloat()
            return if (grows || a <= b) floatArrayOf(a, b) else floatArrayOf(b, a)
        }
    }
}

/** An effect: layers of light. It is data, so an owned pack of effects is the same thing as the built-in one. */
class Recipe(val name: String, val layers: List<Layer>) {
    val seconds = layers.maxOf { it.life[1] + it.delay[1] }
    val particles = layers.sumOf { it.count }

    companion object {
        const val MOST = 260

        fun read(json: ByteArray): Map<String, Recipe> {
            if (json.size > 1 shl 20) throw FormatException("This effect pack is too large.")
            val all = Json.parse(json, comments = true).obj()["effects"].obj()
            if (all.size > 300) throw FormatException("This effect pack has too many effects.")
            return all.mapValues { (name, v) ->
                val layers = v.objects().take(8).map(::Layer)
                if (layers.isEmpty()) throw FormatException("The effect $name is empty.")
                Recipe(name, layers).also { if (it.particles > MOST) throw FormatException("The effect $name has more than $MOST particles.") }
            }
        }
    }
}

/** Where effects put their light. */
fun interface Lights { fun add(x: Float, y: Float, z: Float, shape: Int, colour: FloatArray, light: Float, w: Float, l: Float, turn: Float, detail: Float, stand: Float) }

/** The colours an effect may name. */
class Paint(val string: FloatArray, val a: FloatArray, val b: FloatArray, val c: FloatArray) {
    fun of(name: String) = when (name) { "white" -> WHITE; "hot" -> HOT; "ember" -> EMBER; "ice" -> ICE; "a" -> a; "b" -> b; "c" -> c; else -> string }

    private companion object { val WHITE = floatArrayOf(1f, 1f, 1f); val HOT = floatArrayOf(1f, .72f, .30f); val EMBER = floatArrayOf(1f, .26f, .04f); val ICE = floatArrayOf(.45f, .85f, 1f) }
}

/**
 * Draws a recipe at an [age] in seconds. A particle's place follows from its number and the age alone, so an
 * effect looks the same at any frame rate, can be stepped back and forth, and keeps nothing in memory.
 */
fun Recipe.draw(out: Lights, x: Float, z: Float, age: Float, seed: Int, paint: Paint, power: Float = 1f, amount: Float = 1f, reach: Float = 1f, y: Float = 0f) {
    if (age < 0 || age > seconds) return
    for (n in layers.indices) {
        val l = layers[n]
        val colour = paint.of(l.colour)
        val count = if (l.count < 4) l.count else max(1, (l.count * amount).toInt())
        for (i in 0 until count) {
            val h1 = chance(seed, n, i, 1); val h2 = chance(seed, n, i, 2); val h3 = chance(seed, n, i, 3); val h4 = chance(seed, n, i, 4)
            val t = age - (l.delay[0] + (l.delay[1] - l.delay[0]) * h4)
            val life = l.life[0] + (l.life[1] - l.life[0]) * h3
            if (t < 0 || t >= life) continue
            val q = t / life
            // One particle goes straight up; many fan out evenly, with a little chance in it.
            val angle = if (count == 1) l.turn else ((i + h1) / count * 2 - 1) * l.spread + l.turn
            val v = l.speed[0] + (l.speed[1] - l.speed[0]) * h2
            val decay = if (l.drag > 0) exp(-l.drag * t) else 1f
            val far = if (l.drag > 0) v * (1 - decay) / l.drag else v * t
            val sine = sin(angle)
            val cosine = cos(angle)
            val drift = l.sway * sin(t * 6 + h3 * 6.3f) * q
            val px = x + ((if (count == 1) 0f else (h3 * 2 - 1) * l.wide) + sine * far + drift) * reach
            // What lies flat stays on the road, whatever the height of the note.
            val py = (l.high + cosine * far - l.fall * t * t / 2) * reach + if (l.stand == 0) 0f else y
            if (py < -0.05f && l.stand == 1) continue
            val pz = z + (l.away * h2 + l.depth * (h4 * 2 - 1) * t) * reach
            // What lies flat on the neck grows less, or it would cover the next strings.
            val s = (l.size[0] + (l.size[1] - l.size[0]) * q) * if (l.stand == 0) 1 + (reach - 1) * 0.35f else reach
            val blink = if (l.flicker > 0) 1 - l.flicker * (0.5f + 0.5f * sin(t * 70 + h1 * 30)) else 1f
            // Streaks point the way they fly.
            val turn = if (l.shape == 4 && v > 0) {
                val vy = cosine * v * decay - l.fall * t
                -kotlin.math.atan2(sine * v * decay, vy)
            } else l.spin * t + (if (l.spin != 0f) h1 * 6.3f else 0f)
            out.add(px, py, pz, l.shape, colour, l.light * power * (1 - q).pow(l.fade) * blink, s, s * l.long, turn, l.detail, l.stand.toFloat())
        }
    }
}

/** A recipe that goes on: started anew every [every] seconds, with those still running drawn as well. */
fun Recipe.keep(out: Lights, x: Float, z: Float, time: Double, every: Float, seed: Int, paint: Paint, power: Float = 1f, amount: Float = 1f, reach: Float = 1f, y: Float = 0f) {
    val n = Math.floor(time / every).toInt()
    val age = (time - n * every.toDouble()).toFloat()
    var k = 0
    while (age + k * every <= seconds) { draw(out, x, z, age + k * every, seed * 31 + n - k, paint, power, amount, reach, y); k++ }
}

private fun chance(a: Int, b: Int, c: Int, d: Int): Float {
    var h = a * 374761393 + b * 668265263 + c * 2147483647 + d * 1274126177
    h = (h xor (h ushr 13)) * 1274126177
    h = (h xor (h ushr 16)) * 668265263
    return ((h xor (h ushr 15)) ushr 8) / 16777216f
}
