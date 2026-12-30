package fingersonfire.game

import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import fingersonfire.chart.FormatException
import fingersonfire.fx.Recipe
import fingersonfire.gfx.Lent
import fingersonfire.gfx.Mat4
import fingersonfire.model.*
import fingersonfire.gfx.Shaders

import fingersonfire.scene.Worn
import fingersonfire.ui.GearCard
import fingersonfire.ui.Locker

/** The gear: what the account owns for each place, what is worn, and the model on show, turning. */
internal class GearRoom(private val d: Desk) {
    private var place = 0
    private val wears = arrayOfNulls<String>(Game.SLOTS.size)
    private val shader = d.g.shader(Shaders.MODEL_VS, Shaders.MODEL_FS)
    private var lent = Lent(d.g)
    private var shown: ModelView? = null
    private var showing: Any? = this
    private var target = 0
    private var wide = 0
    private var high = 0

    init { d.host.store.read("gear")?.split('\n')?.forEachIndexed { k, id -> if (k < wears.size && id.isNotEmpty()) wears[k] = id } }

    /** What an item turns into once it has been fetched and read. */
    private class Fitted(val model: Gltf?, val effects: Map<String, Recipe>?)

    private fun fetch(id: String, slot: Int): Fitted {
        if (id.startsWith(OURS)) return Fitted(Gltf.load(Stages.ALL.first { it.first == id.removePrefix(OURS) }.second()), null)
        val b = d.host.source.gear(id)
        if (slot == EFFECTS) return Fitted(null, Recipe.read(b))
        val m = Gltf.load(b)
        if (slot == NOTE || slot == PLATE) m.shape()
        return Fitted(m, null)
    }

    /** The item to hide or report, once the player has asked. */
    var asked: Item? = null
    private fun about(): Item? = wears[place]?.let { id -> d.host.source.items.firstOrNull { it.id == id } }

    /** Takes off what is hidden now. */
    fun undress() { for (k in wears.indices) wears[k]?.let { id -> d.host.source.items.firstOrNull { it.id == id }?.let { if (d.hides(it.id, it.owner)) wear(k, null, null) } } }

    /** Puts on what was worn last time, as far as the account still has it. */
    fun dress() {
        for (k in wears.indices) {
            val id = wears[k] ?: continue
            if (id.startsWith(OURS)) { if (Stages.ALL.any { it.first == id.removePrefix(OURS) }) d.away(null, { fetch(id, k) }) { if (wears[k] == id) put(k, it) }; continue }
            val item = d.host.source.items.firstOrNull { it.id == id }
            if (item == null || item.why != null) { if (item != null) d.note = "${item.name}: ${item.why}."; if (model(k) != null || k == EFFECTS) put(k, null); continue }
            d.away(null, { fetch(id, k) }) { if (wears[k] == id) put(k, it) }
        }
    }

    private fun model(k: Int) = d.worn.let { listOf(it.stage, it.character, it.guitar, it.note, it.plate, null)[k] }

    private fun put(k: Int, f: Fitted?) {
        val m = f?.model
        val w = d.worn
        when (k) {
            0 -> d.worn = Worn(m, w.character, w.guitar, w.note, w.plate)
            1 -> d.worn = Worn(w.stage, m, w.guitar, w.note, w.plate)
            2 -> d.worn = Worn(w.stage, w.character, m, w.note, w.plate)
            NOTE -> d.worn = Worn(w.stage, w.character, w.guitar, m, w.plate)
            PLATE -> d.worn = Worn(w.stage, w.character, w.guitar, w.note, m)
            else -> d.effects = f?.effects
        }
    }

    private fun wear(k: Int, id: String?, f: Fitted?) {
        put(k, f)
        wears[k] = id
        d.host.store.write("gear", wears.joinToString("\n") { it.orEmpty() })
    }

