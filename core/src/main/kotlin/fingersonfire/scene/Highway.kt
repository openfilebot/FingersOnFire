package fingersonfire.scene

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import fingersonfire.chart.Beat
import fingersonfire.chart.Feedpak
import fingersonfire.chart.Lanes
import fingersonfire.chart.Note
import fingersonfire.chart.Part
import fingersonfire.chart.Section
import fingersonfire.chart.Strike
import fingersonfire.chart.Tech
import fingersonfire.chart.Timeline
import fingersonfire.chart.ToneChange
import fingersonfire.fx.*
import fingersonfire.game.FrameProfile
import fingersonfire.gfx.*
import fingersonfire.model.*
import fingersonfire.rules.Grade

/** Like binarySearchBy, including its midpoint choice on ties, without boxing each timestamp. */
internal inline fun <T> List<T>.searchTime(time: Double, at: (T) -> Double): Int {
    var low = 0
    var high = size - 1
    while (low <= high) {
        val mid = (low + high) ushr 1
        val order = at(this[mid]).compareTo(time)
        when {
            order < 0 -> low = mid + 1
            order > 0 -> high = mid - 1
            else -> return mid
        }
    }
    return -low - 1
}

/** What the highway shows beside the chart: how strikes went, and how the player is doing. */
class Show(strikes: Int) {
    val grades = ChartGrades(strikes)
    /** Song time at which each strike was settled. */
    val at = JudgementTimes(strikes)
    var streak = 0
    var score = 0L
    var speed = 1.0
    var loop: Pair<Double, Double>? = null
    var caption = ""

    /** For each strike, how early or late the last passes were, in ms, oldest first. */
    val landed = arrayOfNulls<List<Float>>(strikes)

    /** For each strike, how many times running it was hit. With [fading] on, known notes disappear. */
    val known = IntArray(strikes)
    var fading = false
    fun seen(k: Int) = if (!fading) 1f else when (known[k]) { 0, 1 -> 1f; 2 -> 0.55f; 3 -> 0.22f; else -> 0f }

    /** Exploring: nothing is counted, and what counts is not shown. */
    var quiet = false

    /** The strike pointed at while exploring, or -1. */
    var chosen = -1

    /** From 0 to 1: how full overdrive is. */
    var charge = 0f

    /** Practising: the score means nothing then, and is left out. */
    var practising = false

    /** Overdrive: when it began, and whether it is still on. */
    var driveAt = -100.0
    var driving = false
    var driveEnd = -100.0

    /** How it ended: "", "done", "clean", "perfect" or "record", and when. */
    var ending = ""
    var endAt = -100.0

    /** 0 to 1: how hot the streak runs. */
    val heat get() = min(1f, streak / 60f)
    var times = 1

    /** An arcade run, or null. */
    var run: Run? = null
}

/** What the picture shows of an arcade run. */
class Run(val level: String) {
    /** From 0 to 1, or below 0 when nothing can fail. */
    var energy = 0.6f
    var low = false
    /** The result lies over the picture and says it all. */
    var over = false
    /** Whole stars so far and how much of the next. */
    var stars = 0f
    var rival = ""
    var rivalPoints = 0L
    /** Words over the road: what, of which kind, whether large, and for how long they have been there, in seconds. */
    var call = ""
    var kind = 0
    var big = false
    var age = 9f
}

/**
 * The neck as a road towards the player, with the stage around it and the effects over it. How the neck lies is
 * for [FretRoad] and [LaneRoad] to say; what they share is here.
 */
abstract class Highway(protected val g: Gfx, var part: Part, protected val width: Int, protected val height: Int, protected val gear: Gear, strings: Array<FloatArray>) {
    /** Where a note is struck, along the road, and how far the road reaches to either side. */
    protected abstract val line: Float
    protected abstract val half: Float
    /** Half the road's width on the picture at the horizon and at its foot, in heights: over it effects are held back. */
    protected abstract val edges: Pair<Float, Float>
    /** How much larger effects are drawn than their recipes say. */
    protected abstract val reach: Float

