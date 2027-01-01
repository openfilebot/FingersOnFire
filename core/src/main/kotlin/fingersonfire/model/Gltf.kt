package fingersonfire.model

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import fingersonfire.chart.FormatException
import fingersonfire.gfx.Mat4
import fingersonfire.chart.Json
import fingersonfire.chart.Zip
import fingersonfire.chart.flag
import fingersonfire.chart.int
import fingersonfire.chart.list
import fingersonfire.chart.num
import fingersonfire.chart.obj
import fingersonfire.chart.objects
import fingersonfire.chart.text

/** What an owned model may cost. Checked before anything is unpacked. */
class Budget(val bytes: Int = 64 shl 20, val triangles: Int = 150_000, val vertices: Int = 300_000, val nodes: Int = 2_000, val joints: Int = 128, val images: Int = 32)

/** Vertices are [Gltf.STRIDE] floats each: place, normal, picture place, colour, joints, weights. */
class Mesh(val vertices: FloatArray, val indices: IntArray, val material: Int)

class Material(
    val name: String, val colour: FloatArray, val picture: Int, val metal: Float, val rough: Float, val metalPicture: Int,
    val light: FloatArray, val lightPicture: Int, val clear: Boolean, val cut: Float, val react: String,
    val bumps: Int, val bumpSize: Float, val shade: Int, val unlit: Boolean,
    /** Turns, scales and shifts the pictures: x = m0 u + m1 v + m2, y = m3 u + m4 v + m5. */
    val shift: FloatArray,
)

class Node(
    val name: String, val children: IntArray, val mesh: Int, val skin: Int,
    val move: FloatArray, val turn: FloatArray, val scale: FloatArray, val matrix: FloatArray?,
    /** What in the music this node follows, from extras.fingersonfire.react or the end of its name. */
    val react: String,
)

class Skin(val joints: IntArray, val inverse: FloatArray)

class Channel(val node: Int, val path: Char, val times: FloatArray, val values: FloatArray, val cubic: Boolean, val step: Boolean)

class Clip(val name: String, val channels: List<Channel>) { val seconds: Float = channels.maxOfOrNull { it.times.lastOrNull() ?: 0f } ?: 0f }

/**
 * A glTF 2.0 model: .glb, or .gltf with its data inside it or found by [files]. This is the form of every
 * stage, character, guitar and note gem, the built-in ones included.
 *
 * An owned file is not trusted: every count, offset and size is checked before use, and anything the
 * game cannot show is refused with a reason rather than drawn wrong.
 */
class Gltf private constructor(private val root: Map<String, Any?>, private val inside: ByteBuffer?, private val files: (String) -> ByteArray?, private val budget: Budget) {
    private val views = root["bufferViews"].objects()
    private val accessors = root["accessors"].objects()
    private val buffers = arrayOfNulls<ByteBuffer>(root["buffers"].objects().size)

    val materials: List<Material>
    val meshes: List<List<Mesh>>
    val nodes: List<Node>
    val roots: IntArray
    val skins: List<Skin>
    val clips: List<Clip>
    val images: List<ByteArray>

    /** What the maker says to the game: extras.fingersonfire of the scene, or of the file. */
    val notes: Map<String, Any?> = root["scenes"].objects().getOrNull(root["scene"].int(0)).obj()["extras"].obj()["fingersonfire"].obj().ifEmpty { root["asset"].obj()["extras"].obj()["fingersonfire"].obj() }
    var triangles = 0
        private set
    private var outside = 0L

