package fingersonfire.model

import fingersonfire.gfx.Blend
import fingersonfire.gfx.Gfx
import fingersonfire.chart.FormatException
import fingersonfire.gfx.Mat4
import fingersonfire.gfx.Shape3

/** Turns a PNG or JPEG into RGBA. Android and the preview tool each have their own. */
fun interface Pictures {
    fun read(b: ByteArray): Picture?
    fun cover(b: ByteArray): Picture? = read(b)
}
class Picture(val width: Int, val height: Int, val rgba: ByteArray)

/** What the music is doing, each from 0 to 1. Models follow it through their "react" tags. */
class Music {
    var beat = 0f
    var bar = 0f
    var heat = 0f
    var hit = 0f
    val levels = FloatArray(5)
    val strings = FloatArray(6)

    fun of(tag: String): Float = signal(tag).read(this)

    /** Resolve the tag once, but always sample the current frame's music. */
    internal fun interface Signal { fun read(music: Music): Float }

    companion object {
        internal fun signal(tag: String): Signal = when {
            tag == "beat" || tag == "thump" -> Signal { it.beat }
            tag == "bar" -> Signal { it.bar }
            tag == "heat" || tag == "streak" -> Signal { it.heat }
            tag == "hit" -> Signal { it.hit }
            tag.startsWith("level") -> {
                val index = tag.drop(5).toIntOrNull() ?: 0
                Signal { it.levels.getOrElse(index) { 0f } }
            }
            tag.startsWith("string") -> {
                val index = (tag.drop(6).toIntOrNull() ?: 1) - 1
                Signal { it.strings.getOrElse(index) { 0f } }
            }
            else -> Signal { 0f }
        }
    }
}

/**
 * The bare shape of a model, for things drawn many times such as notes: fitted to a width of 2, centred, and
 * standing on the ground. Its colours are left behind, because a note's colour says which string it is.
 */
fun Gltf.shape(most: Int = 3000): Shape3 {
    if (triangles == 0) throw FormatException("This model cannot be used: there is nothing in it.")
    if (triangles > most) throw FormatException("This model cannot be used: a note may have $most triangles, and it has $triangles.")
    val pose = Pose(this).also { it.set(null, 0f) }
    val v = ArrayList<Float>()
    val ix = ArrayList<Int>()
    nodes.forEachIndexed { k, n ->
        if (n.mesh < 0) return@forEachIndexed
        val w = pose.worlds[k]
        for (m in meshes[n.mesh]) {
            val base = v.size / 8
            for (i in 0 until m.vertices.size / Gltf.STRIDE) {
                val o = i * Gltf.STRIDE
                fun turn(at: Int, move: Float, r: Int) = w[r] * m.vertices[o + at] + w[4 + r] * m.vertices[o + at + 1] + w[8 + r] * m.vertices[o + at + 2] + w[12 + r] * move
                // glTF's front is towards the player; the road runs the other way.
                v += turn(0, 1f, 0); v += turn(0, 1f, 1); v += -turn(0, 1f, 2)
                v += turn(3, 0f, 0); v += turn(3, 0f, 1); v += -turn(3, 0f, 2)
                v += 0f; v += 0f
            }
            for (i in m.indices) ix += base + i
        }
    }
    val lo = FloatArray(3) { k -> v.filterIndexed { i, _ -> i % 8 == k }.min() }
    val hi = FloatArray(3) { k -> v.filterIndexed { i, _ -> i % 8 == k }.max() }
    val across = maxOf(hi[0] - lo[0], hi[2] - lo[2], 1e-6f) / 2
    val up = maxOf(hi[1] - lo[1], 1e-6f)
    for (i in v.indices step 8) {
        v[i] = (v[i] - (lo[0] + hi[0]) / 2) / across
        v[i + 1] = (v[i + 1] - lo[1]) / up
        v[i + 2] = (v[i + 2] - (lo[2] + hi[2]) / 2) / across
        val l = maxOf(1e-6f, kotlin.math.sqrt(v[i + 3] * v[i + 3] + v[i + 4] * v[i + 4] + v[i + 5] * v[i + 5]))
        for (k in 3..5) v[i + k] /= l
        v[i + 6] = v[i] * 0.5f + 0.5f
        v[i + 7] = 0.5f - v[i + 2] * 0.5f
    }
    return Shape3(v.toFloatArray(), ix.toIntArray())
}