    /** Where a note lies across the road, and how high above it. */
    protected abstract fun px(n: Note): Float
    protected abstract fun py(n: Note): Float

    /** Puts everything on the road for this moment. */
    protected abstract fun fill(now: Double, show: Show)
    /** Tells the flash limiter of the road's own lights. */
    protected open fun glare() {}
    /** Draws the road and all that is on it, over the stage. */
    protected abstract fun road(world: Int, now: Double, time: Double, beat: Float, show: Show)

    /** The string at a place on the picture where a finger can strike it, or -1. */
    abstract fun ring(px: Float, py: Float): Int

    /** The colours in use: the stage's own when it brings some. */
    val look = gear.look.let { Look(it.name, it.a, it.b, it.c, strings, it.sky) }
    private val momentPaint = Paint(look.c, look.a, look.b, look.c)
    private val stringPaints = arrayOfNulls<Paint>(look.strings.size)

    protected val font = StrokeFont()
    protected val fontPic = g.texture(StrokeFont.SIZE, StrokeFont.SIZE, font.pixels, single = true)
    protected val quad = g.mesh(intArrayOf(2), Shapes.QUAD, Shapes.QUAD_INDICES)
    protected val strip = SEGMENTS.let { n ->
        g.mesh(intArrayOf(2), FloatArray((n + 1) * 4) { i -> if (i % 2 == 1) (i / 4) / n.toFloat() else if (i % 4 == 0) -1f else 1f },
            IntArray(n * 6) { i -> i / 6 * 2 + intArrayOf(0, 1, 3, 0, 3, 2)[i % 6] })
    }
    protected val sky = g.shader(Shaders.FULL_VS, Shaders.SKY_FS)
    protected val floor = g.shader(Shaders.NECK_VS, Shaders.FLOOR_FS)
    protected val strings = g.shader(Shaders.STRING_VS, Shaders.STRING_FS)
    protected val trails = g.shader(Shaders.TRAIL_VS, Shaders.TRAIL_FS)
    protected val gems = g.shader(Shaders.GEM_VS, Shaders.GEM_FS)
    protected val signs = g.shader(Shaders.SIGN_VS, Shaders.TEXT_FS)
    protected val lights = g.shader(Shaders.LIGHT_VS, Shaders.LIGHT_FS)
    protected val cover = g.shader(Shaders.FULL_VS, Shaders.EFFECTS_FS)
    protected val sprayPic = g.target(max(1, width / 2), max(1, height / 2), depth = false)

    protected fun shape(s: Shape3) = g.mesh(Shapes.LAYOUT, s.vertices, s.indices)
    /** A shape for each way of playing, so that nothing is told by colour alone. */
    protected val picked = shape(gear.note ?: Shapes.raise(Shapes.pad(0.45f, 1f), 1f, 0.16f))
    protected val diamond = shape(Shapes.raise(Shapes.ring(4), 1f, 0.16f))
    protected val upward = shape(Shapes.raise(floatArrayOf(1f, -.8f, 0f, 1f, -1f, -.8f), 1f, 0.18f))
    protected val downward = shape(Shapes.raise(floatArrayOf(1f, .8f, -1f, .8f, 0f, -1f), 1f, 0.18f))
    protected val hexagon = shape(Shapes.raise(Shapes.ring(6, 0f), 1f, 0.18f))
    protected val block = shape(Shapes.raise(Shapes.pad(0.08f, 1f), 1f, 0.10f))
    protected val plate = gear.plate?.let(::shape)
    protected val meshes = intArrayOf(picked, diamond, upward, downward, hexagon, block, plate ?: block)
    protected val batches = Array(meshes.size) { Batch(intArrayOf(4, 4, 4), 400) }

