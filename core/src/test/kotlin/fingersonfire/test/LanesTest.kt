package fingersonfire.test

import fingersonfire.chart.*
import fingersonfire.gfx.Mat4
import fingersonfire.rules.Grade
import fingersonfire.scene.*

val lanesTest = suite("lanes") {
    case("section labels follow seeks, part changes and available width") {
        fun chart(name: String, length: Double) = Part(
            PartInfo("test", name, false, emptyList(), 0, "", null), length,
            emptyList(), emptyList(), emptyList(), emptyList(),
            List(16) { i ->
                val start = i * 4.0
                Section(if (i == 2) "\u2603" else "$name $i", i, start, start + if (i == 1) 0.05 else 4.0)
            }, emptyList(), emptyList())
        val first = chart("Verse", 64.0)
        val second = chart("Chorus", 128.0)
        var hash = 0L
        val g = object : Blind() {
            override fun drawMany(mesh: Int, layout: IntArray, data: FloatArray, count: Int) {
                super.drawMany(mesh, layout, data, count)
                hash = hash * 1000003L + count
                for (i in 0 until count * layout.sum()) hash = hash * 1000003L + data[i].toRawBits()
            }
        }
        val screen = Screen(g, first, 1600, 900, Gear(g, Worn(), PICTURES, Look.STORM))
        screen.road.plain = true; screen.road.calm = true; screen.only = "ripple"
        val show = Show(0)
        val times = doubleArrayOf(0.0, 4.0, 4.05, 62.0, 8.0, 17.0, 40.5, 0.0)
        fun frame(i: Int) = screen.draw(times[i % times.size], i / 60.0, show)
        repeat(48) { frame(it) }
        hash = 0
        val bean = (java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean)
            ?.takeIf { it.isThreadAllocatedMemorySupported && it.isThreadAllocatedMemoryEnabled }
        val start = bean?.currentThreadAllocatedBytes ?: 0L
        repeat(160) { frame(it + 48) }
        val bytes = bean?.let { (it.currentThreadAllocatedBytes - start) / 160 }
        for (part in listOf(second, first)) {
            screen.part = part
            repeat(8) { frame(it + 208) }
        }
        println("        sections bytes/frame=$bytes hash=$hash")
        same(1853209805884167593L, hash) // Uncached labels and highlights.
    }
    case("dense hand windows follow seeks and overlapping holds") {
        val entries = List(6000) { Hand(it / 10.0, (it + 2) / 10.0, 1 + it % 8, 4) }
        var reads = 0
        val hands = object : AbstractList<Hand>() {
            override val size get() = entries.size
            override fun get(index: Int): Hand { reads++; return entries[index] }
        }
        val part = Part(PartInfo("test", "hands", false, emptyList(), 0, "", null), 600.0,
            emptyList(), hands, emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        var hash = 0L
        val g = object : Blind() {
            override fun drawMany(mesh: Int, layout: IntArray, data: FloatArray, count: Int) {
                super.drawMany(mesh, layout, data, count)
                for (i in 0 until count * layout.sum()) hash = hash * 1000003L + data[i].toRawBits()
            }
        }
        val road = FretRoad(g, part, 1600, 900, Gear(g, Worn(), PICTURES, Look.STORM), Look.CLASSIC)
        road.plain = true; road.calm = true; road.show1 = "ripple"
        val show = Show(0)
        val times = doubleArrayOf(0.0, 300.0, 599.9, 600.2, -0.1, 100.05, 25.2, 412.3)
        fun frame(i: Int) = road.draw(0, times[i % times.size], i / 60.0, show)
        repeat(64) { frame(it) }
        reads = 0; hash = 0
        repeat(160) { frame(it + 64) }
        println("        hand reads/frame=${reads / 160} hash=$hash")
        check(reads < 160 * 200)
        same(-6939518620617393660L, hash) // Original full scan.
    }
    case("lane effects follow replaced and edited string colours identically") {
        val notes = List(6) { Note(it, 3, 0.8) }
        val part = Part(PartInfo("test", "palette", false, emptyList(), 0, "", null), 4.0,
            listOf(Strike(1.0, notes)), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        fun draw(replace: Boolean, change: Boolean): List<Long> {
            var hash = 0L
            val g = object : Blind() {
                override fun drawMany(mesh: Int, layout: IntArray, data: FloatArray, count: Int) {
                    super.drawMany(mesh, layout, data, count)
                    for (i in 0 until count * layout.sum()) hash = hash * 1000003L + data[i].toRawBits()
                }
            }
            val palette = Array(6) { Look.CLASSIC[it].clone() }
            val road = LaneRoad(g, part, 1600, 900, Gear(g, Worn(), PICTURES, Look.STORM), palette)
            road.plain = true
            val show = Show(1)
            show.grades[0] = Grade.GREAT
            show.at[0] = 1.0
            return List(6) { frame ->
                if (change && frame == 2) for (i in palette.indices) {
                    val colour = floatArrayOf(0.1f * i, 0.4f, 0.2f)
                    if (replace) palette[i] = colour else colour.copyInto(palette[i])
                }
                hash = 0
                road.draw(0, 1.0 + frame * 0.05, frame * 0.05, show)
                hash
            }
        }
        val edited = draw(false, true)
        check(edited != draw(false, false))
        same(edited, draw(true, true))
    }
    case("highway camera follows viewport and picking starts only after draw") {
        val part = Part(PartInfo("test", "camera", false, emptyList(), 0, "", null), 4.0,
            listOf(Strike(1.0, listOf(Note(0, 3, 0.2)))), listOf(Hand(0.0, 4.0, 3, 4)),
            emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        for (width in listOf(1200, 1600)) {
            val expected = Mat4.times(Mat4.perspective(50f, width / 900f, 0.3f, 90f),
                Mat4.look(0f, 5.7f, -10.9f, 0f, 0.35f, 8f))
            var uploads = 0
            val g = object : Blind() {
                override fun matrix(name: String, m: FloatArray) {
                    super.matrix(name, m)
                    if (name == "uVP") {
                        check(expected.contentEquals(m))
                        uploads++
                    }
                }
            }
            val gear = Gear(g, Worn(), PICTURES, Look.STORM)
            for (road in listOf(FretRoad(g, part, width, 900, gear, Look.CLASSIC),
                    LaneRoad(g, part, width, 900, gear, Look.CLASSIC))) {
                road.plain = true
                fun hits() = buildSet {
                    for (y in 400 until 900 step 6) for (x in 0 until width step 20) {
                        val string = road.ring(x.toFloat(), y.toFloat())
                        if (string >= 0) add(string)
                    }
                }
                check(hits().isEmpty())
                repeat(2) {
                    uploads = 0
                    road.leftHanded = it == 1
                    road.draw(0, it.toDouble(), it.toDouble(), Show(1))
                    check(uploads > 0)
                    same((0..5).toSet(), hits())
                }
            }
        }
    }
    case("dense fretboard keeps open strings, chord bounds and first-seen label order") {
        val strikes = List(1200) { k ->
            val notes = when (k % 5) {
                0 -> listOf(Note(0, 0, 0.25))
                1 -> listOf(Note(1, 7, 0.1))
                2 -> listOf(Note(0, 0, 0.3), Note(3, 0, 0.25))
                else -> listOf(9, 2, 0, 9, 4, 2).mapIndexed { string, fret -> Note(string, fret, 0.2) }
            }
            Strike(k / 20.0, notes, repeat = k % 5 == 4)
        }
        val part = Part(PartInfo("test", "frets", false, emptyList(), 0, "", null), 60.0,
            strikes, listOf(Hand(0.0, 60.0, 3, 4)), emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        var hash = 0L
        val g = object : Blind() {
            override fun drawMany(mesh: Int, layout: IntArray, data: FloatArray, count: Int) {
                super.drawMany(mesh, layout, data, count)
                hash = hash * 1000003L + count
                for (i in 0 until count * layout.sum()) hash = hash * 1000003L + data[i].toRawBits()
            }
        }
        val road = FretRoad(g, part, 1600, 900, Gear(g, Worn(), PICTURES, Look.STORM), Look.CLASSIC)
        road.plain = true; road.calm = true; road.show1 = "ripple"
        val show = Show(strikes.size)
        show.chosen = 204
        for (k in strikes.indices step 13) { show.grades[k] = Grade.MISSED; show.at[k] = strikes[k].time }
        val times = doubleArrayOf(-0.1, 0.0, 9.9, 28.5, 57.0, 17.25)
        fun frame(i: Int) {
            road.leftHanded = i % 12 >= 6
            road.draw(0, times[i % times.size], i / 60.0, show)
        }
        repeat(60) { frame(it) }
        hash = 0
        val bean = (java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean)
            ?.takeIf { it.isThreadAllocatedMemorySupported && it.isThreadAllocatedMemoryEnabled }
        val start = bean?.currentThreadAllocatedBytes ?: 0L
        repeat(120) { frame(it + 60) }
        val used = bean?.let { (it.currentThreadAllocatedBytes - start) / 120 }
        println("        dense fretboard bytes/frame=$used hash=$hash")
        // Exercise bar, finger and slide labels, including hand positions beyond the note limit.
        val slides = strikes.mapIndexed { i, s ->
            Strike(s.time, listOf(Note(i % 6, 10 + i % 13, 0.35, slideTo = 24, finger = i % 5)))
        }
        road.part = Part(part.info, 60.0, slides,
            listOf(Hand(0.0, 20.0, 10, 4), Hand(20.0, 60.0, 35, 4)),
            emptyList(), List(120) { Beat(it * 0.5, it) }, emptyList(), emptyList(), emptyList())
        repeat(60) { frame(it) }
        hash = 0
        val labelStart = bean?.currentThreadAllocatedBytes ?: 0L
        repeat(120) { frame(it + 60) }
        val labels = bean?.let { (it.currentThreadAllocatedBytes - labelStart) / 120 }
        println("        fret labels bytes/frame=$labels hash=$hash")
    }
    case("overview matches a full recount after resizing, changing parts and clearing grades") {
        val times = listOf(-0.1, 0.0, 0.5, 0.5, 1.0, 2.0)
        fun chart(length: Double) = Part(PartInfo("test", "summary", false, emptyList(), 0, "", null), length,
            times.map { Strike(it, listOf(Note(0, 1, 0.1))) }, emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        val grades = Show(times.size).grades
        grades[2] = Grade.GOOD
        for (part in listOf(chart(1.0), chart(2.0))) for (n in listOf(3, 7, 3)) {
            fun verify() {
                grades.prepare(part, n)
                val total = IntArray(n)
                val hits = IntArray(n)
                for (i in times.indices) {
                    val grade = grades[i] ?: continue
                    val k = (times[i] / part.length * n).toInt().coerceIn(0, n - 1)
                    total[k]++
                    if (grade.points > 0) hits[k]++
                }
                check(total.contentEquals(grades.total) && hits.contentEquals(grades.hits))
            }
            verify()
            for (grade in listOf(Grade.GREAT, Grade.GREAT, Grade.UNHEARD, Grade.WRONG, null, Grade.GOOD))
                for (i in times.indices) { grades[i] = grade; verify() }
            grades.fill(null)
            verify()
            check(grades.total.sum() == 0)
            grades.fill(Grade.GOOD)
            verify()
            check(grades.hits.sum() == times.size)
        }
    }
    case("chord candidates match full scan across block edges, loops and seeks") {
        val reference = DoubleArray(131)
        val times = JudgementTimes(reference.size)
        fun verify() {
            for (end in listOf(0, 1, 63, 64, 65, 128, 131)) {
                for (now in listOf(90.0, 1.2, -0.1, 0.0, 1.1999, 12.0, 89.0)) {
                    val actual = ArrayList<Int>()
                    times.recent(end, now) { actual.add(it) }
                    check(actual == (0 until end).filter { now - reference[it] < 1.2 })
                }
            }
        }
        verify()
        for (k in listOf(0, 63, 64, 127, 130)) {
            for (t in listOf(89.5, 10.9, -2.0)) {
                times[k] = t
                reference[k] = t
                verify()
            }
        }
    }
    case("dense lanes visit only the visible chart window across seeks") {
        class Counted<T>(private val items: List<T>) : AbstractList<T>() {
            var reads = 0
            override val size get() = items.size
            override fun get(index: Int): T { reads++; return items[index] }
        }
        val strikes = Counted(List(12_000) { Strike(it / 20.0, listOf(Note(it % 6, it % 12, 0.1))) })
        val beats = Counted(List(2400) { Beat(it / 4.0, if (it % 4 == 0) it / 4 else -1) })
        val part = Part(PartInfo("test", "synthetic", false, emptyList(), 0, "", null), 600.0,
            strikes, emptyList(), emptyList(), beats, emptyList(), emptyList(), emptyList())
        var hash = 0L
        val g = object : Blind() {
            override fun drawMany(mesh: Int, layout: IntArray, data: FloatArray, count: Int) {
                super.drawMany(mesh, layout, data, count)
                hash = hash * 1000003L + count
                for (i in 0 until count * layout.sum()) hash = hash * 1000003L + data[i].toRawBits()
            }
        }
        val road = LaneRoad(g, part, 1600, 900, Gear(g, Worn(), PICTURES, Look.STORM), Look.CLASSIC)
        // Isolate lane preparation from unrelated full-song effects and stage animation.
        road.plain = true; road.calm = true; road.show1 = "ripple"
        val show = Show(strikes.size)
        val times = doubleArrayOf(-0.1, 0.0, 299.95, 599.95, 601.0, 120.12, 0.05, 450.25)
        fun frame(i: Int) = road.draw(0, times[i % times.size], i / 60.0, show)
        repeat(32) { frame(it) }
        strikes.reads = 0; beats.reads = 0; hash = 0
        val bean = (java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean)
            ?.takeIf { it.isThreadAllocatedMemorySupported && it.isThreadAllocatedMemoryEnabled }
        val start = bean?.currentThreadAllocatedBytes ?: 0L
        repeat(160) { frame(it + 32) }
        val bytes = (bean?.currentThreadAllocatedBytes ?: 0L) - start
        println("        dense lanes reads/frame strikes=${strikes.reads / 160} beats=${beats.reads / 160} bytes=${bytes / 160} hash=$hash")
        check(strikes.reads < 160 * 400 && beats.reads < 160 * 60)
        road.show1 = null; road.calm = false
        show.streak = 50
        for (i in show.grades.indices) {
            show.at[i] = i / 20.0
            show.grades[i] = when (i % 5) {
                0 -> Grade.UNHEARD
                1 -> Grade.GREAT
                2 -> null
                else -> Grade.MISSED
            }
        }
        repeat(32) { frame(it) }
        strikes.reads = 0; beats.reads = 0; hash = 0
        val effectsStart = bean?.currentThreadAllocatedBytes ?: 0L
        repeat(160) { frame(it + 32) }
        val effectsBytes = (bean?.currentThreadAllocatedBytes ?: 0L) - effectsStart
        println("        dense effects reads/frame strikes=${strikes.reads / 160} beats=${beats.reads / 160} bytes=${effectsBytes / 160} hash=$hash")
        check(strikes.reads < 160 * 400 && beats.reads < 160 * 80)
        val mixed = Counted(strikes.mapIndexed { i, s ->
            if (i % 3 == 1) s.copy(notes = s.notes + Note((i + 1) % 6, 3, 0.1)) else s
        })
        road.part = Part(PartInfo("test", "mixed", false, emptyList(), 0, "", null), 600.0,
            mixed, emptyList(), emptyList(), beats, emptyList(), emptyList(), emptyList())
        // The first chord was settled long after its chart time. A time-only cutoff would lose it.
        show.at[1] = 299.9
        show.at[6001] = 299.85
        repeat(32) { frame(it) }
        mixed.reads = 0; hash = 0
        val clock = java.lang.management.ManagementFactory.getThreadMXBean()
        val cpu = clock.isCurrentThreadCpuTimeSupported && clock.isThreadCpuTimeEnabled
        val begin = if (cpu) clock.currentThreadCpuTime else 0L
        repeat(160) { frame(it + 32) }
        val ns = if (cpu) (clock.currentThreadCpuTime - begin) / 160 else -1L
        println("        mixed chords reads/frame=${mixed.reads / 160} cpuNs/frame=$ns hash=$hash")
        check(mixed.reads < 160 * 400)
        val screen = Screen(g, part, 1600, 900, Gear(g, Worn(), PICTURES, Look.STORM), neck = Screen.Neck.LANES)
        screen.road.plain = true
        fun picture(i: Int) {
            val index = ((i / 3) * 173) % strikes.size
            show.grades[index] = when (i % 3) { 0 -> Grade.GREAT; 1 -> Grade.WRONG; else -> null }
            screen.draw(times[i % times.size], i / 60.0, show)
        }
        repeat(32) { picture(it) }
        strikes.reads = 0; hash = 0
        val screenStart = bean?.currentThreadAllocatedBytes ?: 0L
        repeat(160) { picture(it + 32) }
        val screenBytes = (bean?.currentThreadAllocatedBytes ?: 0L) - screenStart
        println("        full screen reads/frame=${strikes.reads / 160} bytes=${screenBytes / 160} hash=$hash")
        check(strikes.reads < 160 * 400)
        // Exercise both the future density gradient and the dimmed past with no grades.
        show.grades.fill(null)
        show.streak = 0
        repeat(32) { screen.draw(times[it % times.size], it / 60.0, show) }
        hash = 0
        val emptyStart = bean?.currentThreadAllocatedBytes ?: 0L
        repeat(160) { screen.draw(times[it % times.size], (it + 32) / 60.0, show) }
        val emptyBytes = (bean?.currentThreadAllocatedBytes ?: 0L) - emptyStart
        println("        ungraded screen bytes=${emptyBytes / 160} hash=$hash")
    }
    case("low string is leftmost, high string rightmost") {
        same(0, Lanes.of(0)); same(5, Lanes.of(5))
        near(-5.0 / 6, Lanes.centre(0).toDouble(), 1e-6); near(5.0 / 6, Lanes.centre(5).toDouble(), 1e-6)
    }
    case("left-handed mirrors the neck") { same(5, Lanes.of(0, true)); same(0, Lanes.of(5, true)) }
    case("a seventh string has no lane") { fails<IllegalArgumentException> { Lanes.of(6) } }
}
