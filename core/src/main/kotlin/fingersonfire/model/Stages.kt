package fingersonfire.model

/** Stages that come with the game besides the first, each an ordinary glTF. */
object Stages {
    /** Name and model of each, the usual one first. */
    val ALL: List<Pair<String, () -> ByteArray>> = listOf("Storm Arena" to StormArena::make, "Ember Forge" to ::forge, "Deep Orbit" to ::orbit)

    /** An iron works: furnaces that burn with the music, turning wheels, and pots of molten metal. */
    fun forge(): ByteArray = GlbWriter().run {
        val iron = material("Iron", .045f, .040f, .040f, 0.85f, 0.55f)
        val rust = material("Rust", .16f, .065f, .030f, 0.5f, 0.75f)
        val brass = material("Brass", .62f, .38f, .12f, 1f, 0.32f)
        val dark = material("Soot", .012f, .010f, .010f, 0f, 0.95f)
        val fire = (0 until 5).map { material("Fire $it", 0f, 0f, 0f, light = floatArrayOf(1f, .26f + .05f * it, .03f), strength = 3f, react = "level$it") }
        val melt = material("Melt", .1f, .02f, 0f, light = floatArrayOf(1f, .42f, .07f), strength = 2.6f, react = "beat")
        val coal = material("Coal", .02f, .01f, .01f, light = floatArrayOf(1f, .14f, .02f), strength = 2.2f, react = "heat")
        val body = bar(1.7f, 5.6f, iron, 8, 1.25f); val hood = bar(1.3f, 1.6f, rust, 8, 0.55f); val pipe = bar(0.42f, 6f, rust, 14); val band = ring(1.78f, 0.22f, 0.22f, brass, 8); val mouth = box(1.7f, 1.7f, 0.10f, dark)
        val flame = fire.map { box(0.24f, 0.26f, 0.08f, it) }
        val wheel = ring(2.0f, 0.36f, 0.34f, brass, 40); val spoke = box(3.5f, 0.20f, 0.24f, brass); val axle = bar(0.36f, 0.7f, iron, 16); val tooth = box(0.34f, 0.32f, 0.36f, brass)
        val pot = bar(0.62f, 1.15f, iron, 20, 1.0f); val lip = ring(1.06f, 0.18f, 0.16f, rust, 20); val pool = bar(0.86f, 0.05f, melt, 20)
        val link = ring(0.15f, 0.06f, 0.06f, iron, 10); val beam = box(26f, 0.34f, 0.40f, iron); val stand = box(0.5f, 10.4f, 0.5f, iron); val grate = box(1.2f, 0.06f, 7f, coal); val curb = box(0.18f, 0.22f, 7.2f, iron)
        val tops = ArrayList<Int>()
        for (k in 0 until 5) for (side in intArrayOf(-1, 1)) {
            val z = -(9f + k * 10f)
            val fires = (0 until 5).flatMap { c -> (0 until 5).map { i -> node("Flame", flame[c], (c - 2) * 0.30f, -0.60f + i * 0.30f, 0.07f, react = "step${i * 2}") } }
            val hot = node("Mouth", mouth, 0f, -0.7f, 1.50f, children = fires)
            tops += node("Furnace", body, side * (8.8f + 0.5f * k), 2.8f, z, side * -14f, children = listOf(hot, node("Hood", hood, 0f, 3.6f, 0f), node("Pipe", pipe, 0f, 7.2f, 0f), node("Band", band, 0f, -2.2f, 0f), node("Band", band, 0f, 1.0f, 0f, scale = 0.86f), node("Band", band, 0f, 2.5f, 0f, scale = 0.77f)))
        }
        for (side in intArrayOf(-1, 1)) for (k in 0..2) {
            val teeth = (0 until 14).map { i -> val a = i * 2 * Math.PI.toFloat() / 14; node("Tooth", tooth, kotlin.math.cos(a) * 2.08f, 0f, kotlin.math.sin(a) * 2.08f, turn = -i * 360f / 14) }
            val turning = node("Wheel", wheel, children = teeth + listOf(node("Spoke", spoke), node("Spoke", spoke, turn = 60f), node("Spoke", spoke, turn = 120f), node("Axle", axle)))
            spin(turning, 1, 9f)
            tops += node("Works", -1, side * (11.6f + 0.4f * k), 6.4f - 0.5f * k, -(6f + k * 14f), side * -22f, lean = 90f, scale = 1.0f + 0.2f * k, children = listOf(turning))
        }
        for (side in intArrayOf(-1, 1)) { tops += node("Coals", grate, side * 6.7f, 0.04f, -4.5f); tops += node("Curb", curb, side * 6.0f, 0.11f, -4.5f); tops += node("Curb", curb, side * 7.4f, 0.11f, -4.5f) }
        for (k in 0 until 3) {
            val z = -(14f + k * 15f)
            val pots = listOf(-6.4f, 6.4f).map { x -> node("Pot", pot, x, -3.4f, 0f, children = listOf(node("Lip", lip, 0f, 0.55f, 0f), node("Melt", pool, 0f, 0.52f, 0f)) + (0 until 9).map { i -> node("Link", link, 0f, 0.8f + i * 0.28f, 0f, lean = 90f, roll = if (i % 2 == 0) 0f else 90f) }) }
            tops += node("Crane", beam, 0f, 10f, z, children = pots)
            for (side in intArrayOf(-1, 1)) tops += node("Stand", stand, side * 13f, 5.2f, z)
        }
        for (k in 0 until 5) for (side in intArrayOf(-1, 1)) tops += node("pool", x = side * (8.2f + 0.5f * k), z = -(7.2f + k * 10f), scale = 2.8f, react = "level${k}")
        tops += node("character", x = -5.9f, z = 0.4f, turn = 24f, scale = 1.9f)
        tops += node("guitar", x = 6.0f, z = 0.6f, turn = -24f, scale = 1.9f)
        write(tops, """{"a":[0.62,0.11,0.015],"b":[1,0.24,0.03],"c":[1,0.50,0.07],"sky":"ember"}""")
    }

