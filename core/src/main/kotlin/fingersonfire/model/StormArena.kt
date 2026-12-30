package fingersonfire.model

/**
 * The built-in stage. It is an ordinary glTF: light towers whose bars follow the music, amplifiers, a lighting
 * rig overhead, and two empty nodes, "character" and "guitar", that say where those stand.
 */
object StormArena {
    fun make(): ByteArray = GlbWriter().run {
        val shell = material("Shell", .035f, .035f, .05f, 0.6f, 0.38f)
        val steel = material("Steel", .30f, .31f, .36f, 0.95f, 0.30f)
        val cloth = material("Grille", .020f, .020f, .026f, 0f, 0.95f)
        val trim = material("Trim", .55f, .56f, .62f, 1f, 0.22f)
        val off = material("Unlit", .05f, .05f, .07f, 0f, 0.5f)
        val blue = (0 until 5).map { material("Left $it", 0f, 0f, 0f, light = floatArrayOf(.12f, .30f, 1f), strength = 2.6f, react = "level$it") }
        val pink = (0 until 5).map { material("Right $it", 0f, 0f, 0f, light = floatArrayOf(1f, .12f, .48f), strength = 2.6f, react = "level$it") }
        val lamp = material("Lamp", 0f, 0f, 0f, light = floatArrayOf(1f, .92f, .82f), strength = 3f, react = "beat")
        val hot = material("Valve", 0f, 0f, 0f, light = floatArrayOf(1f, .34f, .06f), strength = 3f, react = "heat")
        val tower = box(2.3f, 5.4f, 1.0f, shell); val cap = box(2.5f, 0.14f, 1.2f, trim); val dark = box(0.30f, 4.5f, 0.05f, off)
        val left = blue.map { box(0.30f, 0.36f, 0.08f, it) }; val right = pink.map { box(0.30f, 0.36f, 0.08f, it) }
        val cabinet = box(2.5f, 2.1f, 1.2f, shell); val grille = box(2.2f, 1.75f, 0.08f, cloth); val head = box(2.5f, 0.75f, 1.0f, shell); val panel = box(2.2f, 0.34f, 0.06f, trim); val valve = bar(0.09f, 0.30f, hot, 12)
        val cone = bar(0.42f, 0.10f, steel, 28, 0.30f)
        val beam = box(24f, 0.16f, 0.16f, steel); val post = box(0.16f, 9.4f, 0.16f, steel); val can = bar(0.34f, 0.6f, shell, 18, 0.26f); val glass = bar(0.27f, 0.06f, lamp, 18)
        val tops = ArrayList<Int>()
        for (k in 0 until 5) for (side in intArrayOf(-1, 1)) {
            val lights = (0 until 5).flatMap { c -> listOf(node("Slot", dark, (c - 2) * 0.40f, 0f, 0.50f)) + (0 until 10).map { i -> node("Bar", (if (side < 0) left else right)[c], (c - 2) * 0.40f, -2.05f + i * 0.45f, 0.53f, react = "step$i") } }
            tops += node("Tower", tower, side * (8.6f + 0.5f * k), 2.7f, -(9f + k * 10f), side * -14f, children = lights + node("Cap", cap, 0f, 2.77f, 0f))
        }
        for (side in intArrayOf(-1, 1)) {
            for (k in 0..1) {
                val valves = (0 until 4).map { node("Valve", valve, -0.75f + it * 0.5f, 0.44f, 0.1f) }
                val cones = listOf(-1 to -1, 1 to -1, -1 to 1, 1 to 1).map { (a, b) -> node("Cone", cone, a * 0.55f, b * 0.45f, 0.60f, lean = 90f, react = "thump") }
                val top = node("Head", head, 0f, 1.45f, 0f, children = valves + node("Panel", panel, 0f, 0.05f, 0.51f))
                tops += node("Amp", cabinet, side * (6.9f + k * 2.75f), 1.05f, -(3.0f + k * 0.7f), side * -16f, children = listOf(top, node("Grille", grille, 0f, 0f, 0.60f)) + cones)
            }
        }
        for (k in 0 until 3) {
            val z = -(12f + k * 15f)
            val cans = (0 until 7).map { i -> node("Can", can, (i - 3) * 3.2f, -0.45f, 0f, lean = 24f, roll = (i - 3) * -7f, children = listOf(node("Glass", glass, 0f, -0.31f, 0f)), react = "") }
            tops += node("Rig", beam, 0f, 9.3f, z, children = cans + node("Low beam", beam, 0f, -0.5f, 0.3f))
            for (side in intArrayOf(-1, 1)) tops += node("Post", post, side * 12f, 4.7f, z)
        }
        // Light lying on the floor before each tower: a node named "pool", as wide as it is scaled.
        for (k in 0 until 5) for (side in intArrayOf(-1, 1)) tops += node(if (side < 0) "pool left" else "pool right", x = side * (8.4f + 0.5f * k), z = -(7.6f + k * 10f), scale = 2.8f, react = "beat")
        tops += node("character", x = -5.9f, y = 0f, z = 0.4f, turn = 24f, scale = 1.9f)
        tops += node("guitar", x = 6.0f, y = 0f, z = 0.6f, turn = -24f, scale = 1.9f)
        write(tops)
    }
}
