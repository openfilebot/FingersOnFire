package fingersonfire.gfx

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

enum class Blend { NONE, ALPHA, ADD }

/**
 * The few drawing operations the game uses, all of them OpenGL ES 3. Android carries them out; the preview
 * tool records them and plays them back in a browser, so what is looked at there is what ships.
 *
 * Attributes are numbered from 0: a mesh's own first, then those given per instance.
 */
interface Gfx {
    fun shader(vertex: String, fragment: String): Int
    /** [layout] is the number of floats of each attribute, in order. */
    fun mesh(layout: IntArray, vertices: FloatArray, indices: IntArray): Int
    /** RGBA, or one byte a pixel when [single]. */
    fun texture(width: Int, height: Int, pixels: ByteArray, single: Boolean = false): Int
    /** Gives back whatever was made here: a shader, mesh, texture or target. */
    fun free(id: Int)
    /** A table of numbers for shaders, four to a cell, read cell by cell. Makes one when [id] is 0, else fills it anew. */
    fun floats(id: Int, width: Int, height: Int, data: FloatArray): Int
    /** An off-screen picture that can be drawn into and then used as a texture. */
    fun target(width: Int, height: Int, depth: Boolean): Int
    /** Draws into [target] from here on; 0 is the screen. */
    fun begin(target: Int, width: Int, height: Int, clear: FloatArray? = null)
    fun use(shader: Int)
    // Android overrides these to avoid creating a vararg array for every scalar or vector.
    // Recording backends can still implement just the general case.
    fun set(name: String, x: Float) = set(name, v = floatArrayOf(x))
    fun set(name: String, x: Float, y: Float) = set(name, v = floatArrayOf(x, y))
    fun set(name: String, x: Float, y: Float, z: Float) = set(name, v = floatArrayOf(x, y, z))
    fun set(name: String, x: Float, y: Float, z: Float, w: Float) = set(name, v = floatArrayOf(x, y, z, w))
    fun set(name: String, vararg v: Float)
    /** Consume or copy before returning: callers may immediately reuse [m]. */
    fun matrix(name: String, m: FloatArray)
    fun texture(name: String, unit: Int, texture: Int)
    fun state(blend: Blend, depthTest: Boolean = false, depthWrite: Boolean = false)
    fun draw(mesh: Int)
    fun drawMany(mesh: Int, layout: IntArray, data: FloatArray, count: Int)
}

/** Keeps count of what is made through it, so that a song or a model can give all of it back at once. */
class Lent(private val g: Gfx) : Gfx by g {
    private val made = ArrayList<Int>()
    private fun keep(id: Int) = id.also { made += it }
    override fun shader(vertex: String, fragment: String) = keep(g.shader(vertex, fragment))
    override fun mesh(layout: IntArray, vertices: FloatArray, indices: IntArray) = keep(g.mesh(layout, vertices, indices))
    override fun texture(width: Int, height: Int, pixels: ByteArray, single: Boolean) = keep(g.texture(width, height, pixels, single))
    override fun floats(id: Int, width: Int, height: Int, data: FloatArray) = g.floats(id, width, height, data).also { if (id == 0) made += it }
    override fun target(width: Int, height: Int, depth: Boolean) = keep(g.target(width, height, depth))
    override fun free(id: Int) { made.remove(id); g.free(id) }
    fun close() { made.forEach(g::free); made.clear() }
}

/** Instances to draw, filled each frame without allocating. Beyond [most], more are dropped. */
class Batch(val layout: IntArray, private val most: Int) {
    val stride = layout.sum()
    val data = FloatArray(stride * most)
    var count = 0
        private set
    private var at = 0

    fun clear() { count = 0; at = 0 }
    fun next(): Boolean { if (count == most) return false; at = count++ * stride; return true }
    fun put(a: Float, b: Float, c: Float, d: Float): Batch { data[at++] = a; data[at++] = b; data[at++] = c; data[at++] = d; return this }
    fun draw(g: Gfx, mesh: Int) { if (count > 0) g.drawMany(mesh, layout, data, count) }
}

/** 4 by 4 matrices, column by column, as OpenGL has them. */
object Mat4 {
    fun times(a: FloatArray, b: FloatArray) = timesInto(a, b, FloatArray(16))

    internal fun timesInto(a: FloatArray, b: FloatArray, out: FloatArray): FloatArray {
        require(out !== a && out !== b)
        for (column in 0..3) {
            val i = column * 4
            val x = b[i]; val y = b[i + 1]; val z = b[i + 2]; val w = b[i + 3]
            // Keep the original accumulation order, including +0 for signed zero.
            for (r in 0..3) out[i + r] =
                0f + a[r] * x + a[r + 4] * y + a[r + 8] * z + a[r + 12] * w
        }
        return out
    }

    fun identity() = FloatArray(16) { if (it % 5 == 0) 1f else 0f }

    fun perspective(fovDegrees: Float, aspect: Float, near: Float, far: Float): FloatArray {
        val f = 1 / tan(fovDegrees * PI.toFloat() / 360)
        return FloatArray(16).also { it[0] = f / aspect; it[5] = f; it[10] = (far + near) / (near - far); it[11] = -1f; it[14] = 2 * far * near / (near - far) }
    }

