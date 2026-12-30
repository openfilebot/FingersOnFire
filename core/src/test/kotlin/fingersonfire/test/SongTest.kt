package fingersonfire.test

import java.io.File
import kotlin.math.*
import fingersonfire.audio.*
import fingersonfire.chart.*
import fingersonfire.explore.*
import fingersonfire.game.*
import fingersonfire.model.*
import fingersonfire.practice.*

private const val RATE = 48_000
val nightDrive by lazy { NightDrive.open(RATE) }

val songTest = suite("song") {
    fun level(p: Pcm) = 20 * log10(sqrt(p.data.sumOf { (it / 32768.0).pow(2) } / p.data.size) + 1e-9)
    case("the song that comes with the game: every part can be played, by hands and by the rules") {
        for (p in NightDrive.parts()) {
            val v = SimPlayer(3).play(p); println("        %-7s %3d strikes, %s".format(p.info.name, p.strikes.size, v)); same(true, v.hits >= 90, "${p.info.name}: ${v.hits}")
            for (s in p.strikes) { val f = s.notes.map { it.fret }.filter { it > 0 }; same(true, f.isEmpty() || f.max() - f.min() <= 3); same(s.notes.size, s.notes.map { it.string }.toSet().size) }
            same(true, p.strikes.zipWithNext().all { (a, b) -> b.time - a.time > 0.1 }, "two strikes too close"); same(true, p.strikes.last().end < p.length); same(true, p.strikes.all { s -> p.hands.any { h -> s.time in h.start - 0.01..h.end + 0.01 } })
        }
    }
    case("it is in A minor, and is built of a few pieces that come back") {
        val o = nightDrive; same("A minor", o.harmony.key?.name); for ((k, m) in o.maps.withIndex()) println("        ${o.parts[k].info.name}: " + m.pieces.joinToString { "${it.name} x${it.places.size}" }); same(true, o.maps[0].pieces.size in 5..14); same(true, o.maps[0].pieces.any { it.places.size >= 3 })
    }
    case("its sound: every stem there, balanced, never clipped, each guitar note where it is written") {
        val o = nightDrive; val t0 = System.nanoTime(); NightDrive.open(RATE); println("        made in %.1f s".format((System.nanoTime() - t0) / 1e9)); for ((k, s) in o.mix.stems.withIndex()) { println("        %-16s %.1f dB, loudest %.2f".format(o.stems[k], level(s), s.data.maxOf { abs(it.toInt()) } / 32768.0)); same(true, level(s) in -32.0..-12.0, "${o.stems[k]} at ${level(s)}") }
        val n = o.mix.frames * 2; var over = 0; for (i in 0 until n) if (abs(o.mix.stems.sumOf { it.data.getOrElse(i) { 0 }.toInt() }) > 32767) over++; println("        samples past full scale before the limiter: %.3f %%".format(over * 100.0 / n)); same(true, over < n * 0.004, "$over")
        val at = o.mix.stems[3].attacks; val want = o.parts[0].strikes.filter { s -> s.notes.none { it.has(Tech.LEGATO) } }; val hit = want.count { s -> at.any { abs(it - s.time * RATE) < 0.012 * RATE } }; println("        lead: $hit of ${want.size} written strikes heard within 12 ms"); same(true, hit > want.size * 0.8) // the attack finder loses some under echo and drive
    }
    case("easier: fewer notes, spread evenly, on the beats, and nothing new") {
        val parts = NightDrive.parts() + (sample?.let { b -> Feedpak.open(b).let { f -> f.parts.filter { it.problem == null }.map { f.load(it) } } } ?: emptyList())
        for (p in parts) { same(true, Easier.of(p, 1.0) === p); var before = Int.MAX_VALUE
            for (share in listOf(0.9, 0.7, 0.5, 0.3, 0.1)) { val e = Easier.of(p, share); same(true, e.strikes.size <= before && e.strikes.size >= p.strikes.size * share * 0.8, "$share of ${p.strikes.size}: ${e.strikes.size}"); before = e.strikes.size
                for (s in e.strikes) { val o = p.strikes.first { it.time == s.time }; for (n in s.notes) same(true, o.notes.any { it.string == n.string && it.fret == n.fret }) }
                val first = e.strikes.first(); same(false, first.notes.any { it.has(Tech.LEGATO) }, "begins with a hammer-on") } }
        println("        lead at half: " + SimPlayer(4).play(Easier.of(parts[0], 0.5)))
    }
    case("every stage is a sound glTF, within the limits, and says where the players stand") {
        for ((n, make) in Stages.ALL) { val m = Gltf.load(make()); println("        $n: ${m.triangles} triangles in its file, ${m.nodes.size} parts, ${m.clips.size} movements, drawn in ${ModelView(Blind(), m, PICTURES, 0).draws} pieces"); same(true, m.triangles in 300..60_000); same(true, ModelView(Blind(), m, PICTURES, 0).draws < 160); for (spot in listOf("character", "guitar")) same(true, m.nodes.any { it.name == spot }, "$n has no $spot"); val v = ModelView(Blind(), m, PICTURES, 0); v.clip = m.clips.firstOrNull(); v.pose(1f, Music())
            // Five metres either side of the middle belong to the neck.
            val pose = Pose(m).also { it.set(m.clips.firstOrNull(), 2f) }; for ((k, node) in m.nodes.withIndex()) if (node.mesh >= 0) for (mesh in m.meshes[node.mesh]) for (i in mesh.vertices.indices step Gltf.STRIDE) { val w = pose.worlds[k]; val at = { r: Int -> w[r] * mesh.vertices[i] + w[4 + r] * mesh.vertices[i + 1] + w[8 + r] * mesh.vertices[i + 2] + w[12 + r] }; if (abs(at(0)) < 4.9f && at(1) in 0.2f..5.5f && at(2) > -40f) throw AssertionError("$n: ${node.name} stands on the road at ${at(0)}, ${at(1)}, ${at(2)}") } }
    }
}

/** song <out.wav-folder>: writes the song that comes with the game as raw sound, one file for all stems together. */
fun songTool(a: List<String>) { val o = nightDrive; val n = o.mix.frames * 2; writeRaw(File(a[0]), Pcm(RATE, ShortArray(n) { i -> o.mix.stems.sumOf { it.data.getOrElse(i) { 0 }.toInt() }.coerceIn(-32768, 32767).toShort() })) }
