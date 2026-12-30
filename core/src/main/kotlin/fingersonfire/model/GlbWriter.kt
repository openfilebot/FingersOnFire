package fingersonfire.model

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Makes glTF models in memory. The built-in scenes are made with it, and read like anyone's. */
class GlbWriter {
    private val bytes = ByteArrayOutputStream()
    private val views = ArrayList<String>()
    private val accessors = ArrayList<String>()
    private val materials = ArrayList<String>()
    private val meshes = ArrayList<String>()
    private val nodes = ArrayList<String>()
    private val turns = ArrayList<Pair<Int, Int>>()
    private var period = 0f

    fun material(name: String, r: Float, g: Float, b: Float, metal: Float = 0f, rough: Float = 0.6f, light: FloatArray? = null, strength: Float = 1f, react: String = ""): Int {
        val glow = if (light == null) "" else ""","emissiveFactor":[${light[0]},${light[1]},${light[2]}],"extensions":{"KHR_materials_emissive_strength":{"emissiveStrength":$strength}}"""
        val extra = if (react.isEmpty()) "" else ""","extras":{"fingersonfire":{"react":"$react"}}"""
        materials += """{"name":"$name","pbrMetallicRoughness":{"baseColorFactor":[$r,$g,$b,1],"metallicFactor":$metal,"roughnessFactor":$rough}$glow$extra}"""
        return materials.size - 1
    }

    private fun data(type: String, kind: Int, count: Int, b: ByteArray, bounds: String = ""): Int {
        while (bytes.size() % 4 != 0) bytes.write(0)
        views += """{"buffer":0,"byteOffset":${bytes.size()},"byteLength":${b.size}}"""
        bytes.write(b)
        accessors += """{"bufferView":${views.size - 1},"componentType":$kind,"count":$count,"type":"$type"$bounds}"""
        return accessors.size - 1
    }

    private fun floats(v: List<Float>) = ByteBuffer.allocate(v.size * 4).order(ByteOrder.LITTLE_ENDIAN).also { b -> v.forEach { b.putFloat(it) } }.array()

    fun mesh(places: List<Float>, normals: List<Float>, indices: List<Int>, material: Int): Int {
        fun edge(f: (List<Float>) -> Float) = (0..2).joinToString(",", "[", "]") { k -> f(places.filterIndexed { i, _ -> i % 3 == k }).toString() }
        val p = data("VEC3", 5126, places.size / 3, floats(places), ""","min":${edge { it.min() }},"max":${edge { it.max() }}""")
        val n = data("VEC3", 5126, normals.size / 3, floats(normals))
        val i = data("SCALAR", 5125, indices.size, ByteBuffer.allocate(indices.size * 4).order(ByteOrder.LITTLE_ENDIAN).also { b -> indices.forEach { b.putInt(it) } }.array())
        meshes += """{"primitives":[{"attributes":{"POSITION":$p,"NORMAL":$n},"indices":$i,"material":$material}]}"""
        return meshes.size - 1
    }

    fun box(w: Float, h: Float, d: Float, material: Int): Int {
        val p = ArrayList<Float>(); val n = ArrayList<Float>(); val ix = ArrayList<Int>()
        for (axis in 0..2) for (s in intArrayOf(-1, 1)) {
            val at = p.size / 3
            for ((a, b) in listOf(-1 to -1, 1 to -1, 1 to 1, -1 to 1)) {
                val c = IntArray(3); c[axis] = s; c[(axis + 1) % 3] = a; c[(axis + 2) % 3] = b
                p += c[0] * w / 2; p += c[1] * h / 2; p += c[2] * d / 2
                for (k in 0..2) n += if (k == axis) s.toFloat() else 0f
            }
            ix.addAll(listOf(at, at + 1, at + 2, at, at + 2, at + 3))
        }
        return mesh(p, n, ix, material)
    }

