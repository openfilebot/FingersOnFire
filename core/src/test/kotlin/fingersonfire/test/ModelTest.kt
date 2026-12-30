package fingersonfire.test

import java.io.File
import kotlin.math.*
import fingersonfire.chart.FormatException
import fingersonfire.model.*

private val DEMO = File("../godot-jvm-3d-demo-main/demo")

val modelTest = suite("models") {
    case("the built-in stage is an ordinary glTF, with places for a character and a guitar") {
        val m = Gltf.open(StormArena.make()); same(true, m.nodes.any { it.name == "character" } && m.nodes.any { it.name == "guitar" }); same(true, m.triangles < 40_000)
        same(setOf("beat", "heat", "level0", "level1", "level2", "level3", "level4"), m.materials.map { it.react }.filter { it.isNotEmpty() }.toSet())
    }
    case("every model in the Godot demo loads; bones and movement stay sane") {
        val files = DEMO.walk().filter { it.extension == "glb" }.toList(); if (files.isEmpty()) return@case println("        (demo models not found: skipped)")
        for (f in files) { val m = Gltf.open(f.readBytes()); val pose = Pose(m)
            for (c in listOf<Clip?>(null) + m.clips) for (t in 0..10) { pose.set(c, (c?.seconds ?: 0f) * t / 10); for (w in pose.worlds) for (x in w) if (!x.isFinite() || abs(x) > 1e5) throw AssertionError("${f.name} ${c?.name}: $x") } }
        println("        ${files.size} models, ${files.sumOf { Gltf.open(it.readBytes()).clips.size }} movements")
    }
    case("a turn halfway between two is the turn in the middle, and movement goes round") {
        val m = Gltf.open(GlbWriter().run { write(listOf(node("a", box(1f, 1f, 1f, material("m", 1f, 1f, 1f))))) }); val h = sqrt(0.5f)
        val c = Clip("spin", listOf(Channel(0, 't', floatArrayOf(0f, 1f), floatArrayOf(0f, 0f, 0f, 1f, 0f, h, 0f, h), false, false))); val p = Pose(m)
        for (t in listOf(0.5f, 1.5f)) { p.set(c, t); near(cos(PI / 4), p.worlds[0][0].toDouble(), 1e-4) }
    }
    case("models that cannot be shown are refused with a reason") {
        fun why(json: String) = try { Gltf.open(json.toByteArray()); "accepted" } catch (e: FormatException) { e.message!! }
        same(true, "KHR_draco" in why("""{"asset":{"version":"2.0"},"extensionsRequired":["KHR_draco_mesh_compression"]}""")); same(true, "tangled" in why("""{"asset":{"version":"2.0"},"nodes":[{"children":[1]},{"children":[0]}]}"""))
        same(true, "outside itself" in why("""{"asset":{"version":"2.0"},"images":[{"uri":"https://example.com/a.png"}]}""")); same(true, "outside itself" in why("""{"asset":{"version":"2.0"},"images":[{"uri":"../../secret.png"}]}"""))
        same(true, "missing" in why("""{"asset":{"version":"2.0"},"images":[{"uri":"a.png"}]}""")); same(true, "too large" in why("""{"asset":{"version":"2.0"},"accessors":[{"count":2000000000,"type":"VEC3","componentType":5126}],"meshes":[{"primitives":[{"attributes":{"POSITION":0}}]}]}"""))
        fails<FormatException> { Gltf.open(StormArena.make(), Budget(triangles = 100)) }
        same(true, "glTF 1.0" in why("""{"asset":{"version":"1.0"}}""")); why("{}").let { same(true, "which glTF version" in it || "not a glTF" in it, it) }
    }
    case("a note's shape is fitted to its lane, whatever the model's size, and a heavy one is refused") {
        val s = Gltf.open(GlbWriter().run { val m = material("m", 1f, 1f, 1f); write(listOf(node("far away", box(300f, 40f, 100f, m), 5000f, -70f, 12f))) }).shape()
        fun edge(k: Int) = s.vertices.filterIndexed { i, _ -> i % 8 == k }.let { it.min() to it.max() }
        same(-1f to 1f, edge(0)); same(0f to 1f, edge(1)); near(1 / 3.0, edge(2).second.toDouble(), 1e-3)
        fails<FormatException> { Gltf.open(StormArena.make()).shape(100) }
    }
    case("a stage brings its own colours") {
        val b = """{"asset":{"version":"2.0"},"scenes":[{"nodes":[],"extras":{"fingersonfire":{"look":{"a":[0,0.5,2]}}}}]}""".toByteArray()
        same(true, Gltf.open(b).notes.containsKey("look"))
    }
    case(".glb, .gltf with its data inside, and .gltf with separate files in a zip are the same model") {
        val files = DEMO.walk().filter { it.extension == "glb" }.toList(); if (files.isEmpty()) return@case println("        (demo models not found: skipped)")
        for (f in files) {
            val b = f.readBytes(); val d = java.nio.ByteBuffer.wrap(b).order(java.nio.ByteOrder.LITTLE_ENDIAN); val n = d.getInt(12); val json = String(b, 20, n); val data = b.copyOfRange(28 + n, 28 + n + d.getInt(20 + n))
            fun with(uri: String) = json.replace(Regex("\"buffers\"\\s*:\\s*\\[\\s*\\{"), "\"buffers\":[{\"uri\":\"$uri\",").toByteArray()
            val glb = Gltf.load(b); val inside = Gltf.load(with("data:application/octet-stream;base64," + java.util.Base64.getEncoder().encodeToString(data))); val apart = Gltf.load(zipOf("robot/scene.gltf" to with("my%20data.bin"), "robot/my data.bin" to data, "__MACOSX/._scene.gltf" to ByteArray(3)))
            for (m in listOf(inside, apart)) { same(glb.triangles, m.triangles); same(glb.clips.map { it.name to it.seconds }, m.clips.map { it.name to it.seconds }); same(glb.images.map { it.size }, m.images.map { it.size })
                glb.meshes.flatten().zip(m.meshes.flatten()).forEach { (x, y) -> same(true, x.vertices.contentEquals(y.vertices) && x.indices.contentEquals(y.indices), "${f.name} mesh") } }
        }
        fails<FormatException>("no model") { Gltf.load(zipOf("a.txt" to ByteArray(3))) }; fails<FormatException>("two models") { Gltf.load(zipOf("a.glb" to ByteArray(3), "b.glb" to ByteArray(3))) }
    }
    case("damaged models: 20,000") {
        val seed = GlbWriter().run { val a = material("m", 1f, 1f, 1f, react = "beat"); write(listOf(node("a", box(1f, 1f, 1f, a), children = listOf(node("b", bar(1f, 1f, a, 3)))))) }
        fuzz("model", seed, 20_000) { b -> Gltf.open(b).let { m -> Pose(m).set(null, 0f) } }
    }
}
