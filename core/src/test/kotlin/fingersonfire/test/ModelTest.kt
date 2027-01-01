package fingersonfire.test

import java.io.File
import kotlin.math.*
import fingersonfire.chart.FormatException
import fingersonfire.model.*
import fingersonfire.gfx.Blend
import fingersonfire.gfx.Mat4
import fingersonfire.scene.Gear
import fingersonfire.scene.Look
import fingersonfire.scene.Worn

private val DEMO = File("../godot-jvm-3d-demo-main/demo")

val modelTest = suite("models") {
    case("pose matrix products preserve ordered float accumulation") {
        val random = java.util.Random(334)
        val out = FloatArray(16)
        repeat(256) { pass ->
            val a = FloatArray(16) { if (pass == 0) -0f else random.nextFloat() * 8 - 4 }
            val b = FloatArray(16) { if (pass == 0) 1f else random.nextFloat() * 8 - 4 }
            Mat4.timesInto(a, b, out)
            for (i in out.indices) {
                var expected = 0f
                for (k in 0..3) expected += a[k * 4 + i % 4] * b[i / 4 * 4 + k]
                same(expected.toRawBits(), out[i].toRawBits())
            }
        }
    }
    case("stage anchors track animated parents and live music in model order") {
        val model = Gltf.open("""{"asset":{"version":"2.0"},"nodes":[
            {"children":[1,2,3,4,5]},
            {"name":"PoOl left","translation":[1,0,0],"extras":{"fingersonfire":{"react":"level2"}}},
            {"name":"CHARACTER","translation":[2,0,0]},
            {"name":"guitar","translation":[3,0,0]},
            {"name":"pool right","translation":[4,0,0],"extras":{"fingersonfire":{"react":"string1"}}},
            {"name":"character","translation":[5,0,0]}]}""".toByteArray())
        val prop = Gltf.open(Demo.cube())
        val positions = mutableListOf<Float>()
        val gfx = object : Blind() {
            override fun matrix(name: String, m: FloatArray) {
                super.matrix(name, m)
                if (name == "uWorld") positions += m[12]
            }
        }
        val gear = Gear(gfx, Worn(model, prop, prop), PICTURES, Look.STORM)
        gear.stage.clip = Clip("move", listOf(Channel(0, 'm', floatArrayOf(0f, 1f),
            floatArrayOf(0f, 0f, 0f, 8f, 0f, 0f), false, false)))
        val music = Music()
        for (t in listOf(0f, .5f, .75f, 0f)) {
            music.levels[2] = t
            music.strings[0] = 1f - t
            gear.stage.pose(t, music)
            val x = 8f * t
            same(listOf(x + 1f, x + 4f), gear.pools.map { it.world[12] })
            same(listOf(t, 1f - t), gear.pools.map { it.signal.read(music) })
            positions.clear()
            gear.drawAttachments(Mat4.identity(), t, music)
            same(listOf(x + 2f, x + 3f), positions)
        }
        val other = Gear(gfx, Worn(prop, prop, prop), PICTURES, Look.STORM)
        positions.clear()
        other.drawAttachments(Mat4.identity(), 0f, music)
        check(other.pools.isEmpty() && positions.isEmpty())
    }
    case("pose matrices preserve parents, siblings and authored transforms after animation") {
        val model = Gltf.open("""{"asset":{"version":"2.0"},"nodes":[
            {"translation":[3,4,5],"scale":[2,3,4],"children":[1,3]},
            {"matrix":[1,0,0,0,0,1,0,0,0,0,1,0,1,2,3,1],"children":[2]},
            {"translation":[0,1,0]},{"translation":[-1,0,1]}]}""".toByteArray())
        val pose = Pose(model)
        val source = model.nodes[1].matrix!!.clone()
        val clip = Clip("move", listOf(Channel(1, 'm', floatArrayOf(0f, 1f),
            floatArrayOf(0f, 0f, 0f, 2f, 2f, 2f), false, false)))
        val child = pose.worlds[2]
        repeat(3) {
            pose.set(clip, 0.5f)
            same(listOf(5f, 10f, 9f), child.slice(12..14))
            pose.set(null, 0f) { if (it === model.nodes[1]) 2f else 1f }
            same(listOf(5f, 16f, 17f), child.slice(12..14))
            same(listOf(1f, 4f, 9f), pose.worlds[3].slice(12..14))
            check(child === pose.worlds[2] && source.contentEquals(model.nodes[1].matrix))
        }
    }
    case("pose allocation sample across animated stage transforms") {
        val model = Gltf.open(StormArena.make())
        val pose = Pose(model)
        val clip = model.clips.firstOrNull()
        val swell = Pose.Swell { if (it.react == "thump") 1.05f else 1f }
        repeat(500) { pose.set(clip, it / 60f, swell) }
        val bean = (java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean)
            ?.takeIf { it.isThreadAllocatedMemorySupported && it.isThreadAllocatedMemoryEnabled }
        var fingerprint = 0L
        val before = bean?.currentThreadAllocatedBytes ?: 0L
        repeat(1200) {
            pose.set(clip, it / 60f, swell)
            for (matrix in pose.worlds) for (v in matrix) fingerprint = fingerprint * 1000003L + v.toRawBits()
        }
        val bytes = (bean?.currentThreadAllocatedBytes ?: 0L) - before
        println("        pose nodes=${model.nodes.size} hash=$fingerprint host bytes/pass=${if (bean == null) "n/a" else bytes / 1200}")
        if (java.lang.Boolean.getBoolean("fof.poseBench")) {
            val clock = java.lang.management.ManagementFactory.getThreadMXBean()
            if (clock.isCurrentThreadCpuTimeSupported && clock.isThreadCpuTimeEnabled) {
                val start = clock.currentThreadCpuTime
                repeat(12000) { pose.set(clip, it / 60f, swell) }
                println("        pose CPU ns/pass=${(clock.currentThreadCpuTime - start) / 12000}")
            }
        }
    }
    case("stage draw allocation sample with changing light levels") {
        var hash = 0L
        var worlds = 0
        val gfx = object : Blind() {
            override fun matrix(name: String, m: FloatArray) {
                super.matrix(name, m)
                if (name == "uWorld") worlds++
                for (v in m) hash = hash * 1000003L + v.toRawBits()
            }
        }
        val view = ModelView(gfx, Gltf.open(StormArena.make()), PICTURES, gfx.shader("", ""))
        val world = Mat4.identity()
        val cameras = arrayOf(Mat4.identity(), Mat4.look(1f, 3f, -5f, 0f, 0f, 0f))
        val originals = cameras.map { it.clone() }
        val music = Music()
        fun pass(i: Int) {
            music.levels.fill((i % 11) * 0.1f)
            music.beat = (i % 7) * 0.1f
            world[12] = (i % 9) * 0.25f
            view.pose(i / 60f, music)
            view.draw(cameras[i % 2], world, music)
        }
        repeat(500) { pass(it) }
        hash = 0; worlds = 0
        val bean = (java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean)
            ?.takeIf { it.isThreadAllocatedMemorySupported && it.isThreadAllocatedMemoryEnabled }
        val before = bean?.currentThreadAllocatedBytes ?: 0L
        repeat(1200) { pass(it) }
        val bytes = bean?.let { (it.currentThreadAllocatedBytes - before) / 1200 }
        println("        stage host bytes/pass=$bytes worlds=$worlds hash=$hash")
        same(1200 * view.draws, worlds)
        for (i in cameras.indices) check(originals[i].contentEquals(cameras[i]))
        check(world.contentEquals(Mat4.identity().also { it[12] = (1199 % 9) * 0.25f }))
        same(1700 * view.draws, gfx.draws)
    }
    case("lighting tags sample live channels and preserve fallback rules") {
        val tags = listOf("beat", "thump", "bar", "streak", "heat", "hit", "level3", "level", "level9",
            "string2", "stringx", "string0", "other")
        val expected = listOf(.1f, .1f, .2f, .3f, .3f, .4f, .6f, .5f, 0f, .8f, .7f, 0f, 0f)
        val model = Gltf.open(GlbWriter().run {
            write(tags.map { tag ->
                val lamp = material("lamp", 0f, 0f, 0f, light = floatArrayOf(1f, 0f, 0f), react = tag)
                node("lamp", box(1f, 1f, 1f, lamp))
            })
        })
        val music = Music()
        val gfx = object : Blind() {
            var red = -1f
            override fun set(name: String, vararg v: Float) { if (name == "uGlow") red = v[0] }
            override fun draw(mesh: Int) {
                val tag = tags[draws % tags.size]
                val level = if (draws < tags.size) 0f else expected[draws % tags.size]
                same(0.10f + 0.90f * level, red, tag)
                super.draw(mesh)
            }
        }
        val view = ModelView(gfx, model, PICTURES, gfx.shader("", ""))
        val identity = Mat4.identity()
        view.draw(identity, identity, music)
        music.beat = .1f; music.bar = .2f; music.heat = .3f; music.hit = .4f
        music.levels[0] = .5f; music.levels[3] = .6f
        music.strings[0] = .7f; music.strings[1] = .8f
        view.draw(identity, identity, music)
        same(2 * tags.size, gfx.draws)
    }
    case("one material can show both lit and dim bars within a draw pass") {
        val model = Gltf.open(GlbWriter().run {
            val lamp = material("lamp", 0f, 0f, 0f, light = floatArrayOf(1f, 0f, 0f), react = "level0")
            val mesh = box(1f, 1f, 1f, lamp)
            write(listOf(node("low", mesh, react = "step2"), node("high", mesh, react = "step7")))
        })
        val shown = mutableListOf<Float>()
        val gfx = object : Blind() {
            var red = -1f
            override fun set(name: String, vararg v: Float) { if (name == "uGlow") red = v[0] }
            override fun draw(mesh: Int) { super.draw(mesh); shown += red }
        }
        val view = ModelView(gfx, model, PICTURES, gfx.shader("", ""))
        val identity = Mat4.identity()
        for (level in listOf(0.5f, 1f, 0f)) {
            view.draw(identity, identity, Music().apply { levels[0] = level })
        }
        same(listOf(1f, 0.04f, 1f, 1f, 0.04f, 0.04f), shown)
    }
    case("model uniforms refresh per pass and retain music-reactive lighting") {
        val names = listOf("uSkinned", "uColour", "uSurface", "uGlow", "uDetail", "uShiftX", "uShiftY")
        val values = mutableMapOf<String, FloatArray>()
        val repeated = mutableMapOf<String, Int>()
        val glow = mutableListOf<List<Float>>()
        var signature = 0L
        var writes = 0
        val gfx = object : Blind() {
            override fun use(shader: Int) {
                super.use(shader)
                values.clear()
            }
            override fun set(name: String, vararg v: Float) {
                writes++
                if (v.contentEquals(values[name])) repeated[name] = (repeated[name] ?: 0) + 1
                values[name] = v
            }
            override fun draw(mesh: Int) {
                super.draw(mesh)
                for (name in names) for (f in values.getValue(name)) {
                    check(f.isFinite())
                    signature = signature * 1000003L + f.toRawBits()
                }
                glow += values.getValue("uGlow").toList()
            }
        }
        val view = ModelView(gfx, Gltf.open(StormArena.make()), PICTURES, gfx.shader("", ""))
        val identity = Mat4.identity()
        for (level in listOf(0f, 0.65f)) {
            view.draw(identity, identity, Music().apply { beat = level; heat = level; levels.fill(level) })
        }
        println("        draws=${gfx.draws} writes=$writes repeats=$repeated effective=$signature")
        check(gfx.draws == view.draws * 2)
        check(glow.take(view.draws) != glow.drop(view.draws))
        check(repeated.isEmpty())
    }
    case("model bindings change from textured to white and back for transparent parts") {
        val json = """{"asset":{"version":"2.0"},
            "buffers":[{"uri":"triangle","byteLength":36}],
            "bufferViews":[{"buffer":0,"byteLength":36}],
            "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"}],
            "images":[{"uri":"pixel"}],"textures":[{"source":0}],
            "materials":[{"pbrMetallicRoughness":{"baseColorTexture":{"index":0}}},{},
                {"alphaMode":"BLEND","pbrMetallicRoughness":{"baseColorTexture":{"index":0}}}],
            "meshes":[{"primitives":[{"attributes":{"POSITION":0},"material":0},
                {"attributes":{"POSITION":0},"material":1},{"attributes":{"POSITION":0},"material":2}]}],
            "nodes":[{"mesh":0}]}"""
        val model = Gltf.open(json.toByteArray()) {
            if (it == "pixel") byteArrayOf(1) else java.nio.ByteBuffer.allocate(36).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                .putFloat(12, 1f).putFloat(28, 1f).array()
        }
        val seen = mutableListOf<Int>()
        val gfx = object : Blind() {
            var pic = 0
            var white = 0
            var blend: Blend? = null
            override fun texture(name: String, unit: Int, texture: Int) {
                super.texture(name, unit, texture)
                if (unit == 0) pic = texture
                if (unit == 3) white = texture
            }
            override fun state(blend: Blend, depthTest: Boolean, depthWrite: Boolean) {
                check(depthTest && depthWrite == (blend == Blend.NONE))
                this.blend = blend
            }
            override fun draw(mesh: Int) {
                check(blend == if (draws == 2) Blend.ALPHA else Blend.NONE)
                check(pic > 0 && white > 0 && (pic == white) == (draws == 1))
                seen += pic
                super.draw(mesh)
            }
        }
        val view = ModelView(gfx, model, Pictures { Picture(1, 1, ByteArray(4)) }, gfx.shader("", ""))
        view.draw(Mat4.identity(), Mat4.identity(), Music())
        check(seen.size == 3 && seen.first() == seen.last())
    }
    case("model bindings are complete per pass without redundant submissions") {
        val samplers = listOf("uPic", "uMetalPic", "uGlowPic", "uBones", "uBumps", "uShade")
        val units = IntArray(samplers.size)
        var bindings = 0
        var states = 0
        var opaque = false
        val gfx = object : Blind() {
            override fun use(shader: Int) {
                super.use(shader)
                // An intervening pass can change every unit and the depth mask.
                units.fill(0)
                opaque = false
            }
            override fun texture(name: String, unit: Int, texture: Int) {
                super.texture(name, unit, texture)
                check(name == samplers[unit])
                units[unit] = texture
                bindings++
            }
            override fun state(blend: Blend, depthTest: Boolean, depthWrite: Boolean) {
                opaque = blend == Blend.NONE && depthTest && depthWrite
                states++
            }
            override fun draw(mesh: Int) {
                // The synthetic model has no images or bones: every sampler needs white.
                check(opaque && units[0] > 0 && units.all { it == units[0] })
                super.draw(mesh)
            }
        }
        val view = ModelView(gfx, Gltf.open(StormArena.make()), PICTURES, gfx.shader("", ""))
        val identity = Mat4.identity()
        repeat(2) { view.draw(identity, identity, Music()) }
        println("        model draws=${gfx.draws} bindings=$bindings states=$states")
        check(view.draws > 1 && gfx.draws == 2 * view.draws)
        check(bindings == 12 && states == 2)
    }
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
