package fingersonfire.ui

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import fingersonfire.gfx.*

class Box(val x: Float, val y: Float, val w: Float, val h: Float) {
    val right get() = x + w
    val bottom get() = y + h
    operator fun contains(p: Pair<Float, Float>) = p.first >= x && p.first < right && p.second >= y && p.second < bottom
    fun inset(d: Float) = Box(x + d, y + d, max(0f, w - 2 * d), max(0f, h - 2 * d))
    fun top(high: Float) = Box(x, y, w, high)
    fun below(d: Float) = Box(x, y + d, w, max(0f, h - d))
    fun left(wide: Float) = Box(x, y, wide, h)
    fun after(d: Float) = Box(x + d, y, max(0f, w - d), h)
}

/** Paints a line of ordinary text, in any language, as a grey picture. Android and the preview tool each have their own. */
interface Writer {
    fun width(text: String, size: Float, bold: Boolean): Float
    /** One byte a pixel. The baseline is [ascent] of the size below the top. */
    fun paint(text: String, size: Float, bold: Boolean): Drawn
    class Drawn(val width: Int, val height: Int, val grey: ByteArray)
}

enum class Role { BUTTON, SWITCH, SLIDER, TEXT, HEADING, ITEM, PICTURE }

/** What a screen reader is told of one thing on the screen, and how it may act on it. */
class Seen(val id: String, val role: Role, val says: String, val state: String, val box: Box, val usable: Boolean)

enum class Go { UP, DOWN, LEFT, RIGHT, PRESS, BACK }

/**
 * The game's interface: each screen is drawn afresh every frame by calls such as [button], which also say
 * whether it was pressed. Whatever is drawn can be reached by mouse, finger and keys alike, and is told to
 * screen readers, because one call does it all.
 *
 * Sizes are in points: [unit] pixels each, by the window and the player's text size.
 */
class Ui(private val g: Gfx, private val writer: Writer) {
    private val quad = g.mesh(intArrayOf(2), Shapes.QUAD, Shapes.QUAD_INDICES)
    private val panels = g.shader(Shaders.PANEL_VS, Shaders.PANEL_FS)
    private val letters = g.shader(Shaders.TEXT_VS, Shaders.TEXT_FS)
    private val pictures = g.shader(PICTURE_VS, PICTURE_FS)
    val display = StrokeFont()
    private val displayPic = g.texture(StrokeFont.SIZE, StrokeFont.SIZE, display.pixels, single = true)

    private sealed interface Draw
    private class Panels(val from: Int, var to: Int) : Draw
    private class Letters(val from: Int, var to: Int) : Draw
    private class Pic(val texture: Int, val box: Box, val colour: FloatArray, val alpha: Float, val corner: Float, val grey: Boolean, val clip: Box?, val turned: Boolean = false, val shape: Float = 0f) : Draw

    private val panelBatch = Batch(intArrayOf(4, 4, 4, 4), 3000)
    private val letterBatch = Batch(intArrayOf(4, 4, 4, 4), 5000)
    private val one = Batch(intArrayOf(4, 4, 4, 4), 1)
    private val order = ArrayList<Draw>()

    private class Line(val texture: Int, val width: Int, val height: Int) { var used = 0L }
    private val lines = HashMap<String, Line>()
    private var frame = 0L
    private var pixels: FloatArray? = null

    var width = 0f
        private set
    var height = 0f
        private set
    var unit = 1f
        private set

    /** A picture that lies behind the menus, or 0. */
    var scenery = 0

    // ---- what the player does
    private var px = -1f
    private var py = -1f
    private var pointing = false
    private var down = false
    private var pressed = false
    private var released = false
    private var startX = 0f
    private var startY = 0f
    private var moved = false
    private var wheel = 0f
    private var grabbed: String? = null
    private val keys = ArrayList<Go>()
    private var ask: String? = null

    /** What the keys act on. Shown with a ring once keys are used. */
    var focus: String? = null
    private var ringed = false
    private val things = ArrayList<Seen>()
    private val scrolls = HashMap<String, Float>()
    private var clip: Box? = null