    /** A round bar standing up, or a cone when [top] differs from [radius]. */
    fun bar(radius: Float, height: Float, material: Int, sides: Int = 20, top: Float = radius): Int {
        val p = ArrayList<Float>(); val n = ArrayList<Float>(); val ix = ArrayList<Int>()
        for (k in 0..sides) { val a = 2 * PI.toFloat() * k / sides; for (e in 0..1) { val r = if (e == 0) radius else top; p.addAll(listOf(cos(a) * r, (e - 0.5f) * height, sin(a) * r)); n.addAll(listOf(cos(a), 0f, sin(a))) } }
        for (k in 0 until sides) ix.addAll(listOf(2 * k, 2 * k + 1, 2 * k + 3, 2 * k, 2 * k + 3, 2 * k + 2))
        for (e in 0..1) { val c = p.size / 3; val r = if (e == 0) radius else top; val y = (e - 0.5f) * height; val up = if (e == 0) -1f else 1f
            p.addAll(listOf(0f, y, 0f)); n.addAll(listOf(0f, up, 0f)); for (k in 0..sides) { val a = 2 * PI.toFloat() * k / sides; p.addAll(listOf(cos(a) * r, y, sin(a) * r)); n.addAll(listOf(0f, up, 0f)) }
            for (k in 1..sides) ix.addAll(listOf(c, c + k, c + k + 1)) }
        return mesh(p, n, ix, material)
    }

    /** A hoop lying flat, square in section. */
    fun ring(radius: Float, thick: Float, high: Float, material: Int, sides: Int = 48): Int {
        val p = ArrayList<Float>(); val n = ArrayList<Float>(); val ix = ArrayList<Int>()
        // Outside, top, inside, bottom: each its own strip, so that the edges stay sharp.
        val r = floatArrayOf(radius, radius, radius - thick, radius - thick)
        val y = floatArrayOf(-high / 2, high / 2, high / 2, -high / 2)
        for (f in 0..3) {
            val at = p.size / 3
            for (k in 0..sides) {
                val a = 2 * PI.toFloat() * k / sides
                for (e in 0..1) { val v = (f + e) % 4; p.addAll(listOf(cos(a) * r[v], y[v], sin(a) * r[v])) }
                repeat(2) { when (f) { 0 -> n.addAll(listOf(cos(a), 0f, sin(a))); 1 -> n.addAll(listOf(0f, 1f, 0f)); 2 -> n.addAll(listOf(-cos(a), 0f, -sin(a))); else -> n.addAll(listOf(0f, -1f, 0f)) } }
            }
            for (k in 0 until sides) ix.addAll(listOf(at + 2 * k, at + 2 * k + 1, at + 2 * k + 3, at + 2 * k, at + 2 * k + 3, at + 2 * k + 2))
        }
        return mesh(p, n, ix, material)
    }

    /** A boulder: a ball with dents, faceted. */
    fun rock(radius: Float, material: Int, seed: Int, rough: Float = 0.28f): Int {
        val random = java.util.Random(seed.toLong())
        val across = 9
        val down = 6
        val at = Array(down + 1) { d -> Array(across) { a ->
            val r = radius * (1 - rough + 2 * rough * random.nextFloat())
            val v = PI.toFloat() * d / down
            val h = 2 * PI.toFloat() * a / across
            if (d == 0 || d == down) floatArrayOf(0f, if (d == 0) radius else -radius, 0f) else floatArrayOf(sin(v) * cos(h) * r, cos(v) * r, sin(v) * sin(h) * r)
        } }
        val p = ArrayList<Float>(); val n = ArrayList<Float>(); val ix = ArrayList<Int>()
        fun face(a: FloatArray, b: FloatArray, c: FloatArray) {
            val u = FloatArray(3) { b[it] - a[it] }
            val v = FloatArray(3) { c[it] - a[it] }
            val m = floatArrayOf(u[1] * v[2] - u[2] * v[1], u[2] * v[0] - u[0] * v[2], u[0] * v[1] - u[1] * v[0])
            val l = kotlin.math.sqrt(m[0] * m[0] + m[1] * m[1] + m[2] * m[2])
            if (l < 1e-9f) return
            // Outwards, whichever way round the corners came.
            val s = if (m[0] * a[0] + m[1] * a[1] + m[2] * a[2] < 0) -1 / l else 1 / l
            for (q in listOf(a, b, c)) { ix += p.size / 3; for (k in 0..2) { p += q[k]; n += m[k] * s } }
        }
        for (d in 0 until down) for (a in 0 until across) { val b = (a + 1) % across; face(at[d][a], at[d][b], at[d + 1][b]); face(at[d][a], at[d + 1][b], at[d + 1][a]) }
        return mesh(p, n, ix, material)
    }