    /** Far from anywhere: gates to fly through, turning habitats, drifting rocks, and beacons on the beat. */
    fun orbit(): ByteArray = GlbWriter().run {
        val hull = material("Hull", .52f, .55f, .60f, 0.35f, 0.42f)
        val dark = material("Frame", .05f, .06f, .08f, 0.7f, 0.42f)
        val cell = material("Cells", .02f, .05f, .16f, 0.8f, 0.22f)
        val stone = material("Stone", .17f, .15f, .17f, 0f, 0.95f)
        val gold = material("Foil", .75f, .52f, .18f, 1f, 0.35f)
        val teal = (0 until 5).map { material("Teal $it", 0f, 0f, 0f, light = floatArrayOf(.04f, .80f, .92f), strength = 2.2f, react = "level$it") }
        val violet = (0 until 5).map { material("Violet $it", 0f, 0f, 0f, light = floatArrayOf(.50f, .20f, 1f), strength = 2.4f, react = "level$it") }
        val lamp = material("Beacon", 0f, 0f, 0f, light = floatArrayOf(1f, .30f, .16f), strength = 3.4f, react = "beat")
        val window = material("Windows", 0f, 0f, 0f, light = floatArrayOf(1f, .86f, .62f), strength = 1.6f)
        val tops = ArrayList<Int>()
        // Pylons with meters, where the first stage has its towers.
        val mast = box(1.5f, 5.6f, 0.5f, dark); val face = box(1.7f, 0.16f, 0.7f, hull); val foot = bar(1.3f, 0.5f, hull, 6, 0.9f)
        val bars = listOf(teal, violet).map { l -> l.map { box(0.20f, 0.32f, 0.07f, it) } }
        for (k in 0 until 5) for (side in intArrayOf(-1, 1)) {
            val lights = (0 until 5).flatMap { c -> (0 until 10).map { i -> node("Bar", bars[if (side < 0) 0 else 1][c], (c - 2) * 0.27f, -2.2f + i * 0.47f, 0.28f, react = "step$i") } }
            tops += node("Pylon", mast, side * (8.4f + 0.5f * k), 2.9f, -(9f + k * 10f), side * -14f, children = lights + listOf(node("Top", face, 0f, 2.86f, 0f), node("Foot", foot, 0f, -2.7f, 0f), node("Beacon", bar(0.14f, 0.3f, lamp, 10), 0f, 3.1f, 0f)))
        }
        // Gates across the road, high enough to leave the horizon free.
        val hoop = ring(12.5f, 0.7f, 0.6f, hull, 56); val glow = ring(11.7f, 0.10f, 0.30f, teal[2], 56); val clamp = box(1.4f, 1.0f, 1.5f, dark)
        for (k in 0 until 3) tops += node("Gate", hoop, 0f, 2.2f, -(16f + k * 16f), lean = 90f, children = listOf(node("Glow", glow)) + (0 until 8).map { i -> val a = (i + 0.5f) * Math.PI.toFloat() / 4; node("Clamp", clamp, kotlin.math.cos(a) * 12.2f, 0f, kotlin.math.sin(a) * 12.2f, turn = -(i + 0.5f) * 45f) })
        // A habitat turning on each side.
        val rim = ring(3.2f, 0.7f, 0.9f, hull, 40); val port = box(0.30f, 0.20f, 0.06f, window); val arm = box(5.2f, 0.26f, 0.26f, dark); val core = bar(0.7f, 2.4f, gold, 16); val wing = box(3.4f, 0.05f, 1.3f, cell)
        for ((k, side) in listOf(0 to -1, 1 to 1)) {
            val ports = (0 until 20).map { i -> val a = i * 2 * Math.PI.toFloat() / 20; node("Port", port, kotlin.math.cos(a) * 3.22f, 0f, kotlin.math.sin(a) * 3.22f, turn = 90f - i * 18f) }
            val turning = node("Rim", rim, children = ports + listOf(node("Arm", arm), node("Arm", arm, turn = 90f)))
            spin(turning, 1, 24f)
            tops += node("Habitat", core, side * 14.5f, 8.2f + k, -(24f + 6f * k), side * 20f, lean = 62f, children = listOf(turning, node("Wing", wing, 3.0f, 1.6f, 0f), node("Wing", wing, -3.0f, 1.6f, 0f)))
        }
        val rocks = (0 until 5).map { rock(1f, stone, 11 + it) }
        val random = java.util.Random(4)
        for (k in 0 until 26) { val side = if (k % 2 == 0) -1 else 1; tops += node("Rock", rocks[k % 5], side * (9.5f + random.nextFloat() * 13f), 0.2f + random.nextFloat() * 9f * (k % 3) / 2, -(4f + random.nextFloat() * 46f), random.nextFloat() * 360, random.nextFloat() * 360, scale = 0.3f + random.nextFloat() * random.nextFloat() * 1.7f) }
        for (k in 0 until 5) for (side in intArrayOf(-1, 1)) tops += node("pool", x = side * (8.2f + 0.5f * k), z = -(7.4f + k * 10f), scale = 2.4f, react = "beat")
        tops += node("character", x = -5.9f, z = 0.4f, turn = 24f, scale = 1.9f)
        tops += node("guitar", x = 6.0f, z = 0.6f, turn = -24f, scale = 1.9f)
        write(tops, """{"a":[0.025,0.10,0.30],"b":[0.04,0.62,0.80],"c":[0.42,0.18,1],"sky":"space"}""")
    }
}