    fun point(x: Float, y: Float) { px = x; py = y; pointing = true; if (down && (abs(x - startX) > 8 * unit || abs(y - startY) > 8 * unit)) moved = true }
    fun press(x: Float, y: Float) { point(x, y); down = true; pressed = true; moved = false; startX = x; startY = y; ringed = false }
    fun release(x: Float, y: Float) { point(x, y); down = false; released = true }
    fun leave() { pointing = false }
    fun scroll(by: Float) { wheel += by }
    fun key(k: Go) { keys += k; ringed = true }

    /** A screen reader pressing something. */
    fun use(id: String) { ask = id }

    /** Everything on the last picture, for screen readers. */
    val seen: List<Seen> get() = lastSeen
    private var lastSeen: List<Seen> = emptyList()

    /** True once after [Go.BACK]. */
    val back get() = Go.BACK in keys

    fun begin(width: Int, height: Int, textSize: Float = 1f) {
        if (this.width != width.toFloat() || this.height != height.toFloat()) pixels = null
        this.width = width.toFloat()
        this.height = height.toFloat()
        unit = min(height / 900f, width / 1100f).coerceAtLeast(0.6f) * textSize
        frame++
        things.clear(); order.clear(); panelBatch.clear(); letterBatch.clear()
        clip = null
    }

    /** Draws what cannot be scrolled: it needs [wide] by [high] points, and is drawn smaller where the player's text size leaves less. */
    fun <T> within(wide: Float, high: Float, body: () -> T): T {
        val was = unit
        unit = min(unit, min(width / wide, height / high))
        try { return body() } finally { unit = was }
    }

    fun end() {
        move()
        val m = pixels ?: Mat4.pixels(width, height).also { pixels = it }
        g.state(Blend.ALPHA)
        for (d in order) when (d) {
            is Panels -> { g.use(panels); g.matrix("uVP", m); part(panelBatch, d.from, d.to) }
            is Letters -> { g.use(letters); g.matrix("uVP", m); g.texture("uFont", 0, displayPic); g.set("uShade", 0f); part(letterBatch, d.from, d.to) }
            is Pic -> {
                g.use(pictures); g.matrix("uVP", m); g.texture("uPic", 0, d.texture); g.set("uGrey", if (d.grey) 1f else 0f)
                val c = d.clip; g.set("uClip", c?.x ?: 0f, c?.y ?: 0f, c?.right ?: width, c?.bottom ?: height); g.set("uHeight", height)
                one.clear(); one.next(); one.put(d.box.x, d.box.y, d.box.w, d.box.h).put(d.colour[0], d.colour[1], d.colour[2], d.alpha).put(d.corner, if (d.turned) 1f else 0f, 0f, 0f)
                // What does not fit the box's shape is cut off evenly on both sides, never squeezed.
                val wide = if (d.shape > 0) d.box.w / d.box.h / d.shape else 1f
                one.put(0f, 0f, min(1f, wide) - 1, min(1f, 1 / wide) - 1)
                one.draw(g, quad)
            }
        }
        lastSeen = things.toList()
        // Lines of text not shown for a while give their memory back.
        if (frame % 120 == 0L) lines.entries.removeAll { (_, l) -> (frame - l.used > 240).also { if (it) g.free(l.texture) } }
        pressed = false; released = false; wheel = 0f; keys.clear(); ask = null
        if (!down) grabbed = null
    }

    private val slice = Batch(intArrayOf(4, 4, 4, 4), 3000)
    private fun part(b: Batch, from: Int, to: Int) {
        slice.clear()
        for (k in from until min(to, from + 3000)) { slice.next(); val o = k * 16; for (r in 0..3) slice.put(b.data[o + r * 4], b.data[o + r * 4 + 1], b.data[o + r * 4 + 2], b.data[o + r * 4 + 3]) }
        slice.draw(g, quad)
    }