    protected val stringBatch = Batch(intArrayOf(4, 4), 6)
    protected val trailBatch = Batch(intArrayOf(4, 4, 4, 4), 200)
    protected val signBatch = Batch(intArrayOf(4, 4, 4, 4), 1500)
    protected val under = Batch(intArrayOf(4, 4, 4, 4), 1500)
    protected val over = Batch(intArrayOf(4, 4, 4, 4), 1500)
    protected val sprays = Batch(intArrayOf(4, 4, 4, 4), 4000)
    private val roadBatches = arrayOf(stringBatch, trailBatch, signBatch, under, over, sprays)
    internal val guard by lazy { FlashMap().also { m ->
        // The same shape as in the shader that lays the effects over the picture.
        fun smooth(a: Float, b: Float, x: Float) = ((x - a) / (b - a)).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
        m.ceilings { x, y -> val down = (HORIZON - y) / HORIZON; val half = edges.first + (edges.second - edges.first) * down.coerceIn(0f, 1f); val neck = (1 - smooth(half * 0.92f, half * 1.12f, abs(x - 0.5f) * width / height)) * smooth(-0.02f, 0.08f, down); FlashMap.CEILING * (BESIDE + (1 - BESIDE) * neck) }
    } }

    /** How much of this frame's sudden light is let through; see [FlashMap]. */
    protected var let = 1f
    protected val glow1 = Batch(intArrayOf(4, 4, 4, 4), 40)
    protected val music = Music()
    protected val shake = FloatArray(6)
    protected val lit = FloatArray(6)
    private val aspect = width.toFloat() / height
    private val eye = floatArrayOf(0f, 5.7f, -10.9f)
    private val camera = Mat4.times(Mat4.perspective(50f, aspect, 0.3f, 90f),
        Mat4.look(eye[0], eye[1], eye[2], 0f, 0.35f, 8f))
    // Picking treats the zero matrix as "not drawn yet".
    protected var vp = FloatArray(16)
        private set

    /** The effects in use, and how much of them: 1 is all, less is calmer. */
    var effects = BuiltIn.all
    var amount = 1f

    /** Shows one effect for every hit, for looking at it. */
    var show1: String? = null
    protected val spray = Lights { x, y, z, shape, c, light, w, l, turn, detail, stand ->
        if (amount > 0f) sprays.light(x, y, z, shape, c, light, w, l, turn, detail, stand)
        // Rings and lines are mostly hollow, and green counts for most of what the eye calls bright.
        val a = if (amount <= 0f) 0f else light * FILL[shape] * (0.2126f * c[0] + 0.7152f * c[1] + 0.0722f * c[2])
        val turned = kotlin.math.cos(turn)
        val across = abs(w * turned) + abs(l * sin(turn))
        val along = abs(w * sin(turn)) + abs(l * turned)
        if (stand < 0.5f) lights(x, y, z, across, 0f, along, a) else if (stand < 1.5f) lights(x, y, z, across, along * 0.94f, along * 0.34f, a) else lights(x, y + l, z, across, along, 0f, a)
    }

    /** Tells the flash limiter of light about a place in the world, reaching [w] across and [h], [l] up and along. */
    protected fun lights(x: Float, y: Float, z: Float, w: Float, h: Float, l: Float, amount: Float, fixed: Boolean = false) {
        fun row(r: Int, a: Float, b: Float, c: Float) = vp[r] * a + vp[4 + r] * b + vp[8 + r] * c + vp[12 + r]
        val d = row(3, x, y, z)
        if (d < 0.5f) return
        val sx = row(0, x, y, z) / d
        val sy = row(1, x, y, z) / d
        val d2 = max(0.5f, row(3, x, y + h, z + l))
        guard.add(sx * 0.5f + 0.5f, sy * 0.5f + 0.5f, (row(0, x + w, y, z) / d - sx) * 0.5f, (row(1, x, y + h, z + l) / d2 - sy) * 0.5f, amount, fixed)
    }

    /** World units a second of song takes on the road. */
    var pace = 14f
    protected val far = 62f

    var leftHanded = false

    /** A plain dark stage and a still one; see the settings. */
    var plain = false
    var still = false
    var calm = false

