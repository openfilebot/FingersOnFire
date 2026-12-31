package fingersonfire.scene

import fingersonfire.chart.list
import fingersonfire.chart.num
import fingersonfire.chart.obj
import fingersonfire.chart.text
import fingersonfire.gfx.Gfx
import fingersonfire.gfx.Mat4
import fingersonfire.gfx.Shaders
import fingersonfire.model.*

/**
 * What the player has chosen for each place, as glTF. Null is the built-in one, or nobody. What cannot be
 * chosen is where and when notes travel, their colours and their numbers: gear must not change the game.
 */
class Worn(
    val stage: Gltf? = null,
    val character: Gltf? = null,
    val guitar: Gltf? = null,
    val note: Gltf? = null,
    val plate: Gltf? = null,
)

/** The same models, ready to draw. Kept from song to song. */
class Gear(private val g: Gfx, worn: Worn, private val pictures: Pictures, look: Look) {
    val shader = g.shader(Shaders.MODEL_VS, Shaders.MODEL_FS)
    private fun person(m: Gltf) = ModelView(g, m, pictures, shader).also { v ->
        v.clip = m.clips.let { c -> c.firstOrNull { it.name.contains("play", true) } ?: c.firstOrNull { it.name.contains("idle", true) } ?: c.firstOrNull() }
    }
    val stage = ModelView(g, worn.stage ?: BUILT_IN, pictures, shader).also { it.clip = it.model.clips.firstOrNull() }
    val character = worn.character?.let(::person)
    val guitar = worn.guitar?.let(::person)
    val note = worn.note?.shape()
    val plate = worn.plate?.shape()

    // Pose updates each world matrix in place. Keep those references, not snapshots,
    // and resolve names and music channels only when the stage is equipped.
    internal class Pool(val world: FloatArray, val signal: Music.Signal)
    internal val pools = stage.spots("pool").map { (world, tag) -> Pool(world, Music.signal(tag)) }.toTypedArray()
    private class Attachment(val world: FloatArray, val view: ModelView)
    private fun attach(name: String, view: ModelView?): Attachment? {
        if (view == null) return null
        return Attachment(stage.spot(name) ?: return null, view)
    }
    private val attachments = listOfNotNull(attach("character", character), attach("guitar", guitar)).toTypedArray()

    internal fun drawAttachments(vp: FloatArray, seconds: Float, music: Music) {
        for (item in attachments) {
            item.view.pose(seconds, music)
            item.view.draw(vp, Mat4.times(Highway.FACING, item.world), music)
        }
    }

    /** A stage may bring its own colours for the sky and the lights. Strings keep theirs. */
    val look: Look = this.stage.model.notes["look"].obj().let { c ->
        fun of(key: String, other: FloatArray) = c[key].list().takeIf { it.size == 3 }?.let { v -> FloatArray(3) { v[it].num().toFloat().coerceIn(0f, 1f) } } ?: other
        if (c.isEmpty()) look else Look(look.name, of("a", look.a), of("b", look.b), of("c", look.c), look.strings, Look.SKIES.indexOf(c["sky"].text()).coerceAtLeast(0))
    }

    companion object { val BUILT_IN: Gltf by lazy { Gltf.load(StormArena.make()) } }
}