    /** Moves the focus to the nearest thing in the direction asked for. */
    private fun move() {
        for (k in keys) {
            if (k == Go.PRESS || k == Go.BACK) continue
            val able = things.filter { it.usable }
            val at = able.firstOrNull { it.id == focus }
            if (at == null) { focus = able.firstOrNull()?.id; continue }
            if (at.role == Role.SLIDER && (k == Go.LEFT || k == Go.RIGHT)) continue
            fun cx(b: Box) = b.x + b.w / 2
            fun cy(b: Box) = b.y + b.h / 2
            val best = able.filter { it !== at }.mapNotNull { o ->
                val dx = cx(o.box) - cx(at.box); val dy = cy(o.box) - cy(at.box)
                val (along, across) = when (k) { Go.UP -> -dy to abs(dx); Go.DOWN -> dy to abs(dx); Go.LEFT -> -dx to abs(dy); else -> dx to abs(dy) }
                // Overlapping rows and columns count as straight ahead.
                val beside = if (k == Go.UP || k == Go.DOWN) max(0f, max(o.box.x - at.box.right, at.box.x - o.box.right)) else max(0f, max(o.box.y - at.box.bottom, at.box.y - o.box.bottom))
                if (along <= 2) null else o to along + beside * 3 + across * 0.15f
            }.minByOrNull { it.second }?.first
            if (best != null) focus = best.id
        }
    }

    // ---- drawing
    fun panel(b: Box, top: FloatArray, alpha: Float, bottom: FloatArray = top, bottomAlpha: Float = alpha, corner: Float = 10f, edge: Float = 0f) {
        val c = cut(b) ?: return
        val last = order.lastOrNull()
        if (last is Panels && last.to == panelBatch.count) last.to++ else order += Panels(panelBatch.count, panelBatch.count + 1)
        if (panelBatch.next()) panelBatch.put(c.x, c.y, c.w, c.h).put(top[0], top[1], top[2], alpha).put(bottom[0], bottom[1], bottom[2], bottomAlpha).put(corner * unit, if (edge > 0) 1.2f * unit else 0f, edge, 0f)
    }

    private fun cut(b: Box): Box? { val c = clip ?: return b; val x = max(b.x, c.x); val y = max(b.y, c.y); val r = min(b.right, c.right); val e = min(b.bottom, c.bottom); return if (r <= x || e <= y) null else Box(x, y, r - x, e - y) }

    /** Text in the display letters; what they lack is written in the ordinary ones. Returns its width. */
    fun title(s: String, x: Float, y: Float, size: Float, colour: FloatArray = Colours.WHITE, alpha: Float = 1f, align: Float = 0f, slant: Float = 0.1f): Float {
        val px = size * unit
        if (!display.has(s)) return text(s, x, y - px * 0.18f, size * 1.15f, colour, alpha, align, bold = true)
        val w = display.width(s, px, 0.02f)
        if (clip.let { it != null && (y < it.y - px || y > it.bottom) }) return w
        var at = x - w * align
        val last = order.lastOrNull()
        val from = letterBatch.count
        for (c in s) { val q = display[c]; if (c != ' ' && letterBatch.next()) letterBatch.put(at, y, px, 0f).put(colour[0], colour[1], colour[2], alpha).put(q.u0, q.v0, q.u1, q.v1).put(slant, 0f, 0f, 0f); at += (q.advance + 0.02f) * px }
        if (last is Letters && last.to == from) last.to = letterBatch.count else order += Letters(from, letterBatch.count)
        return w
    }

    /** Ordinary text. Longer than [most] pixels, it ends in an ellipsis. Returns its width. */
    fun text(s: String, x: Float, y: Float, size: Float = 16f, colour: FloatArray = Colours.PALE, alpha: Float = 1f, align: Float = 0f, bold: Boolean = false, most: Float = Float.MAX_VALUE): Float {
        if (s.isEmpty()) return 0f
        var t = s
        val px = size * unit
        if (writer.width(t, px, bold) > most) { while (t.length > 1 && writer.width("$t…", px, bold) > most) t = t.dropLast(1).trimEnd(); t = "$t…" }
        val key = "$bold ${px.toInt()} $t"
        val l = lines.getOrPut(key) { writer.paint(t, px, bold).let { d -> Line(g.texture(d.width, d.height, d.grey, single = true), d.width, d.height) } }
        l.used = frame
        val b = Box((x - l.width * align).let { kotlin.math.round(it) }, kotlin.math.round(y), l.width.toFloat(), l.height.toFloat())
        if (cut(b) != null) order += Pic(l.texture, b, colour, alpha, 0f, true, clip)
        return l.width.toFloat()
    }

