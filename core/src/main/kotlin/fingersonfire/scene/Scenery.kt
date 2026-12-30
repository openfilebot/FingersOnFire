package fingersonfire.scene

import kotlin.math.sin
import fingersonfire.gfx.*
import fingersonfire.model.Music

/** The player's stage without the road, for behind the menus: slow, quiet, and at half size, for it lies under text. */
class Scenery(private val g: Gfx) {
    private val sky = g.shader(Shaders.FULL_VS, Shaders.SKY_FS)
    private val quad = g.mesh(intArrayOf(2), Shapes.QUAD, Shapes.QUAD_INDICES)
    private val music = Music()
    private var target = 0
    private var width = 0
    private var height = 0

    /** Makes room for a picture of this size. Before anything is drawn. */
    fun size(width: Int, height: Int) {
        if (width != this.width || height != this.height) { if (target > 0) g.free(target); target = g.target(width, height, depth = true); this.width = width; this.height = height }
    }

    /** Draws it into a picture of its own. Returns that picture. */
    fun draw(gear: Gear, time: Double, still: Boolean): Int {
        val t = if (still) 0.0 else time
        // It breathes; it does not beat. Nothing here may pull the eye from what is being read.
        val breath = (0.35 + 0.25 * sin(t * 0.9)).toFloat()
        music.beat = breath
        music.heat = 0.35f
        for (k in 0 until 5) music.levels[k] = (0.32 + 0.26 * sin(t * (0.7 + 0.13 * k) + k * 1.7)).toFloat()
        val look = gear.look
        val eye = floatArrayOf((sin(t * 0.11) * 1.6).toFloat(), 5.4f, -11.5f)
        fun common() {
            g.set("uTime", (t % 1000).toFloat())
            g.set("uBeat", breath * 0.6f)
            g.set("uHeat", 0.2f)
            g.set("uFar", FAR)
            g.set("uEye", eye[0], eye[1], eye[2])
            g.set("uA", look.a[0], look.a[1], look.a[2])
            g.set("uB", look.b[0], look.b[1], look.b[2])
            g.set("uC", look.c[0], look.c[1], look.c[2])
        }
        g.begin(target, width, height, floatArrayOf(0f, 0f, 0f, 1f))
        g.state(Blend.NONE)
        g.use(sky)
        common()
        g.set("uAspect", width.toFloat() / height)
        g.set("uHorizon", Highway.HORIZON)
        g.set("uSky", look.sky.toFloat())
        g.draw(quad)
        val seen = Mat4.times(Mat4.perspective(50f, width.toFloat() / height, 0.3f, 90f), Mat4.look(eye[0], eye[1], eye[2], (sin(t * 0.07) * 1.2).toFloat(), 0.35f, 8f))
        val stage = gear.stage
        stage.pose((t % 100_000).toFloat(), music)
        g.use(gear.shader)
        common()
        stage.draw(seen, Highway.FACING, music)
        for ((name, one) in listOf("character" to gear.character, "guitar" to gear.guitar)) { val at = stage.spot(name) ?: continue; if (one != null) { one.pose((t % 100_000).toFloat(), music); one.draw(seen, Mat4.times(Highway.FACING, at), music) } }
        return target
    }

    private companion object { const val FAR = 62f }
}