    init {
        val version = root["asset"].obj()["version"].text()
        if (!version.startsWith("2.")) no(if (version.isEmpty()) "it does not say which glTF version it is" else "it is glTF $version, and the game reads 2.0")
        val needs = root["extensionsRequired"].list().map { it.text() } - UNDERSTOOD
        if (needs.isNotEmpty()) no("it needs ${needs.first()}, which the game cannot read. Export it again without compression")
        if (root["nodes"].list().size > budget.nodes) no("it has more than ${budget.nodes} parts")
        if (root["images"].list().size > budget.images) no("it has more than ${budget.images} pictures")
        images = root["images"].objects().map { i -> if (i["bufferView"] != null) view(i["bufferView"].int(-1)).let { b -> ByteArray(b.remaining()).also { b.get(it) } } else uri(i["uri"].text()) }
        val textures = root["textures"].objects().map { it["source"].int(-1) }
        fun picture(v: Any?) = v.obj()["index"]?.let { textures.getOrNull(it.int(-1)) }?.takeIf { it in images.indices } ?: -1
        materials = root["materials"].objects().map { m ->
            val p = m["pbrMetallicRoughness"].obj()
            val strength = m["extensions"].obj()["KHR_materials_emissive_strength"].obj()["emissiveStrength"].num(1.0).coerceIn(0.0, 20.0)
            Material(m["name"].text(), floats(p["baseColorFactor"], 4, 1f), picture(p["baseColorTexture"]), p["metallicFactor"].num(1.0).toFloat().coerceIn(0f, 1f), p["roughnessFactor"].num(1.0).toFloat().coerceIn(0f, 1f),
                picture(p["metallicRoughnessTexture"]), floats(m["emissiveFactor"], 3, 0f).also { e -> for (k in e.indices) e[k] *= strength.toFloat() }, picture(m["emissiveTexture"]),
                m["alphaMode"].text() == "BLEND", if (m["alphaMode"].text() == "MASK") m["alphaCutoff"].num(0.5).toFloat() else 0f, reaction(m),
                picture(m["normalTexture"]), m["normalTexture"].obj()["scale"].num(1.0).toFloat().coerceIn(-4f, 4f), picture(m["occlusionTexture"]), m["extensions"].obj()["KHR_materials_unlit"] != null, shift(p["baseColorTexture"]))
        }
        meshes = root["meshes"].objects().map { m -> m["primitives"].objects().mapNotNull(::primitive) }
        nodes = root["nodes"].objects().map { n ->
            Node(n["name"].text(), n["children"].list().map { it.int(-1) }.toIntArray(), n["mesh"].int(-1), n["skin"].int(-1), floats(n["translation"], 3, 0f), turn(n["rotation"]), floats(n["scale"], 3, 1f),
                n["matrix"]?.let { floats(it, 16, 0f) }, reaction(n))
        }
        roots = tree()
        skins = root["skins"].objects().map { s ->
            val joints = s["joints"].list().map { it.int(-1) }.toIntArray()
            if (joints.size > budget.joints) no("it has more than ${budget.joints} bones")
            if (joints.any { it !in nodes.indices }) no("its bones are damaged")
            val inverse = s["inverseBindMatrices"]?.let { read(it.int(-1), 16) } ?: FloatArray(joints.size * 16) { if (it % 16 % 5 == 0) 1f else 0f }
            if (inverse.size < joints.size * 16) no("its bones are damaged")
            Skin(joints, inverse)
        }
        if (nodes.any { it.mesh >= meshes.size || it.skin >= skins.size }) no("it is damaged")
        clips = root["animations"].objects().map { a ->
            val samplers = a["samplers"].objects()
            Clip(a["name"].text(), a["channels"].objects().mapNotNull { c -> channel(c, samplers) })
        }
    }

    private fun primitive(p: Map<String, Any?>): Mesh? {
        if (p["mode"].int(4) != 4) return null
        val at = p["attributes"].obj()
        val place = read(at["POSITION"].int(-1), 3)
        val n = place.size / 3
        if (n > budget.vertices) no("it has more than ${budget.vertices} points")
        val indices = p["indices"]?.let { i -> read(i.int(-1), 1).let { f -> IntArray(f.size) { f[it].toInt() } } } ?: IntArray(n) { it }
        if (indices.size % 3 != 0 || indices.any { it !in 0 until n }) no("its triangles are damaged")
        triangles += indices.size / 3
        if (triangles > budget.triangles) no("it has more than ${budget.triangles} triangles")
        fun extra(name: String, size: Int) = at[name]?.let { read(it.int(-1), size) }?.takeIf { it.size >= n * size }
        val normals = extra("NORMAL", 3) ?: flatNormals(place, indices)
        val uv = extra("TEXCOORD_0", 2)
        val tint = at["COLOR_0"]?.let { c -> val size = if (accessors.getOrNull(c.int(-1)).obj()["type"].text() == "VEC3") 3 else 4; read(c.int(-1), size).takeIf { it.size >= n * size }?.to(size) }
        val joints = extra("JOINTS_0", 4)
        val weights = extra("WEIGHTS_0", 4)
        val v = FloatArray(n * STRIDE)
        for (i in 0 until n) {
            val o = i * STRIDE
            for (k in 0..2) { v[o + k] = place[i * 3 + k]; v[o + 3 + k] = normals[i * 3 + k] }
            if (uv != null) { v[o + 6] = uv[i * 2]; v[o + 7] = uv[i * 2 + 1] }
            for (k in 0..3) v[o + 8 + k] = if (tint == null || k >= tint.second) 1f else tint.first[i * tint.second + k]
            if (joints != null && weights != null) {
                val sum = (0..3).sumOf { weights[i * 4 + it].toDouble() }.toFloat()
                for (k in 0..3) { v[o + 12 + k] = joints[i * 4 + k]; v[o + 16 + k] = if (sum > 1e-6f) weights[i * 4 + k] / sum else if (k == 0) 1f else 0f }
            }
        }
        return Mesh(v, indices, p["material"].int(-1).takeIf { it < materials.size } ?: -1)
    }

