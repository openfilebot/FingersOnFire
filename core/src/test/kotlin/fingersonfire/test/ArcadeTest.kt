package fingersonfire.test

import java.util.Random
import fingersonfire.chart.*
import fingersonfire.audio.GuitarSynth
import fingersonfire.audio.Pluck
import fingersonfire.game.Game
import fingersonfire.game.NightDrive
import fingersonfire.practice.Easier
import fingersonfire.rules.*

/** A run in numbers only: every note hit with the same chance, timed as well as [tight] says. Returns how far it came, from 0 to 1. */
private fun runThrough(a: Arcade, r: Random, hit: Double, tight: Double, goOn: Boolean = false): Double {
    val bars = a.part.beats.filter { it.bar >= 0 }.map { it.time }; var b = 0
    a.part.strikes.forEachIndexed { k, s ->
        if (s.notes.all { it.has(Tech.IGNORE) }) return@forEachIndexed
        while (b < bars.size && bars[b] <= s.time) { a.score.at(bars[b]); if (b + 1 < bars.size) a.score.bar(bars[b], bars[b + 1] - bars[b]); b++ }; a.score.at(s.time)
        a.add(Result(k, if (r.nextDouble() >= hit) Grade.MISSED else if (r.nextDouble() < tight) Grade.BLAZING else if (r.nextDouble() < 0.7) Grade.GREAT else Grade.GOOD, 0.0, null, null))
        if (a.energy.empty) { if (goOn) a.goOn() else return s.time / a.part.length }
    }
    return 1.0
}

val arcadeTest = suite("arcade") {
    val night by lazy { NightDrive.open(48_000).parts }
    fun parts(): List<Part> = night + (sample?.let { b -> val f = Feedpak.open(b); f.parts.filter { it.problem == null }.map { f.load(it) } } ?: emptyList())

    case("a perfect run makes exactly the most points there are, on every part and level, and earns gold (gate A1)") {
        var n = 0
        for (p in parts()) for (l in Level.entries) { val a = Arcade(Easier.of(p, l.share), l); same(1.0, runThrough(a, Random(1), 1.0, 1.0)); same(a.most, a.points, "${p.info.name} ${l.label}"); same(true, a.gold, "${p.info.name} ${l.label}: ${a.star}"); same(5f, a.star); n++ }
        println("        $n parts and levels")
    }
    case("energy: at the share that holds even about half come through, a little better nearly all, a little worse few (gate A2)") {
        val p = night[0]; val r = Random(4)
        for (l in Level.entries) { val part = Easier.of(p, l.share); val got = listOf(-0.12, 0.0, 0.12).map { d -> (1..400).count { runThrough(Arcade(part, l), r, l.even + d, 0.4) == 1.0 } / 4.0 }; println("        %-7s %4d strikes: %.0f %% come through at %.0f %% hits, %.0f at %.0f, %.0f at %.0f".format(l.label, part.strikes.size, got[0], 100 * (l.even - .12), got[1], 100 * l.even, got[2], 100 * (l.even + .12)))
            same(true, got[2] >= 93 && got[0] <= 45 && got[1] in 25.0..96.0, "$got") }
    }
    case("stars rise with skill, and no star is out of reach or free") {
        val r = Random(5)
        for (p in listOf(night[0], parts().last { !it.info.bass })) for (l in listOf(Level.EASY, Level.EXPERT)) { val part = Easier.of(p, l.share)
            val rows = listOf(0.6 to .2, 0.7 to .25, 0.8 to .3, 0.9 to .45, 0.95 to .55, 0.98 to .7, 1.0 to .8).map { (h, t) -> h to (1..200).map { Arcade(part, l, noFail = true).also { a -> runThrough(a, r, h, t) }.star.toInt() }.average() }
            println("        ${p.info.name} ${l.label}, ${part.strikes.size} strikes: " + rows.joinToString { (h, s) -> "%.0f %%: %.1f".format(h * 100, s) }); for (k in 1 until rows.size) same(true, rows[k].second >= rows[k - 1].second - 0.05) ; same(true, rows[0].second < 3.2 && rows.last().second == 5.0, "$rows") }
    }
    case("a fast run gone wrong drains no more than its share; nothing heard drains nothing; going on starts the points again") {
        val e = Energy(Level.EXPERT); repeat(30) { e.add(false, 10 + it * 0.05, false) }; near(0.6 - 0.2, e.now.toDouble(), 0.03, "1.5 seconds of misses"); val was = e.now; e.add(true, 20.0, false); val one = e.now - was; e.add(true, 20.1, true); near(2.0 * one, (e.now - was - one).toDouble(), 1e-5)
        val a = Arcade(night[0], Level.EXPERT); repeat(40) { a.add(Result(it, Grade.UNHEARD, null, null, null)) }; near(0.6, a.energy.now.toDouble(), 1e-6); same(0, a.judged); same(false, a.gold)
        val b = Arcade(night[0], Level.EXPERT); val said = ArrayList<String>(); for (k in 0 until 60) { b.add(Result(k, Grade.BLAZING, 0.0, null, null)); while (true) said += (b.next() ?: break).text }; println("        $said"); same(true, "25 IN A ROW" in said && "50 IN A ROW" in said && "*" in said); b.goOn(); same(0L, b.points); same(1, b.again); same(false, b.gold)
    }
    case("the table: house scores first, places, and what a player makes") {
        val t = Table.of(emptyList(), 100_000); same(3, t.size); same(true, t.all { it.house }); same(-1, Table.place(t, 0)); same(3, Table.place(t, 100)); same(0, Table.place(t, 50_000)); val mine = (1..7).map { Entry("ABC", it * 10_000L, 2, 80) }; val u = Table.of(mine, 100_000); same(5, u.size); same(listOf(70_000L, 60_000L, 50_000L, 45_000L, 40_000L), u.map { it.points }); same(-1, Table.place(u, 40_000)); same(4, Table.place(u, 40_001))
    }
}

