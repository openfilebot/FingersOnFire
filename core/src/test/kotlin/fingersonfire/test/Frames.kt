package fingersonfire.test

import java.io.File
import fingersonfire.chart.*
import fingersonfire.rules.Grade
import fingersonfire.model.*
import fingersonfire.scene.*

val PICTURES = Pictures { b -> javax.imageio.ImageIO.read(b.inputStream())?.let { i -> Picture(i.width, i.height, ByteArray(i.width * i.height * 4) { k -> val p = i.getRGB(k / 4 % i.width, k / 4 / i.width); (p ushr intArrayOf(16, 8, 0, 24)[k % 4]).toByte() }) } }

/** frame <part> <seconds> <width> <height> <page.html> [look] [good|mixed|none] [character.glb] [guitar.glb] [stage.glb] [note.glb] [plate.glb]: one frame of the sample song as a web page. */
fun frameTool(a: List<String>) {
    val song = Feedpak.open(SampleSong.bytes); val part = song.load(song.parts.first { it.id == a[0] }); val now = a[1].toDouble(); val w = a[2].toInt(); val h = a[3].toInt()
    val look = Look.STORM; val own = when (a.getOrNull(5)) { "forge" -> Gltf.load(Stages.forge()); "orbit" -> Gltf.load(Stages.orbit()); else -> null }
    val show = Show(part.strikes.size); val how = a.getOrNull(6) ?: "good"
    if (how != "none") part.strikes.forEachIndexed { k, s -> if (s.time <= now) { show.grades[k] = if (how == "mixed" && k % 6 in 3..4) Grade.MISSED else if (k % 4 == 1) Grade.GREAT else Grade.BLAZING; show.at[k] = s.time; if (show.grades[k]!!.points > 0) { show.streak++; show.score += 100L * show.times } else show.streak = 0 } }
    show.caption = part.info.name
    if (how == "drive") { show.driving = true; show.driveAt = now - 0.25; show.streak = 120 }
    if (how == "end") { show.ending = "record"; show.endAt = now - 1.7; show.streak = 137 }
    fun model(k: Int) = a.getOrNull(k)?.takeIf { it != "-" }?.let { Gltf.load(File(it).readBytes()) }
    val g = Recorder(w, h); Screen(g, part, w, h, Gear(g, Worn(model(9) ?: own, model(7), model(8), model(10), model(11)), PICTURES, look)).draw(now, now, show); g.save(File(a[4]))
}

/** effect <name> <age in seconds> <page.html>: one effect on four strings of the neck, close to the strike line. */
fun effectTool(a: List<String>) {
    val notes = listOf(1, 4); val now = 4.0; val age = a[1].toDouble()
    val part = Part(PartInfo("t", "Test", false, List(6) { 0 }, 0, "", null), 8.0, listOf(Strike(now - age, notes.map { Note(it, 5 + it) })), listOf(Hand(0.0, 8.0, 5, 4)), emptyList(), List(9) { Beat(it.toDouble(), if (it % 4 == 0) it / 4 else -1) }, emptyList(), emptyList(), emptyList())
    val show = Show(1); show.grades[0] = Grade.BLAZING; show.at[0] = now - age; val g = Recorder(960, 540)
    Screen(g, part, 960, 540, Gear(g, Worn(), PICTURES, Look.STORM)).also { it.only = a[0] }.draw(now, now, show); g.save(File(a[2]))
}