    fun width(s: String, size: Float, bold: Boolean = false) = writer.width(s, size * unit, bold)

    /** Text over several lines. Returns its height. */
    fun words(s: String, x: Float, y: Float, wide: Float, size: Float = 16f, colour: FloatArray = Colours.PALE, alpha: Float = 1f): Float {
        val px = size * unit
        val step = px * 1.45f
        var at = y
        for (part in s.split('\n')) {
            var line = ""
            for (w in part.split(' ')) { val t = if (line.isEmpty()) w else "$line $w"; if (line.isNotEmpty() && writer.width(t, px, false) > wide) { text(line, x, at, size, colour, alpha); at += step; line = w } else line = t }
            text(line, x, at, size, colour, alpha, most = wide)
            at += step
        }
        return at - y
    }

    /** How high [words] would be, for making room first. */
    fun tall(s: String, wide: Float, size: Float = 16f): Float {
        val px = size * unit
        var lines = 0
        for (part in s.split('\n')) { var line = ""; lines++; for (w in part.split(' ')) { val t = if (line.isEmpty()) w else "$line $w"; if (line.isNotEmpty() && writer.width(t, px, false) > wide) { lines++; line = w } else line = t } }
        return lines * px * 1.45f
    }

    /** [drawn] is for what the game itself has drawn, which lies the other way up; [shape] is its width over its height. */
    fun picture(texture: Int, b: Box, corner: Float = 8f, alpha: Float = 1f, drawn: Boolean = false, shape: Float = 0f) { if (cut(b) != null) order += Pic(texture, b, Colours.WHITE, alpha, corner * unit, false, clip, drawn, shape) }

    // ---- things to use
    /** Whether the thing [id] at [b] was pressed. Every control is built on this. */
    fun hit(id: String, b: Box, role: Role, says: String, state: String = "", usable: Boolean = true): Boolean {
        val visible = cut(b)
        // Also what is scrolled out of sight: keys and screen readers go there, and it is brought into view.
        things += Seen(id, role, says, state, b, usable)
        if (!usable) return false
        if (ask == id) return true
        if (focus == id && Go.PRESS in keys) return true
        if (visible == null) return false
        if (pressed && (px to py) in visible) grabbed = id
        return released && grabbed == id && !moved && (px to py) in visible
    }

    /** A drag along [b]: where it began and where it is, from 0 to 1, and whether it was let go. */
    class Drag(val from: Float, val to: Float, val done: Boolean) { val far get() = abs(to - from) }

    fun drag(id: String, b: Box, says: String, state: String): Drag? {
        hit(id, b, Role.SLIDER, says, state)
        ring(id, b)
        return if (grabbed == id && (down || released)) Drag(((startX - b.x) / b.w).coerceIn(0f, 1f), ((px - b.x) / b.w).coerceIn(0f, 1f), released) else null
    }

    /** -1 or 1 when the keys push the thing [id], which has the focus, to the left or right. */
    fun nudge(id: String): Int = if (focus != id) 0 else keys.count { it == Go.RIGHT } - keys.count { it == Go.LEFT }

    /** A press anywhere in [b] that no control took. */
    fun tapped(b: Box): Pair<Float, Float>? = if (released && grabbed == null && !moved && (px to py) in b) px to py else null

    /** How far a finger or the mouse drags in [b], in pixels down since the last frame, when no control has it. */
    fun pull(b: Box): Float = if (down && moved && grabbed == null && (startX to startY) in b) py - (lastY ?: py) else 0f

    /** The wheel's turn over [b]. */
    fun wheel(b: Box): Float = if (over(b)) wheel else 0f

    fun over(b: Box): Boolean = cut(b).let { it != null && pointing && (px to py) in it }
    fun held(id: String) = down && grabbed == id && !moved
    fun ring(id: String, b: Box, corner: Float = 10f) { if (ringed && focus == id) panel(Box(b.x - 3 * unit, b.y - 3 * unit, b.w + 6 * unit, b.h + 6 * unit), Colours.WHITE, 0.10f, corner = corner + 3, edge = 1.6f) }