val arcadeGameTest = suite("arcade game") {
    fun world(name: String, body: World.() -> Unit) = case(name) { if (sampleSound == null) return@case println("        (sample song not found: skipped)"); World().body() }
    fun World.enter(song: String = "song") { run(0.1); press("song $song"); press("arcade"); run(0.3); same(true, has("start"), "no lobby") }
    fun World.keys(seconds: Double, skip: (Int) -> Boolean = { false }, until: () -> Boolean = { false }): Boolean { var last = game.play?.now ?: 0.0; var n = (seconds * 120).toInt(); while (n-- > 0) { if (until()) return true; step(); val p = game.play ?: return until(); if (p.paused) { last = p.now; continue }; val t = p.songAt(frame.toDouble()); for ((k, s) in p.part.strikes.withIndex()) if (s.time > last && s.time <= t && !skip(k)) for (x in s.notes) if (!x.has(Tech.IGNORE)) game.strike(x.string, frame * 1_000_000_000 / rate); last = t }; return until() }

    world("a run with a guitar: called in, stars, three letters, and a place on the table that is still there tomorrow (gate A3)") {
        guitarist = SimPlayer(2, spreadMs = 12.0); enter(); press("level Hard"); run(0.2); println("        ${says("level Hard")}; ${says("row 0")}; ${says("row 3")}"); same(true, "house's own" in says("row 0")!!); press("start"); run(0.3); same(true, has("pause") || game.play != null); val calls = LinkedHashSet<String>()
        same(true, run(60.0) { game.play?.show?.run?.call?.let { calls += it }; has("result") }, "no result; energy ${game.play?.standing?.energy?.now}"); run(2.5); println("        ${says("result")}\n        said on the way: $calls"); same(true, "READY" in calls && "GO" in calls && calls.any { "IN A ROW" in it } && calls.any { it.startsWith("*") })
        same(true, "4 stars" in says("result")!! || "5 stars" in says("result")!!, says("result")!!); same(true, game.spelling); for (c in "zoe") game.type(c); run(0.1); same("Z", says("letter 0")!!.substringAfter("(").take(1)); game.type('\b'); game.type('x'); press("up 0"); run(0.1); same("A", says("letter 0")!!.substringAfter("(").take(1)); game.key(fingersonfire.ui.Go.UP); run(0.1); press("save"); run(0.1); same(false, game.spelling); same(true, says("row 0")!!.contains("AOX"), says("row 0")!!)
        press("leave"); run(0.3); same(true, says("row 0")!!.contains("AOX"), "the lobby's table: ${says("row 0")}"); val later = World(store = store); later.enter(); later.run(0.2); same(true, later.says("row 0")!!.contains("AOX"), "after a restart: ${later.says("row 0")}"); same(true, "chosen" in later.says("level Hard")!!); later.press("back"); later.press("back"); println("        " + later.says("arcade")); same(true, "Last time" in later.says("arcade")!!)
    }
    world("energy runs out: the song stops, a strum goes on from there with nothing, and ten seconds without one end it") {
        guitarist = SimPlayer(6, spreadMs = 12.0, fault = { k, s -> if (k % 5 == 0) s.notes else emptyList() }); enter("night-drive"); press("level Expert"); press("start"); same(true, run(40.0) { has("continue") }, "it never stopped: ${game.play?.standing?.energy?.now}"); val at = game.play!!.now; println("        stopped at %.1f s. %s".format(at, says("continue"))); same(true, game.play!!.paused)
        run(2.0); near(at, game.play!!.now, 0.01); hands += frame + 1000 to GuitarSynth(48_000, 5).render((0..5).map { Pluck(it * 0.004, it, Part.GUITAR[it].toDouble(), 0.8) }, 1.0); same(true, run(2.0) { !has("continue") }, "the strum was not heard"); same(1, game.play!!.standing!!.again); same(0L, game.play!!.standing!!.points); guitarist = SimPlayer(7, spreadMs = 12.0); run(5.0); same(true, game.play!!.now > at + 1 && game.play!!.standing!!.points > 0, "at ${game.play!!.now} after $at, ${game.play!!.standing!!.points} points")
        guitarist = SimPlayer(6, fault = { _, _ -> emptyList() }); same(true, run(30.0) { has("continue") }); same(true, run(12.0) { has("result") }, "it waited for ever"); run(1.0); println("        " + says("result")); same(true, "GAME OVER" in says("result")!! && " 0 stars" in says("result")!!); press("leave"); run(0.2); same(true, has("start"))
    }
    world("no fail: it goes on to the end, and stays off the table") {
        guitarist = SimPlayer(6, spreadMs = 12.0, fault = { k, s -> if (k % 4 == 0) s.notes else emptyList() }); enter(); press("no fail"); press("start"); same(true, run(60.0) { has("result") || has("continue") }); same(false, has("continue")); run(1.0); println("        " + says("result")); same(false, game.spelling); press("leave"); run(0.2); same(false, "\"points\"" in store.all["arcade"]!!, store.all["arcade"]!!)
    }
    world("by keys, with no input at all: the song still goes by, misses count, and the table is another") {
        cableReady = false; canHear = false; run(0.1); press("song night-drive"); press("arcade"); run(0.3); same(true, "chosen" in says("by keys")!!, says("by keys")!!); press("level Easy"); run(0.2); press("start"); same(true, keys(140.0) { has("result") }, "it never ended"); run(3.0); println("        " + says("result")); same(true, "5 stars" in says("result")!!); press("save"); press("leave"); run(0.2); same(true, "/keys\"" in store.all["arcade"]!! && "/guitar\"" !in store.all["arcade"]!!); press("by guitar"); run(0.2); same(true, "house's own" in says("row 0")!!); press("by keys"); run(0.1)
        press("start"); same(true, run(60.0) { has("continue") }, "not playing at all cost nothing"); press("over"); run(1.0); same(true, "GAME OVER" in says("result")!!); press("leave"); press("learn"); press("play"); same(true, run(140.0) { has("result") || has("news") }, "a song without any input never ends")
    }
    world("pause, start over, leave; and from the result to practice at the coach's place") {
        guitarist = SimPlayer(3, spreadMs = 14.0, fault = { k, s -> if (s.time in 14.0..20.0 && k % 2 == 0) s.notes.map { it.copy(fret = it.fret + 1, slideTo = -1, slideOff = -1) } else s.notes }); enter(); press("level Expert"); press("start"); run(8.0); game.quick(Game.Quick.STOP_AND_GO); run(0.3); same(true, has("go on")); val at = game.play!!.now; run(3.0); near(at, game.play!!.now, 0.01); press("go on"); run(3.0); same(true, game.play!!.now > at, "at ${game.play!!.now} after a pause at $at"); game.quick(Game.Quick.STOP_AND_GO); run(0.2); val far = game.play!!.now; press("again"); run(0.5); same(true, game.play!!.now < far - 5 && game.play!!.standing!!.points == 0L, "at ${game.play!!.now} after $far, with ${game.play!!.standing!!.points} points")
        same(true, run(60.0) { has("result") }, "no result"); run(1.0); println("        " + says("result")); if (has("follow")) { println("        " + says("follow")); press("follow"); run(1.0); same(null, game.play!!.standing); same(true, has("wait"), "practice"); press("leave") } else press("leave"); run(0.2); same(true, has("start"))
    }
    world("a song in another tuning is tuned first, and only for a guitar") {
        source.six = true; source.tuning = fingersonfire.explore.Words.TUNINGS.getValue("Drop D"); enter(); println("        " + says("song")); same(true, "Drop D" in says("song")!!); press("level Expert"); press("start"); run(0.3); same(true, has("tune now")); press("back"); run(0.2); same(true, has("start"), "back to the lobby"); press("by keys"); press("start"); run(0.5); same(true, game.play != null)
    }
}