    fun pixels(width: Float, height: Float) =
        FloatArray(16).also { it[0] = 2 / width; it[5] = -2 / height; it[10] = -1f; it[12] = -1f; it[13] = 1f; it[15] = 1f }

    /** z runs away from the viewer in the world, so the view turns it round. */
    fun look(ex: Float, ey: Float, ez: Float, tx: Float, ty: Float, tz: Float, roll: Float = 0f): FloatArray {
        var fx = tx - ex; var fy = ty - ey; var fz = tz - ez
        val fl = sqrt(fx * fx + fy * fy + fz * fz); fx /= fl; fy /= fl; fz /= fl
        val ux = sin(roll); val uy = cos(roll)
        // right = up x forward: x stays to the right when looking along +z
        var rx = uy * fz; var ry = -ux * fz; var rz = ux * fy - uy * fx
        val rl = sqrt(rx * rx + ry * ry + rz * rz); rx /= rl; ry /= rl; rz /= rl
        val vx = fy * rz - fz * ry; val vy = fz * rx - fx * rz; val vz = fx * ry - fy * rx
        return floatArrayOf(rx, vx, -fx, 0f, ry, vy, -fy, 0f, rz, vz, -fz, 0f,
            -(rx * ex + ry * ey + rz * ez), -(vx * ex + vy * ey + vz * ez), fx * ex + fy * ey + fz * ez, 1f)
    }
}

/** A mesh ready to hand to [Gfx.mesh]: position, normal, and a place on its top face from 0 to 1. */
class Shape3(val vertices: FloatArray, val indices: IntArray)

object Shapes {
    val LAYOUT = intArrayOf(3, 3, 2)
    val QUAD = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)
    val QUAD_INDICES = intArrayOf(0, 1, 2, 0, 2, 3)

    /** A flat outline (x, z pairs, counter-clockwise from above) raised to [height] with a bevelled edge. */
    fun raise(outline: FloatArray, height: Float, bevel: Float): Shape3 {
        val n = outline.size / 2
        val v = ArrayList<Float>()
        val ix = ArrayList<Int>()
        fun x(k: Int) = outline[(k % n) * 2]
        fun z(k: Int) = outline[(k % n) * 2 + 1]
        fun put(px: Float, py: Float, pz: Float, nx: Float, ny: Float, nz: Float): Int {
            val l = sqrt(nx * nx + ny * ny + nz * nz)
            v.addAll(listOf(px, py, pz, nx / l, ny / l, nz / l, px * 0.5f + 0.5f, 0.5f - pz * 0.5f)); return v.size / 8 - 1
        }
        val inner = 1 - bevel
        val c = put(0f, height, 0f, 0f, 1f, 0f)
        val top = IntArray(n) { put(x(it) * inner, height, z(it) * inner, 0f, 1f, 0f) }
        for (k in 0 until n) { ix.addAll(listOf(c, top[k], top[(k + 1) % n])) }
        for (k in 0 until n) {
            val ex = x(k + 1) - x(k); val ez = z(k + 1) - z(k); val nx = -ez; val nz = ex
            val out = if (nx * (x(k) + x(k + 1)) + nz * (z(k) + z(k + 1)) < 0) -1f else 1f
            fun side(ya: Float, sa: Float, yb: Float, sb: Float, ny: Float) {
                val a = put(x(k) * sa, ya, z(k) * sa, nx * out, ny, nz * out); val b = put(x(k + 1) * sa, ya, z(k + 1) * sa, nx * out, ny, nz * out)
                val d = put(x(k) * sb, yb, z(k) * sb, nx * out, ny, nz * out); val e = put(x(k + 1) * sb, yb, z(k + 1) * sb, nx * out, ny, nz * out)
                ix.addAll(listOf(a, b, e, a, e, d))
            }
            side(height, inner, height * 0.55f, 1f, 0.8f * sqrt(ex * ex + ez * ez)); side(height * 0.55f, 1f, 0f, 0.97f, 0.05f * sqrt(ex * ex + ez * ez))
        }
        return Shape3(v.toFloatArray(), ix.toIntArray())
    }

    /** A regular outline with [sides] corners; [squash] flattens it front to back. */
    fun ring(sides: Int, turn: Float = 0f, squash: Float = 1f) = FloatArray(sides * 2) { val a = (it / 2 + turn) * 2 * PI.toFloat() / sides; if (it % 2 == 0) cos(a) else sin(a) * squash }

    /** A box with rounded corners, from -1 to 1. */
    fun pad(corner: Float, squash: Float): FloatArray {
        val out = ArrayList<Float>()
        for ((q, c) in listOf(1f to 1f, -1f to 1f, -1f to -1f, 1f to -1f).withIndex()) for (s in 0..4) {
            val a = (q + s / 4f) * PI.toFloat() / 2
            out += c.first * (1 - corner) + cos(a) * corner; out += (c.second * (1 - corner) + sin(a) * corner) * squash
        }
        return out.toFloatArray()
    }
}