/** Draws a glTF model. World units are the game's; a model's own front, +Z, faces the player. */
class ModelView(private val g: Gfx, val model: Gltf, pictures: Pictures, private val shader: Int) {
    /** [node] is -1 for what stands still: its places are already the world's. */
    private class Part(val node: Int, val mesh: Int, val material: Material?, val skin: Int, react: String) {
        private val step = if (react.startsWith("step")) react.drop(4).toIntOrNull() ?: 0 else -1
        private val signal: Music.Signal?

        init {
            // A material tag takes precedence. Node thump controls scale, not brightness.
            val follow = material?.react.orEmpty().ifEmpty { react.takeIf { step < 0 && it != "thump" }.orEmpty() }
            signal = if (follow.isEmpty()) null else Music.signal(follow)
        }

        fun light(music: Music): Float {
            val level = signal?.read(music) ?: return if (step >= 0) 0.04f else 1f
            if (step >= 0) return if (level * 10 > step) 1f else 0.04f
            return 0.10f + 0.90f * level
        }
    }

    private val textures = model.images.map { b -> pictures.read(b)?.let { g.texture(it.width, it.height, it.rgba) } ?: -1 }
    private val white = g.texture(1, 1, byteArrayOf(-1, -1, -1, -1))
    // Each sampler has a fixed unit in this shader. Never reuse state across passes:
    // other renderers and the bone uploads above the part loop can bind textures too.
    private val bound = IntArray(6)
    private val partWorld = FloatArray(16)

    // One slot per uniform, not per material: neighbouring parts can share values even
    // when their materials differ. Compare the final glow, including this part's music.
    private inner class Uniform(val name: String) {
        private var a = 0
        private var b = 0
        private var c = 0
        private var d = 0

        private fun changed(first: Boolean, x: Float, y: Float = 0f, z: Float = 0f, w: Float = 0f): Boolean {
            if (!first && a == x.toRawBits() && b == y.toRawBits() && c == z.toRawBits() && d == w.toRawBits()) return false
            a = x.toRawBits(); b = y.toRawBits(); c = z.toRawBits(); d = w.toRawBits()
            return true
        }

        fun set(first: Boolean, x: Float) { if (changed(first, x)) g.set(name, x) }
        fun set(first: Boolean, x: Float, y: Float) { if (changed(first, x, y)) g.set(name, x, y) }
        fun set(first: Boolean, x: Float, y: Float, z: Float) { if (changed(first, x, y, z)) g.set(name, x, y, z) }
        fun set(first: Boolean, x: Float, y: Float, z: Float, w: Float) { if (changed(first, x, y, z, w)) g.set(name, x, y, z, w) }
    }

    private val skinned = Uniform("uSkinned")
    private val colour = Uniform("uColour")
    private val surface = Uniform("uSurface")
    private val glow = Uniform("uGlow")
    private val detail = Uniform("uDetail")
    private val shiftX = Uniform("uShiftX")
    private val shiftY = Uniform("uShiftY")

    private fun bind(name: String, unit: Int, id: Int) {
        if (bound[unit] == id) return
        g.texture(name, unit, id)
        bound[unit] = id
    }

    private fun picture(name: String, unit: Int, index: Int) {
        val id = textures.getOrNull(index) ?: -1
        bind(name, unit, if (id > 0) id else white)
    }
    private val pose = Pose(model)
    private val meshIds = HashMap<Mesh, Int>()
    private val parts = parts().sortedBy { it.material?.clear == true }

    /** How many times something is drawn for one picture of it. */
    val draws get() = parts.size