    /** Makes the model on show, and the picture it is drawn into. Before anything is drawn. */
    fun make() {
        val w = max(320, (d.width * 0.46f).toInt())
        val h = max(320, (d.height * 0.80f).toInt())
        if (w != wide || h != high) { if (target > 0) d.g.free(target); target = d.g.target(w, h, depth = true); wide = w; high = h }
        // A stage is shown as it is seen from the neck, which is what lies behind every menu already.
        if (place == 0) return
        val m = model(place)
        if (showing !== (m ?: place)) {
            showing = m ?: place
            lent.close()
            lent = Lent(d.g)
            shown = try { m?.let { ModelView(lent, it, d.host.pictures, shader) } } catch (e: FormatException) { d.note = e.message; null }
            shown?.let { v -> v.clip = v.model.clips.firstOrNull { it.name.contains("idle", true) } ?: v.model.clips.firstOrNull() }
        }
    }

    /** Draws it. Before the frame begins. */
    fun draw() {
        if (place == 0) return
        val w = wide
        val h = high
        d.g.begin(target, w, h, floatArrayOf(0.05f, 0.02f, 0.10f, 1f))
        val v = shown ?: return
        val music = Music().also { it.beat = (0.5 + 0.5 * sin(d.seconds * 4)).toFloat(); it.heat = 0.6f; it.levels.fill(0.6f) }
        v.pose((d.seconds % 1000).toFloat(), music)
        val b = v.reach()
        val far = max(0.01f, b[3]) * 3.3f
        val a = d.seconds * 0.5 % (2 * Math.PI)
        val eye = floatArrayOf(b[0] + (sin(a) * far).toFloat(), b[1] + far * 0.28f, b[2] + (cos(a) * far).toFloat())
        d.g.use(shader)
        d.g.set("uEye", eye[0], eye[1], eye[2])
        d.g.set("uA", .55f, .06f, .42f)
        d.g.set("uB", .10f, .22f, 1f)
        d.g.set("uC", 1f, .10f, .46f)
        d.g.set("uBeat", music.beat)
        d.g.set("uFar", far * 9)
        v.draw(Mat4.times(Mat4.perspective(38f, w.toFloat() / h, far * 0.02f, far * 12), Mat4.look(eye[0], eye[1], eye[2], b[0], b[1], b[2])), Mat4.identity(), music)
    }

    /** True when it is over. */
    fun frame(): Boolean {
        val mine = d.host.source.items.filter { (it.slot == place || it.slot == Shelf.ANY && place != EFFECTS) && !d.hides(it.id, it.owner) }
        val usual = if (place == 0) Stages.ALL[0].first else if (place == 1) "Nobody" else if (place == 2) "None" else "Built in"
        val ours = if (place == 0) Stages.ALL.drop(1).map { (n, _) -> GearCard(OURS + n, n, "FingersOnFire", null, wears[0] == OURS + n) } else emptyList()
        val cards = listOf(GearCard("", usual, "FingersOnFire", null, wears[place] == null)) + ours + mine.map { GearCard(it.id, it.name, it.by, it.why, wears[place] == it.id) }
        val hint = if (mine.isEmpty()) "What your account owns for this place appears here. ${if (place == EFFECTS) "An effect pack is a small text file." else "Any glTF 2.0 model can be one."}" else null
        when (val w = Locker().draw(d.ui, Game.SLOTS, place, cards, if (place == EFFECTS) 0 else if (place == 0) d.ui.scenery else target, d.note ?: hint, about() != null)) {
            Locker.Wish.About -> asked = about()
            Locker.Wish.Back -> { d.note = null; return true }
            is Locker.Wish.Place -> { place = w.k; d.note = null }
            is Locker.Wish.Wear -> if (w.id.isEmpty()) wear(place, null, null) else { val k = place; d.away("Trying it on", { fetch(w.id, k) }) { wear(k, w.id, it) } }
            null -> {}
        }
        return false
    }

    private companion object { const val NOTE = 3; const val PLATE = 4; const val EFFECTS = 5
        /** Marks what comes with the game among what is owned. */
        const val OURS = "fingersonfire:"
    }
}