    enum class Look { MAIN, PLAIN, QUIET }

    fun button(id: String, label: String, b: Box, look: Look = Look.PLAIN, usable: Boolean = true, size: Float = 17f, says: String = label): Boolean {
        val used = hit(id, b, Role.BUTTON, says, usable = usable)
        val lift = if (!usable) 0f else if (held(id)) 1.5f else if (over(b)) 1f else 0f
        val fade = if (usable) 1f else 0.4f
        when (look) {
            Look.MAIN -> panel(b, Colours.HOT, (0.92f + 0.08f * lift) * fade, Colours.WARM, 0.92f * fade, edge = 0.5f + 0.5f * lift)
            Look.PLAIN -> panel(b, Colours.GLASS, (0.80f + 0.12f * lift) * fade, Colours.INK, 0.80f * fade, edge = 0.30f + 0.5f * lift)
            Look.QUIET -> if (lift > 0) panel(b, Colours.GLASS, 0.5f * lift)
        }
        ring(id, b)
        text(label, b.x + b.w / 2, b.y + b.h / 2 - size * unit * 0.66f, size, Colours.WHITE, fade, 0.5f, bold = true, most = b.w - 12 * unit)
        return used
    }

    /** Returns the new state. */
    fun switch(id: String, label: String, b: Box, on: Boolean, note: String = ""): Boolean {
        val used = hit(id, b, Role.SWITCH, label, if (on) "on" else "off")
        if (over(b)) panel(b, Colours.GLASS, 0.35f)
        ring(id, b)
        val h = 24 * unit
        val s = Box(b.right - 60 * unit, b.y + (b.h - h) / 2, 46 * unit, h)
        panel(s, if (on) Colours.HOT else Colours.GLASS, 0.95f, corner = 12f, edge = 0.4f)
        panel(Box(if (on) s.right - h + 3 * unit else s.x + 3 * unit, s.y + 3 * unit, h - 6 * unit, h - 6 * unit), Colours.WHITE, 1f, corner = 9f)
        val y = b.y + b.h / 2 - (if (note.isEmpty()) 11 else 20) * unit
        text(label, b.x + 14 * unit, y, 17f, Colours.WHITE, most = b.w - 90 * unit)
        if (note.isNotEmpty()) text(note, b.x + 14 * unit, y + 23 * unit, 13f, Colours.DIM, most = b.w - 90 * unit)
        return if (used) !on else on
    }

    /** A value between [lo] and [hi] in steps. Returns the new one. */
    fun slider(id: String, label: String, b: Box, value: Float, lo: Float, hi: Float, step: Float, shown: String): Float {
        hit(id, b, Role.SLIDER, label, shown)
        ring(id, b)
        val track = Box(b.x + 14 * unit, b.bottom - 20 * unit, b.w - 28 * unit, 6 * unit)
        text(label, track.x, b.y + 6 * unit, 16f, Colours.WHITE, most = track.w * 0.7f)
        text(shown, track.right, b.y + 6 * unit, 16f, Colours.PALE, align = 1f, bold = true)
        var v = value
        if (down && grabbed == id) v = lo + ((px - track.x) / track.w).coerceIn(0f, 1f) * (hi - lo)
        if (focus == id) for (k in keys) if (k == Go.LEFT) v -= step else if (k == Go.RIGHT) v += step
        v = (lo + kotlin.math.round((v - lo) / step) * step).coerceIn(lo, hi)
        val at = (v - lo) / (hi - lo)
        panel(track, Colours.GLASS, 1f, corner = 3f)
        panel(track.left(max(1f, track.w * at)), Colours.WARM, 1f, Colours.HOT, 1f, corner = 3f)
        val k = 18 * unit
        panel(Box(track.x + track.w * at - k / 2, track.y + track.h / 2 - k / 2, k, k), Colours.WHITE, 1f, corner = 9f)
        return v
    }