    /** Turns [node] about its own axis, 0 to 2, once in [seconds], which is one time for all of them. */
    fun spin(node: Int, axis: Int, seconds: Float) { turns += node to axis; period = seconds }

    private fun animations(): String {
        if (turns.isEmpty()) return ""
        val times = data("SCALAR", 5126, 5, floats(List(5) { it * period / 4 }), ""","min":[0],"max":[$period]""")
        val samplers = ArrayList<String>()
        val channels = turns.mapIndexed { k, (n, axis) ->
            val q = (0..4).flatMap { i -> val h = i * PI.toFloat() / 4; List(4) { c -> if (c == 3) cos(h) else if (c == axis) sin(h) else 0f } }
            samplers += """{"input":$times,"output":${data("VEC4", 5126, 5, floats(q))},"interpolation":"LINEAR"}"""
            """{"sampler":$k,"target":{"node":$n,"path":"rotation"}}"""
        }
        return ""","animations":[{"name":"idle","samplers":$samplers,"channels":$channels}]"""
    }

    /** [turn] is about the upright axis, [lean] about the one across, both in degrees. */
    fun node(name: String, mesh: Int = -1, x: Float = 0f, y: Float = 0f, z: Float = 0f, turn: Float = 0f, lean: Float = 0f, roll: Float = 0f, scale: Float = 1f, children: List<Int> = emptyList(), react: String = ""): Int {
        fun half(d: Float) = d * PI.toFloat() / 360
        fun q(a: FloatArray, b: FloatArray) = floatArrayOf(a[3] * b[0] + a[0] * b[3] + a[1] * b[2] - a[2] * b[1], a[3] * b[1] - a[0] * b[2] + a[1] * b[3] + a[2] * b[0], a[3] * b[2] + a[0] * b[1] - a[1] * b[0] + a[2] * b[3], a[3] * b[3] - a[0] * b[0] - a[1] * b[1] - a[2] * b[2])
        val r = q(q(floatArrayOf(0f, sin(half(turn)), 0f, cos(half(turn))), floatArrayOf(sin(half(lean)), 0f, 0f, cos(half(lean)))), floatArrayOf(0f, 0f, sin(half(roll)), cos(half(roll))))
        nodes += """{"name":"$name"${if (mesh >= 0) ""","mesh":$mesh""" else ""},"translation":[$x,$y,$z],"rotation":[${r.joinToString(",")}],"scale":[$scale,$scale,$scale]${if (children.isEmpty()) "" else ""","children":$children"""}${if (react.isEmpty()) "" else ""","extras":{"fingersonfire":{"react":"$react"}}"""}}"""
        return nodes.size - 1
    }

    /** [look] is a stage's own colours and sky, as JSON; see docs/4C-MAKING-ITEMS.md. */
    fun write(tops: List<Int>, look: String = ""): ByteArray {
        val moving = animations()
        val extra = if (look.isEmpty()) "" else ""","extras":{"fingersonfire":{"look":$look}}"""
        while (bytes.size() % 4 != 0) bytes.write(0)
        var json = """{"asset":{"version":"2.0","generator":"FingersOnFire"},"scene":0,"scenes":[{"nodes":$tops$extra}],"extensionsUsed":["KHR_materials_emissive_strength"],"nodes":$nodes,"meshes":$meshes,"materials":$materials,"accessors":$accessors$moving,"bufferViews":$views,"buffers":[{"byteLength":${bytes.size()}}]}"""
        while (json.toByteArray().size % 4 != 0) json += " "
        val j = json.toByteArray(); val total = 12 + 8 + j.size + 8 + bytes.size()
        return ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN).putInt(0x46546C67).putInt(2).putInt(total).putInt(j.size).putInt(0x4E4F534A).put(j).putInt(bytes.size()).putInt(0x004E4942).put(bytes.toByteArray()).array()
    }
}