    private fun flatNormals(p: FloatArray, ix: IntArray): FloatArray {
        val out = FloatArray(p.size)
        for (t in ix.indices step 3) {
            val (a, b, c) = Triple(ix[t] * 3, ix[t + 1] * 3, ix[t + 2] * 3)
            val ux = p[b] - p[a]; val uy = p[b + 1] - p[a + 1]; val uz = p[b + 2] - p[a + 2]
            val vx = p[c] - p[a]; val vy = p[c + 1] - p[a + 1]; val vz = p[c + 2] - p[a + 2]
            val nx = uy * vz - uz * vy; val ny = uz * vx - ux * vz; val nz = ux * vy - uy * vx
            for (k in intArrayOf(a, b, c)) { out[k] += nx; out[k + 1] += ny; out[k + 2] += nz }
        }
        for (i in out.indices step 3) { val l = max(1e-9f, sqrt(out[i] * out[i] + out[i + 1] * out[i + 1] + out[i + 2] * out[i + 2])); for (k in 0..2) out[i + k] /= l }
        return out
    }

    /** The nodes that are nobody's child. Each may have one parent only, or drawing would not end. */
    private fun tree(): IntArray {
        val parents = IntArray(nodes.size)
        for (n in nodes) for (c in n.children) { if (c !in nodes.indices || ++parents[c] > 1) no("its parts are tangled") }
        val scene = root["scenes"].objects().getOrNull(root["scene"].int(0))?.get("nodes").list().map { it.int(-1) }.filter { it in nodes.indices && parents[it] == 0 }.distinct()
        val tops = scene.ifEmpty { nodes.indices.filter { parents[it] == 0 } }
        if (nodes.isNotEmpty() && nodes.indices.none { parents[it] == 0 }) no("its parts are tangled")
        // One parent each and no way back to a root: whatever is left over is a ring, and is never reached.
        return tops.toIntArray()
    }

    private fun channel(c: Map<String, Any?>, samplers: List<Map<String, Any?>>): Channel? {
        val target = c["target"].obj()
        val node = target["node"].int(-1)
        val path = when (target["path"].text()) { "translation" -> 'm'; "rotation" -> 't'; "scale" -> 's'; else -> return null }
        val s = samplers.getOrNull(c["sampler"].int(-1)) ?: return null
        if (node !in nodes.indices) return null
        val cubic = s["interpolation"].text() == "CUBICSPLINE"
        val times = read(s["input"].int(-1), 1)
        val size = if (path == 't') 4 else 3
        val values = read(s["output"].int(-1), size)
        if (times.isEmpty() || values.size < times.size * size * (if (cubic) 3 else 1) || (1 until times.size).any { !(times[it] > times[it - 1]) }) no("its movement is damaged")
        return Channel(node, path, times, values, cubic, s["interpolation"].text() == "STEP")
    }