    /** Draws [content] in [b], moved by how far it has been scrolled. [content] returns its full height. */
    fun scroll(id: String, b: Box, content: (Box) -> Float) {
        val before = clip
        var at = scrolls[id] ?: 0f
        val first = things.size
        clip = cut(b) ?: Box(b.x, b.y, 0f, 0f)
        if (over(b)) at -= wheel * 90 * unit
        if (down && moved && (startX to startY) in b && grabbed?.let { g -> things.none { it.id == g && it.role == Role.SLIDER } } != false) { at -= py - (lastY ?: py) }
        val high = content(Box(b.x, b.y - at, b.w, b.h))
        // The keys bring what they reach into view.
        if (keys.isNotEmpty() || ringed) things.drop(first).firstOrNull { it.id == focus }?.let { t -> if (t.box.y < b.y) at -= b.y - t.box.y + 12 * unit else if (t.box.bottom > b.bottom) at += t.box.bottom - b.bottom + 12 * unit }
        scrolls[id] = at.coerceIn(0f, max(0f, high - b.h))
        clip = before
        if (high > b.h + 1) { val s = b.h * b.h / high; panel(Box(b.right - 5 * unit, b.y + (b.h - s) * (at / (high - b.h)).coerceIn(0f, 1f), 3 * unit, s), Colours.PALE, 0.35f, corner = 2f) }
    }

    private var lastY: Float? = null
    /** Call last in a frame, after all scrolling areas. */
    fun settle() { lastY = if (down) py else null }

    fun heading(s: String, x: Float, y: Float, size: Float, colour: FloatArray = Colours.WHITE): Float { val w = title(s.uppercase(), x, y, size, colour); things += Seen("heading $s", Role.HEADING, s, "", Box(x, y, w, size * unit), false); return w }
    fun tell(id: String, says: String, b: Box) { things += Seen(id, Role.TEXT, says, "", b, false) }

    private companion object {
        const val PICTURE_VS = "#version 300 es\nprecision highp float;\nlayout(location=0) in vec2 p; layout(location=1) in vec4 i0; layout(location=2) in vec4 i1; layout(location=3) in vec4 i2; layout(location=4) in vec4 i3; uniform mat4 uVP; out vec2 t; out vec2 at; flat out vec2 s; out vec4 col; flat out float r; void main(){ t=.5+(vec2(p.x,mix(p.y,1.-p.y,i2.y))-.5)*(1.+i3.zw); s=i0.zw*.5; at=(p-.5)*i0.zw; col=i1; r=i2.x; gl_Position=uVP*vec4(i0.xy+p*i0.zw+i3.xy,0.,1.); }"
        const val PICTURE_FS = "#version 300 es\nprecision highp float;\nin vec2 t; in vec2 at; flat in vec2 s; in vec4 col; flat in float r; out vec4 o; uniform sampler2D uPic; uniform float uGrey,uHeight; uniform vec4 uClip; void main(){ vec2 q=vec2(gl_FragCoord.x,uHeight-gl_FragCoord.y); if(q.x<uClip.x||q.y<uClip.y||q.x>uClip.z||q.y>uClip.w) discard; vec4 c=texture(uPic,t); if(uGrey>.5){ o=vec4(col.rgb,c.r*col.a); return; } float k=min(r,min(s.x,s.y)); float d=length(max(abs(at)-s+k,0.))-k; o=vec4(c.rgb*col.rgb,c.a*col.a*(1.-smoothstep(-.7,.7,d))); }"
    }
}

object Colours {
    val WHITE = floatArrayOf(1f, 1f, 1f)
    val PALE = floatArrayOf(.80f, .84f, 1f)
    val DIM = floatArrayOf(.58f, .61f, .76f)
    val INK = floatArrayOf(.035f, .028f, .075f)
    val GLASS = floatArrayOf(.13f, .11f, .24f)
    val HOT = floatArrayOf(.95f, .22f, .55f)
    val WARM = floatArrayOf(.55f, .20f, .95f)
    val COOL = floatArrayOf(.30f, .62f, 1f)
    val GOOD = floatArrayOf(.25f, .92f, .55f)
    val GOLD = floatArrayOf(1f, .78f, .25f)
    val BAD = floatArrayOf(1f, .35f, .38f)
}