    /**
     * A stage is hundreds of small things that never move. Those of one material that follow the same thing
     * are put together into one mesh, because asking for each by itself costs more than drawing it.
     */
    private fun parts(): List<Part> {
        val moving = BooleanArray(model.nodes.size)
        fun moves(k: Int) { if (!moving[k]) { moving[k] = true; model.nodes[k].children.forEach(::moves) } }
        for (c in model.clips) for (ch in c.channels) moves(ch.node)
        model.nodes.forEachIndexed { k, n -> if (n.react == "thump") moves(k) }
        pose.set(null, 0f)
        val out = ArrayList<Part>()
        val still = LinkedHashMap<Pair<Int, String>, ArrayList<Pair<Int, Mesh>>>()
        model.nodes.forEachIndexed { k, n ->
            if (n.mesh >= 0) for (m in model.meshes[n.mesh]) {
                val material = model.materials.getOrNull(m.material)
                if (moving[k] || n.skin >= 0 || material?.clear == true) out += Part(k, uploaded(m), material, n.skin, n.react)
                else still.getOrPut(m.material to n.react) { ArrayList() } += k to m
            }
        }
        for ((key, all) in still) {
            val material = model.materials.getOrNull(key.first)
            if (all.size == 1 || all.sumOf { it.second.vertices.size.toLong() / Gltf.STRIDE } > MOST) { for ((k, m) in all) out += Part(k, uploaded(m), material, -1, key.second); continue }
            out += Part(-1, together(all), material, -1, key.second)
        }
        return out
    }

    private fun together(all: List<Pair<Int, Mesh>>): Int {
        val v = FloatArray(all.sumOf { it.second.vertices.size })
        val ix = IntArray(all.sumOf { it.second.indices.size })
        var at = 0
        var ia = 0
        for ((k, m) in all) {
            val w = pose.worlds[k]
            val base = at / Gltf.STRIDE
            // Normals turn with the inverse, so that uneven scaling does not tilt them.
            val c = floatArrayOf(w[5] * w[10] - w[6] * w[9], w[6] * w[8] - w[4] * w[10], w[4] * w[9] - w[5] * w[8], w[2] * w[9] - w[1] * w[10], w[0] * w[10] - w[2] * w[8], w[1] * w[8] - w[0] * w[9], w[1] * w[6] - w[2] * w[5], w[2] * w[4] - w[0] * w[6], w[0] * w[5] - w[1] * w[4])
            val turned = if (w[0] * c[0] + w[1] * c[1] + w[2] * c[2] < 0) -1f else 1f
            m.vertices.copyInto(v, at)
            for (i in m.vertices.indices step Gltf.STRIDE) {
                val s = m.vertices
                for (r in 0..2) v[at + i + r] = w[r] * s[i] + w[4 + r] * s[i + 1] + w[8 + r] * s[i + 2] + w[12 + r]
                for (r in 0..2) v[at + i + 3 + r] = turned * (c[r] * s[i + 3] + c[3 + r] * s[i + 4] + c[6 + r] * s[i + 5])
                val l = kotlin.math.sqrt(v[at + i + 3] * v[at + i + 3] + v[at + i + 4] * v[at + i + 4] + v[at + i + 5] * v[at + i + 5])
                if (l > 1e-12f) for (r in 3..5) v[at + i + r] /= l
            }
            for (i in m.indices) ix[ia++] = base + i
            at += m.vertices.size
        }
        return g.mesh(Gltf.LAYOUT, v, ix)
    }
    private val bones = model.skins.map { s -> g.floats(0, s.joints.size * 4, 1, FloatArray(s.joints.size * 16)) to FloatArray(s.joints.size * 16) }
    var clip: Clip? = null

    private fun uploaded(m: Mesh) = meshIds.getOrPut(m) { g.mesh(Gltf.LAYOUT, m.vertices, m.indices) }