    private fun read(index: Int, size: Int): FloatArray {
        val a = accessors.getOrNull(index) ?: no("it is damaged")
        if (a["sparse"] != null) no("it uses sparse data, which the game cannot read")
        val parts = when (a["type"].text()) { "SCALAR" -> 1; "VEC2" -> 2; "VEC3" -> 3; "VEC4" -> 4; "MAT4" -> 16; else -> 0 }
        if (parts != size) no("it is damaged")
        val count = a["count"].int(-1)
        val (bytes, top) = when (a["componentType"].int()) { 5120 -> 1 to 127f; 5121 -> 1 to 255f; 5122 -> 2 to 32767f; 5123 -> 2 to 65535f; 5125 -> 4 to 1f; 5126 -> 4 to 1f; else -> no("it is damaged") }
        if (count < 0 || count.toLong() * size > budget.bytes) no("it is too large")
        if (a["bufferView"] == null) return FloatArray(count * size)
        val v = views.getOrNull(a["bufferView"].int(-1)) ?: no("it is damaged")
        val b = view(a["bufferView"].int(-1))
        val stride = v["byteStride"].int(0).let { if (it in 1..252) it else bytes * size }
        val from = a["byteOffset"].num()
        if (from < 0 || count > 0 && from + (count - 1L) * stride + bytes * size > b.limit()) no("it is cut short")
        val kind = a["componentType"].int()
        val scaled = a["normalized"].flag() && kind != 5126
        return FloatArray(count * size) { k ->
            val at = from.toInt() + k / size * stride + k % size * bytes
            val x = when (kind) { 5120 -> b.get(at).toFloat(); 5121 -> (b.get(at).toInt() and 255).toFloat(); 5122 -> b.getShort(at).toFloat(); 5123 -> (b.getShort(at).toInt() and 65535).toFloat(); 5125 -> (b.getInt(at).toLong() and 0xFFFFFFFFL).toFloat(); else -> b.getFloat(at) }
            if (!x.isFinite()) no("it has impossible numbers")
            if (scaled) max(-1f, x / top) else x
        }
    }

    private fun view(index: Int): ByteBuffer {
        val v = views.getOrNull(index) ?: no("it is damaged")
        val b = buffer(v["buffer"].int(-1))
        val from = v["byteOffset"].num()
        val size = v["byteLength"].num(-1.0)
        if (from < 0 || size < 0 || from + size > b.limit()) no("it is cut short")
        return b.duplicate().order(ByteOrder.LITTLE_ENDIAN).also { it.position(from.toInt()); it.limit((from + size).toInt()) }.slice().order(ByteOrder.LITTLE_ENDIAN)
    }

    private fun buffer(k: Int): ByteBuffer {
        if (k !in buffers.indices) no("it is damaged")
        buffers[k]?.let { return it }
        val name = root["buffers"].objects()[k]["uri"].text()
        val b = if (name.isEmpty()) inside ?: no("it is damaged") else ByteBuffer.wrap(uri(name))
        return b.also { buffers[k] = it }
    }

    private fun uri(s: String): ByteArray {
        if (s.startsWith("data:")) return try { Base64.getMimeDecoder().decode(s.substringAfter("base64,", "")) } catch (e: IllegalArgumentException) { no("it is damaged") }
        if (s.isEmpty() || "://" in s || s.startsWith("/") || ".." in s) no("it points outside itself")
        val name = s.replace("%20", " ")
        val b = files(name) ?: no("the file $name is missing. A .gltf with separate files has to be packed with them in one zip")
        outside += b.size
        if (outside > budget.bytes) no("it is larger than ${budget.bytes shr 20} MB")
        return b
    }