    /** First true in a sorted chart, or size. Unlike binarySearch, includes all ties at the boundary. */
    protected inline fun <T> List<T>.firstMatching(matches: (T) -> Boolean): Int {
        var lo = 0
        var hi = size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (matches(this[mid])) hi = mid else lo = mid + 1
        }
        return lo
    }

    /** Draws the world into [world]. [now] is the song time to show, [time] runs on regardless. */
    fun draw(world: Int, now: Double, time: Double, show: Show, profile: FrameProfile? = null) {
        val start = if (profile != null) System.nanoTime() else 0L
        vp = camera
        for (b in roadBatches) b.clear()
        for (b in batches) b.clear()
        guard.clear()
        shake.fill(0f)
        lit.fill(0f)
        fill(now, show)
        moments(now, time, show)
        // Everything that can flash goes through the guard together: effects, and the stage's beat.
        glare()
        let = guard.allow(time)
        val beat = if (calm || still) 0f else pulse(now) * let
        val steady = if (still) 0.0 else time
        profile?.prepared(System.nanoTime() - start)
        if (!plain) {
            g.state(Blend.NONE)
            g.use(sky)
            common(steady, beat, show)
            g.set("uAspect", aspect)
            g.set("uHorizon", HORIZON)
            g.set("uSky", look.sky.toFloat())
            g.draw(quad)

            g.state(Blend.ALPHA)
            g.use(floor)
            common(steady, beat, show)
            g.matrix("uVP", vp)
            g.set("uBox", -34f, 34f, NEAR - 3, far)
            g.set("uScroll", (now * pace % 1000).toFloat())
            g.draw(quad)
            stage(beat, now, steady, show)
        }
        road(world, now, time, beat, show)
    }

    /** Effects are gathered at half size, held under their ceiling, and only then laid over the picture. */
    protected fun effects(world: Int, time: Double) {
        g.begin(sprayPic, max(1, width / 2), max(1, height / 2), BLACK)
        light(sprays, time, let * if (calm) 0.45f else 1f)
        g.begin(world, width, height)
        g.state(Blend.ADD)
        g.use(cover)
        g.texture("uPic", 0, sprayPic)
        g.set("uAspect", width.toFloat() / height)
        g.set("uHorizon", HORIZON)
        g.set("uEdge2", edges.first, edges.second)
        g.set("uOver", FlashMap.CEILING)
        g.set("uBeside", FlashMap.CEILING * BESIDE)
        g.draw(quad)
    }

    protected fun trails(time: Double) {
        g.state(Blend.ALPHA)
        g.use(trails)
        g.matrix("uVP", vp)
        g.set("uTime", time.toFloat() % 100)
        g.set("uFar", far)
        trailBatch.draw(g, strip)
    }

    /** The notes themselves: lying on the road, or standing up to face the player. */
    protected fun gems(standing: Boolean) {
        g.state(Blend.ALPHA, depthTest = true, depthWrite = true)
        g.use(gems)
        g.matrix("uVP", vp)
        g.set("uStand", if (standing) 1f else 0f)
        g.set("uEye", eye[0], eye[1], eye[2])
        g.set("uA", look.a[0], look.a[1], look.a[2])
        g.set("uC", look.c[0], look.c[1], look.c[2])
        g.set("uFar", far)
        for (k in meshes.indices) batches[k].draw(g, meshes[k])
    }

    protected fun words(b: Batch) {
        g.state(Blend.ALPHA)
        g.use(signs)
        g.matrix("uVP", vp)
        g.texture("uFont", 0, fontPic)
        g.set("uShade", 1f)
        b.draw(g, quad)
    }

    // A part change may replace the timeline. Only a visible stage needs its bar index.
    private var indexedBeats: List<Beat>? = null
    private var bars: List<Beat> = emptyList()

    internal fun barPulse(now: Double): Float {
        val beats = part.beats
        if (beats !== indexedBeats) {
            bars = beats.filter { it.bar >= 0 }
            indexedBeats = beats
        }
        val k = bars.firstMatching { it.time > now } - 1
        return if (k < 0) 0f else exp(-(now - bars[k].time) * 4).toFloat()
    }

    /** The stage beside the neck and who stands on it: glTF models all, the built-in ones too. */
    protected fun stage(beat: Float, now: Double, time: Double, show: Show) {
        music.beat = beat
        music.bar = barPulse(now)
        music.hit = lit.max().coerceIn(0f, 1f)
        music.heat = show.heat
        for (k in 0 until 5) {
            val wave = 0.5f + 0.5f * sin(now * 5.3 + k * 1.9).toFloat()
            music.levels[k] = (0.14f + 0.36f * wave + 0.42f * beat * (0.6f + 0.4f * wave) + 0.18f * show.heat).coerceIn(0.05f, 1f)
        }
        for (k in 0 until 6) music.strings[k] = shake[k]
        val scene = gear.stage
        scene.pose(time.toFloat(), music)
        g.use(gear.shader)
        common(time, beat, show)
        scene.draw(vp, FACING, music)
        gear.drawAttachments(vp, time.toFloat(), music)
        glow1.clear()
        for (pool in gear.pools) {
            val w = pool.world
            glow1.light(w[12], w[13] + 0.02f, -w[14], 0, if (w[12] < 0) look.b else look.c,
                0.20f + 0.35f * pool.signal.read(music), w[0], w[0] * 0.85f)
        }
        light(glow1, time)
    }

    /** The note drawn nearest to a place on the picture, by strike and string; null when none is close. */
    fun pick(px: Float, py: Float, now: Double): Pair<Int, Note>? {
        var best: Pair<Int, Note>? = null
        var least = height * 0.05f
        for ((k, s) in part.strikes.withIndex()) {
            val z = line + ((s.time - now) * pace).toFloat()
            if (z < line - 2f) continue
            if (z > far) break
            for (n in s.notes) {
                val v = floatArrayOf(px(n), py(n) + 0.2f, z, 1f)
                fun row(r: Int) = vp[r] * v[0] + vp[4 + r] * v[1] + vp[8 + r] * v[2] + vp[12 + r]
                val w = row(3)
                if (w <= 0) continue
                val d = kotlin.math.hypot((row(0) / w * 0.5f + 0.5f) * width - px, (0.5f - row(1) / w * 0.5f) * height - py)
                if (d < least) { least = d; best = k to n }
            }
        }
        return best
    }

    protected fun common(time: Double, beat: Float, show: Show) {
        g.set("uTime", (time % 1000).toFloat())
        g.set("uBeat", beat)
        g.set("uHeat", show.heat)
        g.set("uFar", far)
        g.set("uEye", eye[0], eye[1], eye[2])
        g.set("uA", look.a[0], look.a[1], look.a[2])
        g.set("uB", look.b[0], look.b[1], look.b[2])
        g.set("uC", look.c[0], look.c[1], look.c[2])
    }

    protected fun light(b: Batch, time: Double, gain: Float = 1f) {
        g.state(Blend.ADD)
        g.use(lights)
        g.set("uGain", gain)
        g.matrix("uVP", vp)
        g.set("uFar", far)
        g.set("uTime", (time % 1000).toFloat())
        g.set("uRight", 1f, 0f, 0f)
        g.set("uUp", 0f, 0.94f, 0.34f)
        b.draw(g, quad)
    }

    /** 1 on a beat, falling to 0 before the next; stronger on the first of a bar. */
    protected fun pulse(now: Double): Float {
        val k = part.beats.firstMatching { it.time > now } - 1
        if (k < 0) return 0f
        return exp(-(now - part.beats[k].time) * 7).toFloat() * if (part.beats[k].bar >= 0) 1f else 0.55f
    }

    protected fun Batch.light(x: Float, y: Float, z: Float, kind: Int, c: FloatArray, strength: Float, w: Float, l: Float, turn: Float = 0f, detail: Float = 0f, stand: Float = 0f) {
        if (next()) put(x, y, z, kind.toFloat()).put(c[0], c[1], c[2], strength).put(w, l, turn, detail).put(stand, 0f, 0f, 0f)
    }

    protected fun sign(s: String, x: Float, y: Float, z: Float, height: Float, r: Float, gr: Float, b: Float, alpha: Float, tilt: Float = 0.9f) = letters(signBatch, s, x, y, z, height, r, gr, b, alpha, tilt)

    protected fun letters(to: Batch, s: String, x: Float, y: Float, z: Float, height: Float, r: Float, gr: Float, b: Float, alpha: Float, tilt: Float) {
        if (z > 46f) return
        val seen = alpha * (1 - ((z - 30f) / 16f).coerceIn(0f, 1f))
        var dx = -font.width(s, height) / 2 - height * 0.25f + 0.15f * height
        for (c in s) {
            val q = font[c]
            if (c != ' ' && to.next()) to.put(x, y, z, height).put(r, gr, b, seen).put(q.u0, q.v0, q.u1, q.v1).put(tilt, dx, 0f, 0f)
            dx += q.advance * height
        }
    }

    /** A hit note: its light, one of the hit effects by grade and turn, and what its technique adds. */
    protected fun burst(n: Note, c: FloatArray, t: Float, grade: Grade, seed: Int) {
        val l = n.string
        val power = when (grade) { Grade.BLAZING -> 1f; Grade.GREAT -> 0.8f; Grade.GOOD -> 0.6f; else -> 0.4f }
        shake[l] = max(shake[l], exp(-t * 6))
        lit[l] = max(lit[l], exp(-t * 7) * power)
        // String motion and lighting still respond when particles are disabled.
        if (amount <= 0f) return
        val paint = paint(n, c)
        val turn = seed + l
        val name = show1 ?: when (grade) { Grade.BLAZING -> BEST[turn % BEST.size]; Grade.GREAT -> FINE[turn % FINE.size]; else -> PLAIN[turn % PLAIN.size] }
        effects[name]?.draw(spray, px(n), line, t, turn, paint, power, amount, reach, py(n))
        technique(n)?.takeIf { show1 == null }?.let { effects[it]?.draw(spray, px(n), line, t, turn, paint, 1f, amount, reach, py(n)) }
    }

    protected fun technique(n: Note): String? = when {
        n.has(Tech.MUTE or Tech.PALM_MUTE) -> "dust"
        n.has(Tech.PINCH) -> "squeal"
        n.has(Tech.HARMONIC) -> "bell"
        n.has(Tech.TAP) -> "tap"
        n.has(Tech.HAMMER) -> "hammer"
        n.has(Tech.PULL) -> "pull"
        n.has(Tech.SLAP) -> "crack"
        n.has(Tech.POP) -> "fountain"
        n.has(Tech.TREMOLO) -> "swarm"
        n.bend > 0 -> "bend"
        n.slideTo >= 0 || n.slideOff >= 0 -> "slide"
        n.has(Tech.VIBRATO) -> "wave"
        else -> null
    }

    /** A held note is let go when it ends. */
    protected fun release(n: Note, c: FloatArray, t: Float, seed: Int) {
        if (amount <= 0f) return
        effects["release"]?.draw(spray, px(n), line, t, seed, paint(n, c), 1f, amount, reach, py(n))
    }

    /** How much of a note is left once it is past. */
    protected fun fade(z: Float) = if (z < line) max(0f, 1 + (z - line) / 2.4f) else 1f

    private fun paint(n: Note, c: FloatArray): Paint {
        // Paint reads live RGB values. Only replacing the array needs a new wrapper.
        val cached = stringPaints[n.string]
        if (cached != null && cached.string === c) return cached
        return Paint(c, look.a, look.b, look.c).also { stringPaints[n.string] = it }
    }

    /** Where the last passes struck each note: a dot nearer than it is early, further late. Rushing shows as a drift. */
    protected fun landed(k: Int, s: Strike, z: Float, show: Show, offset: Float) {
        val marks = show.landed.getOrNull(k) ?: return
        if (marks.isEmpty()) return
        val first = max(0, marks.size - 5)
        for (i in s.notes.indices) {
            val x = px(s.notes[i]) + offset
            for (j in first until marks.size) {
                val ms = marks[j]
                under.light(x + 0.11f * (j - first), 0.04f, z - (ms / 1000 * pace / show.speed.toFloat()),
                    0, if (abs(ms) < 45) GREEN else AMBER, 1.6f, 0.10f, 0.10f)
            }
        }
    }

    protected fun burstHeld(n: Note, c: FloatArray, now: Double, seed: Int) {
        if (show1 != null || amount <= 0f) return
        effects[HELD[seed % HELD.size]]?.keep(spray, px(n), line, now, 0.4f, seed, paint(n, c), 1f, amount, reach, py(n))
        if (n.bend > 0) effects["ribbon-fire"]?.keep(spray, px(n), line, now, 0.4f, seed, paint(n, c), 1f, amount, reach, py(n))
    }

    /** A slip is shown small and low, and is over before the next note matters. */
    protected fun lost(n: Note, c: FloatArray, t: Float, seed: Int) {
        if (show1 != null || amount <= 0f) return
        effects["sag"]?.draw(spray, px(n), line, t, seed, paint(n, c), 1f, 1f, reach / 2.1f, py(n))
        effects[LOST[seed % LOST.size]]?.draw(spray, px(n), line, t, seed, paint(n, c), 1f, 1f, reach / 2.1f, py(n))
    }

    private val sections = Timeline<Section> { it.start }
    private val tones = Timeline<ToneChange> { it.time }

    /** What the streak, overdrive, the song and its end add, apart from single notes. */
    protected fun moments(now: Double, time: Double, show: Show) {
        if (show1 != null || amount <= 0f) return
        val p = momentPaint
        fun once(name: String, at: Double, x: Float = 0f, z: Float = 0f, reach: Float = this.reach) { effects[name]?.draw(spray, x, z + line, ((now - at) / show.speed).toFloat(), (at * 100).toInt(), p, 1f, amount, reach) }
        fun on(name: String, x: Float = 0f, z: Float = 0f, every: Float = 1f, seed: Int = 0, reach: Float = this.reach) { effects[name]?.keep(spray, x, z + line, time, every, seed, p, 1f, amount, reach) }

        // Chords: one more effect at their middle.
        val past = part.strikes.firstMatching { it.time > now }
        show.at.recent(past, now) { k ->
            if (show.grades[k].let { it != null && it.points > 0 }) {
                val s = part.strikes[k]
                if (s.notes.size > 1)
                    effects[CHORD[(k / 2) % CHORD.size]]?.draw(spray, (px(s.notes.first()) + px(s.notes.last())) / 2, line, ((now - show.at[k]) / show.speed).toFloat(), k, p, if (s.repeat) 0.6f else 1f, amount, (1f + 0.18f * s.notes.size) * reach / 2.1f)
            }
        }
        val beat = part.beats.getOrNull(part.beats.firstMatching { it.time > now } - 1)
        beat?.let { once(if (it.bar >= 0) "bar" else "beat", it.time) }

        val run = show.streak
        val side = half + 0.2f
        if (run >= 10) on("rising-embers", every = 1.4f)
        if (run >= 20) for (s in intArrayOf(-1, 1)) on("neck-fire", s * side, 0.5f, 0.6f, s + 2)
        if (run >= 30) for (s in intArrayOf(-1, 1)) on("side-flames", s * (side + 0.5f), 1f, 0.5f, s + 5)
        if (run >= 40) for (s in intArrayOf(-1, 1)) on("runway", s * side, 1f, 0.5f, s + 8)
        if (run >= 50) on("storm", z = 14f, every = 1.2f)
        if (run >= 70) on("meteors", every = 1.6f, z = 6f)
        if (run >= 90) on("aurora", z = 24f, every = 1.2f)
        if (run >= 100) on("blaze", every = 0.8f)
        // Half of the last ten missed: a warning along the edges, away from the notes.
        var heard = 0
        var missed = 0
        for (k in past - 1 downTo 0) {
            if (part.strikes[k].time < now - 8) break
            val grade = show.grades[k] ?: continue
            if (grade == Grade.UNHEARD) continue
            if (grade.points == 0) missed++
            if (++heard == 10) break
        }
        if (heard == 10 && missed >= 5) for (s in intArrayOf(-1, 1)) on("red-edge", s * side, 1f, 0.6f, s + 11)
        if (run > 0 && run % 50 == 0) {
            val k = show.grades.lastGradedBefore(past)
            if (k >= 0) once("confetti", show.at[k], z = 4f)
        }

        once("ignition", show.driveAt)
        if (show.driving) {
            on("chrome", every = 0.9f)
            for (s in intArrayOf(-1, 1)) on("cage", s * 0.6f, 5f, 0.5f, s + 2)
            on("time-ripple", every = 0.9f)
            on("warp", z = 8f, every = 0.6f)
            beat?.let { once("roar", it.time) }
        }
        once("cool-down", show.driveEnd)

        sections.at(part.sections, now)?.let { s ->
            once("gate", s.start, z = 3f)
            if (run >= 20) for (e in intArrayOf(-1, 1)) once("pyro", s.start, e * (side + 1.6f), 5f)
            if (run >= 10) once("crowd-wave", s.start, z = 8f, reach = 1f)
            if (s.name.contains("solo", true)) for (e in intArrayOf(-1, 1)) on("spotlight", e * 2f, 9f, 1.6f, e + 3)
            // After a silence of two seconds or more, the band comes back in.
            val back = past - 1
            if (back > 0 && part.strikes[back].time - part.strikes[back - 1].end > 2) once("drop", part.strikes[back].time)
        }
        tones.at(part.tones, now)?.let { once("tone-shift", it.time) }

        if (show.ending.isNotEmpty()) {
            once("freeze", show.endAt, z = 1f)
            if (show.ending != "done") { once("forge", show.endAt + 0.5, z = 1f); for (k in 0..5) once("fireworks", show.endAt + 0.7 + k * 0.55, (k % 3 - 1) * 5.5f, 9f + k % 2 * 5) }
            if (show.ending == "perfect" || show.ending == "record") { once("halo", show.endAt + 0.9, z = 1f); once("encore", show.endAt + 1.0, z = 6f, reach = 1f) }
            if (show.ending == "record") once("record", show.endAt + 0.6, z = 2f)
        }
    }

    // Hand ranges can extend beyond the largest playable note. Never clamp a label.
    protected fun numberLabel(value: Int) = NUMBER_LABELS.getOrNull(value) ?: value.toString()

    companion object {
        private val NUMBER_LABELS = Array(Feedpak.MAX_FRET + 1) { it.toString() }
        const val LANE = 1.5f

        const val HALF = LANE * Lanes.COUNT / 2 + 0.12f
        const val NEAR = -4.3f
        const val HORIZON = 0.807f
        internal const val SEGMENTS = 64
        internal const val ROWS = 5
        /** How many times brighter effects may be beside the road than over it, where notes have to be read. */
        internal const val BESIDE = 4f
        internal const val ROW = 0.60f
        internal const val BOARD = -1.18f
        internal val WHITE = floatArrayOf(1f, 1f, 1f)
        internal val BLACK = floatArrayOf(0f, 0f, 0f, 1f)
        internal val GREEN = floatArrayOf(.15f, 1f, .35f)
        internal val AMBER = floatArrayOf(1f, .45f, .05f)

        /** How bright a whole lane becomes when its string is hit. More, and the road flickers with fast playing. */
        internal const val LANE_LIGHT = 0.11f
        internal val BEST = listOf("sparks", "glyph", "shatter", "embers", "lane-beam", "fret-flare")
        internal val FINE = listOf("ring", "kick", "pulse", "sparks")
        internal val PLAIN = listOf("ripple", "curl", "shiver")
        internal val CHORD = listOf("bar-slam", "shock", "glass", "six-wave", "column", "sweep")
        internal val HELD = listOf("plasma", "hum", "drips")
        internal val LOST = listOf("ash", "crack-line", "flicker")

        /** How much of its square each shape fills with light. */
        internal val FILL = floatArrayOf(0.35f, 0.15f, 0.2f, 0.4f, 0.25f, 0.6f, 0.12f)

        /** glTF looks along +Z towards the viewer; the road runs along +Z away from them. */
        internal val FACING = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, -1f, 0f, 0f, 0f, 0f, 1f)
    }
}