    /** The middle of the model as it stands, and how far it reaches from there: x, y, z, reach. */
    fun reach(): FloatArray {
        val lo = FloatArray(3) { 1e9f }
        val hi = FloatArray(3) { -1e9f }
        for (k in model.nodes.indices) { val n = model.nodes[k]; if (n.mesh < 0) continue; val w = pose.worlds[k]
            for (m in model.meshes[n.mesh]) for (i in m.vertices.indices step Gltf.STRIDE * maxOf(1, m.vertices.size / Gltf.STRIDE / 200)) for (r in 0..2) {
                val v = if (n.skin >= 0) m.vertices[i + r] else w[r] * m.vertices[i] + w[4 + r] * m.vertices[i + 1] + w[8 + r] * m.vertices[i + 2] + w[12 + r]
                if (v < lo[r]) lo[r] = v
                if (v > hi[r]) hi[r] = v
            } }
        if (lo[0] > hi[0]) return floatArrayOf(0f, 0f, 0f, 1f)
        return floatArrayOf((lo[0] + hi[0]) / 2, (lo[1] + hi[1]) / 2, (lo[2] + hi[2]) / 2, kotlin.math.hypot(kotlin.math.hypot(hi[0] - lo[0], hi[1] - lo[1]), hi[2] - lo[2]) / 2)
    }

    /** Every node whose name begins with [name], by its place and what it follows. */
    fun spots(name: String): List<Pair<FloatArray, String>> = model.nodes.indices.filter { model.nodes[it].name.startsWith(name, true) }.map { pose.worlds[it] to model.nodes[it].react }

    /** Where a named empty node is, for standing something else on it. */
    fun spot(name: String): FloatArray? = model.nodes.indexOfFirst { it.name.equals(name, true) }.takeIf { it >= 0 }?.let { pose.worlds[it] }

    fun pose(seconds: Float, music: Music) = pose.set(clip, seconds) { n -> if (n.react == "thump") 1f + 0.10f * music.beat else 1f }

    fun draw(viewProjection: FloatArray, world: FloatArray, music: Music) {
        g.use(shader)
        g.matrix("uVP", viewProjection)
        for ((k, s) in model.skins.withIndex()) {
            val (id, m) = bones[k]
            for (j in s.joints.indices) { val w = pose.worlds[s.joints[j]]; for (i in 0..15) { var x = 0f; for (c in 0..3) x += w[c * 4 + i % 4] * s.inverse[j * 16 + i / 4 * 4 + c]; m[j * 16 + i] = x } }
            g.floats(id, s.joints.size * 4, 1, m)
        }
        bound.fill(-1)
        var previousBlend: Blend? = null
        for ((index, p) in parts.withIndex()) {
            val first = index == 0
            val m = p.material
            val light = p.light(music)
            val blend = if (m?.clear == true) Blend.ALPHA else Blend.NONE
            if (blend != previousBlend) {
                g.state(blend, depthTest = true, depthWrite = blend == Blend.NONE)
                previousBlend = blend
            }
            g.matrix("uWorld", if (p.skin >= 0 || p.node < 0) world else Mat4.timesInto(world, pose.worlds[p.node], partWorld))
            skinned.set(first, if (p.skin >= 0) 1f else 0f)
            bind("uBones", 3, if (p.skin >= 0) bones[p.skin].first else white)
            val c = m?.colour ?: GREY
            colour.set(first, c[0], c[1], c[2], c[3])
            surface.set(first, m?.metal ?: 0f, m?.rough ?: 0.7f, m?.cut ?: 0f)
            val e = m?.light ?: NONE
            glow.set(first, e[0] * light, e[1] * light, e[2] * light)
            picture("uPic", 0, m?.picture ?: -1)
            picture("uMetalPic", 1, m?.metalPicture ?: -1)
            picture("uGlowPic", 2, m?.lightPicture ?: -1)
            picture("uBumps", 4, m?.bumps ?: -1)
            picture("uShade", 5, m?.shade ?: -1)
            val bumps = m != null && textures.getOrElse(m.bumps) { -1 } > 0
            detail.set(first, if (bumps) m.bumpSize else 0f, if (m?.unlit == true) 1f else 0f)
            val s = m?.shift ?: PLAIN
            shiftX.set(first, s[0], s[1], s[2])
            shiftY.set(first, s[3], s[4], s[5])
            g.draw(p.mesh)
        }
    }

    private companion object {
        /** Vertices put together in one mesh, at most. */
        const val MOST = 400_000
        val GREY = floatArrayOf(.6f, .6f, .6f, 1f); val NONE = floatArrayOf(0f, 0f, 0f); val PLAIN = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f)
    }
}