    companion object {
        const val STRIDE = 20
        val LAYOUT = intArrayOf(3, 3, 2, 4, 4, 4)
        private val UNDERSTOOD = setOf("KHR_materials_emissive_strength", "KHR_materials_specular", "KHR_materials_ior", "KHR_materials_clearcoat", "KHR_materials_sheen", "KHR_materials_unlit", "KHR_mesh_quantization", "KHR_texture_transform")
        private fun no(why: String): Nothing = throw FormatException("This model cannot be used: $why.")

        private fun floats(v: Any?, n: Int, other: Float) = v.list().let { l -> FloatArray(n) { k -> l.getOrNull(k).num(other.toDouble()).toFloat().coerceIn(-1e6f, 1e6f) } }
        private fun turn(v: Any?): FloatArray { val q = floats(v ?: listOf(0.0, 0.0, 0.0, 1.0), 4, 0f); val l = sqrt(q.sumOf { (it * it).toDouble() }).toFloat(); return if (l < 1e-6f) floatArrayOf(0f, 0f, 0f, 1f) else FloatArray(4) { q[it] / l } }

        private fun shift(texture: Any?): FloatArray {
            val t = texture.obj()["extensions"].obj()["KHR_texture_transform"].obj()
            val (x, y) = floats(t["offset"], 2, 0f).let { it[0] to it[1] }
            val (w, h) = floats(t["scale"], 2, 1f).let { it[0] to it[1] }
            val a = t["rotation"].num().toFloat()
            return floatArrayOf(kotlin.math.cos(a) * w, sin(a) * h, x, -sin(a) * w, kotlin.math.cos(a) * h, y)
        }

        /**
         * Any form a model comes in: .glb, .gltf with its data inside, or a zip that holds one of them together
         * with the files it names.
         */
        fun load(b: ByteArray, budget: Budget = Budget()): Gltf {
            if (b.size < 4 || b[0] != 'P'.code.toByte() || b[1] != 'K'.code.toByte()) return open(b, budget)
            val zip = Zip.open(b)
            val found = zip.names.filter { (it.endsWith(".glb", true) || it.endsWith(".gltf", true)) && !it.substringAfterLast('/').startsWith(".") && !it.startsWith("__MACOSX") }
            if (found.size != 1) no(if (found.isEmpty()) "the zip holds no .glb or .gltf file" else "the zip holds ${found.size} models. Pack one at a time")
            if (zip.size(found[0]) > budget.bytes) no("it is larger than ${budget.bytes shr 20} MB")
            val folder = found[0].substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
            return open(zip.read(found[0]), budget) { name -> (folder + name).takeIf { it in zip.names && zip.size(it) <= budget.bytes }?.let(zip::read) }
        }

        /** "beat", "string3" and so on, from extras.fingersonfire.react, or a name such as "Lamp@beat". */
        private fun reaction(m: Map<String, Any?>): String = m["extras"].obj()["fingersonfire"].obj()["react"].text().ifEmpty { m["name"].text().substringAfter('@', "") }.lowercase().take(24)

        fun open(b: ByteArray, budget: Budget = Budget(), files: (String) -> ByteArray? = { null }): Gltf {
            if (b.size > budget.bytes) no("it is larger than ${budget.bytes shr 20} MB")
            val d = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
            if (b.size < 20 || d.getInt(0) != 0x46546C67) return Gltf(Json.parse(b).obj().ifEmpty { no("it is not a glTF file") }, null, files, budget)
            if (d.getInt(4) != 2) no("it is not glTF 2")
            var at = 12
            var json: Map<String, Any?>? = null
            var inside: ByteBuffer? = null
            while (at + 8 <= b.size) {
                val size = d.getInt(at)
                val kind = d.getInt(at + 4)
                if (size < 0 || size > b.size - at - 8) no("it is cut short")
                if (kind == 0x4E4F534A && json == null) json = Json.parse(b.copyOfRange(at + 8, at + 8 + size)).obj()
                if (kind == 0x004E4942 && inside == null) inside = ByteBuffer.wrap(b, at + 8, size).slice().order(ByteOrder.LITTLE_ENDIAN)
                at += 8 + size + (4 - size % 4) % 4
            }
            return Gltf(json ?: no("it is damaged"), inside, files, budget)
        }
    }
}

/** Where every part of a model is at a moment, with its movement and the music worked in. */
class Pose(private val model: Gltf) {
    val worlds = Array(model.nodes.size) { FloatArray(16) }
    private val move = Array(model.nodes.size) { model.nodes[it].move.clone() }
    private val turn = Array(model.nodes.size) { model.nodes[it].turn.clone() }
    private val scale = Array(model.nodes.size) { model.nodes[it].scale.clone() }
    private val moved = BooleanArray(model.nodes.size)
    private val value = FloatArray(4)
    // A child only needs its local transform until its world matrix is complete.
    // Recursion reads the parent's world matrix, never this scratch space.
    private val local = FloatArray(16)

    // Keep the per-node result primitive even when the runtime cannot inline the callback.
    fun interface Swell { operator fun invoke(node: Node): Float }

    /** [clip] at [seconds], going round; [swell] is how much larger each node is drawn for the music. */
    fun set(clip: Clip?, seconds: Float, swell: Swell = Swell { 1f }) {
        for (k in model.nodes.indices) { model.nodes[k].move.copyInto(move[k]); model.nodes[k].turn.copyInto(turn[k]); model.nodes[k].scale.copyInto(scale[k]); moved[k] = false }
        if (clip != null && clip.seconds > 0) for (c in clip.channels) {
            sample(c, seconds.mod(clip.seconds))
            moved[c.node] = true
            when (c.path) { 'm' -> value.copyInto(move[c.node], 0, 0, 3); 't' -> value.copyInto(turn[c.node]); else -> value.copyInto(scale[c.node], 0, 0, 3) }
        }
        for (r in model.roots) place(r, null, swell, 0)
    }

    private fun place(k: Int, parent: FloatArray?, swell: Swell, depth: Int) {
        if (depth > 200) return
        val n = model.nodes[k]
        val s = swell(n)
        val w = worlds[k]
        val m = if (parent == null) w else local
        if (n.matrix != null && !moved[k]) {
            n.matrix.copyInto(m)
            for (i in 0..11) m[i] *= s
        } else composeInto(m, move[k], turn[k], scale[k], s)
        if (parent != null) Mat4.timesInto(parent, m, w)
        for (c in n.children) place(c, w, swell, depth + 1)
    }

    private fun sample(c: Channel, t: Float) {
        val n = if (c.path == 't') 4 else 3
        var k = c.times.binarySearch(t).let { if (it < 0) -it - 2 else it }.coerceIn(0, c.times.size - 1)
        val next = min(k + 1, c.times.size - 1)
        if (t < c.times[0]) k = 0
        val span = c.times[next] - c.times[k]
        val f = if (span <= 0 || c.step) 0f else ((t - c.times[k]) / span).coerceIn(0f, 1f)
        val v = c.values
        if (c.cubic) {
            val f2 = f * f; val f3 = f2 * f
            for (i in 0 until n) value[i] = (2 * f3 - 3 * f2 + 1) * v[(k * 3 + 1) * n + i] + (f3 - 2 * f2 + f) * span * v[(k * 3 + 2) * n + i] + (3 * f2 - 2 * f3) * v[(next * 3 + 1) * n + i] + (f3 - f2) * span * v[next * 3 * n + i]
        } else if (n == 3) for (i in 0..2) value[i] = v[k * 3 + i] + (v[next * 3 + i] - v[k * 3 + i]) * f
        else {
            var dot = 0f
            for (i in 0..3) dot += v[k * 4 + i] * v[next * 4 + i]
            val sign = if (dot < 0) -1f else 1f
            val a = acos(min(1f, abs(dot)))
            val (p, q) = if (a < 0.02f) 1 - f to f * sign else sin((1 - f) * a) / sin(a) to sign * sin(f * a) / sin(a)
            for (i in 0..3) value[i] = v[k * 4 + i] * p + v[next * 4 + i] * q
        }
        if (n == 4) { val l = max(1e-9f, sqrt(value[0] * value[0] + value[1] * value[1] + value[2] * value[2] + value[3] * value[3])); for (i in 0..3) value[i] /= l }
    }

    companion object {
        fun compose(m: FloatArray, q: FloatArray, s: FloatArray, more: Float = 1f): FloatArray =
            FloatArray(16).also { composeInto(it, m, q, s, more) }

        private fun composeInto(out: FloatArray, m: FloatArray, q: FloatArray, s: FloatArray, more: Float) {
            val (x, y, z, w) = q
            val sx = s[0] * more; val sy = s[1] * more; val sz = s[2] * more
            out[0] = (1 - 2 * (y * y + z * z)) * sx
            out[1] = 2 * (x * y + z * w) * sx
            out[2] = 2 * (x * z - y * w) * sx
            out[3] = 0f
            out[4] = 2 * (x * y - z * w) * sy
            out[5] = (1 - 2 * (x * x + z * z)) * sy
            out[6] = 2 * (y * z + x * w) * sy
            out[7] = 0f
            out[8] = 2 * (x * z + y * w) * sz
            out[9] = 2 * (y * z - x * w) * sz
            out[10] = (1 - 2 * (x * x + y * y)) * sz
            out[11] = 0f
            out[12] = m[0]; out[13] = m[1]; out[14] = m[2]; out[15] = 1f
        }
    }
}
