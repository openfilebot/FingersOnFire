package fingersonfire.test

import java.util.Random
import kotlin.math.*
import fingersonfire.audio.*
import fingersonfire.chart.Beat
import fingersonfire.time.SongClock

private const val RATE = 48_000

private class Rig(p: Pcm, beats: List<Beat> = emptyList()) {
    val clock = SongClock(RATE); val player = Player(Mix(listOf(p)), beats, clock); val out = ArrayList<Float>()
    private val b = FloatArray(2 * 192)
    fun run(seconds: Double) = repeat((seconds * RATE / 192).toInt()) { player.render(b, 192); for (i in 0 until 192) out += b[2 * i] }
}

/** Where sound begins after at least 60 ms without any. */
private fun starts(x: List<Float>, over: Float): List<Int> {
    val s = ArrayList<Int>(); var last = -99_999
    for (i in x.indices) if (abs(x[i]) > over) { if (i - last > RATE * 6 / 100) s += i; last = i }
    return s
}

val playerTest = suite("player") {
    case("resampling keeps a tone's pitch and level, and stays 80 dB clean") {
        for ((a, b) in listOf(44_100 to 48_000, 48_000 to 44_100)) for (hz in listOf(100.0, 1000.0, 12_000.0)) {
            val p = Pcm(a, ShortArray(2 * a) { (sin(2 * PI * hz * (it / 2) / a) * 16_000).roundToInt().toShort() }).at(b)
            same(b, p.frames); val e = (2000 until b - 2000).maxOf { abs(p.data[2 * it] - sin(2 * PI * hz * it / b) * 16_000) }
            same(true, 20 * log10(e / 16_000) < -80, "$hz Hz, $a to $b: ${20 * log10(e / 16_000)} dB")
        }
    }
    case("what is played is the song, to the sample") {
        val r = Random(6); val p = sound(4.0) { t -> 0.3 * sin(2 * PI * 333 * t) + 0.2 * (r.nextDouble() - 0.5) }
        val rig = Rig(p); rig.run(0.1); val from = rig.out.size; rig.player.play(1.5); rig.run(1.0)
        for (i in 300 until RATE / 2) near(p.data[2 * (72_000 + i)] / 32768.0, rig.out[from + i].toDouble(), 2e-4, "frame $i")
        near(1.5 + 1000.0 / RATE, rig.clock.at(from + 1000.0), 1e-9, "clock")
    }
    case("through seeks, speeds and loops, the clock says what is heard") {
        // A burst every half second, so every burst heard must have the clock at a half second.
        val r = Random(7)
        val p = sound(20.0) { t -> if (t % 0.5 < 0.02) 0.6 * exp(-(t % 0.5) * 300) * (if (r.nextBoolean()) 1 else -1) else 0.0 }
        val rig = Rig(p); val pl = rig.player
        pl.play(0.2); rig.run(2.0); pl.speed(0.5); rig.run(4.0); pl.loop(3.3, 4.7); rig.run(8.0); pl.speed(1.5); rig.run(4.0)
        pl.play(10.1); pl.endLoop(); rig.run(3.0); pl.speed(0.25); rig.run(5.0); pl.loop(2.05, 2.8); rig.run(7.0); pl.stop(); rig.run(0.5)
        pl.speed(1.0); pl.endLoop(); pl.play(6.1, lead = 1.0); rig.run(3.0)
        val s = starts(rig.out, 0.15f)
        same(true, s.size in 38..60, "bursts heard: ${s.size}")
        for (f in s) rig.clock.at(f.toDouble()).let { near(round(it * 2) / 2, it, 0.002, "burst at output ${f / RATE.toDouble()} s") }
    }
    case("the click is on the beat to the sample, at any speed and round a loop") {
        val beats = List(40) { Beat(1.0 + it * 0.4, if (it % 4 == 0) it / 4 else -1) }
        val rig = Rig(sound(20.0) { 0.0 }, beats); rig.player.clicking = true
        rig.player.play(1.9); rig.run(2.0); rig.player.speed(0.5); rig.player.loop(2.0, 4.8); rig.run(14.0)
        val s = starts(rig.out, 0.01f); same(true, s.size > 20, "clicks ${s.size}")
        for (f in s) ((rig.clock.at(f.toDouble()) - 1.0) / 0.4).let { near(round(it), it, 1.0 / RATE / 0.4, "click in beats") }
    }
    case("a quiet lead-in counts, then the song starts") {
        val rig = Rig(sound(5.0) { 0.5 * sin(2 * PI * 50 * it) }, List(8) { Beat(it * 0.5, if (it % 4 == 0) it / 4 else -1) })
        rig.player.play(0.0, lead = 2.0, quiet = true); rig.run(3.0)
        near(-2.0, rig.clock.at(0.0), 1e-9); near(0.0, rig.clock.at(96_000.0), 1e-9)
        same(4, starts(rig.out.subList(0, 95_000), 0.01f).size, "counts"); same(true, rig.out.subList(97_000, 98_000).maxOf { abs(it) } > 0.45, "song on time")
    }
    case("stopping and starting makes no click, and silence is never pure") {
        val rig = Rig(sound(9.0) { 0.5 * sin(2 * PI * 110 * it) }); rig.player.play(1.0); rig.run(0.5); rig.player.stop(); rig.run(0.5); rig.player.play(4.0); rig.run(0.5); rig.player.play(2.0); rig.run(0.5)
        same(true, (1 until rig.out.size).maxOf { abs(rig.out[it] - rig.out[it - 1]) } < 0.012, "largest jump")
        val quiet = rig.out.subList((0.6 * RATE).toInt(), (0.9 * RATE).toInt()); same(true, quiet.any { it != 0f }); same(true, quiet.all { abs(it) < 2e-6 })
    }
    case("stems follow their gains") {
        val a = sound(3.0) { 0.4 * sin(2 * PI * 200 * it) }; val b = sound(3.0) { 0.4 * sin(2 * PI * 300 * it) }
        val m = Mix(listOf(a, b)); m.gains[1] = 0f; val pl = Player(m, emptyList(), SongClock(RATE)); pl.play(0.0)
        val o = FloatArray(2 * RATE); pl.render(o, RATE)
        for (i in 1000 until RATE) near(a.data[2 * i] / 32768.0, o[2 * i].toDouble(), 2e-4)
    }
    case("an hour of random use: never silent by accident, never too loud, clock always in the song") {
        val r = Random(8); val p = sound(30.0) { 0.9 * sin(2 * PI * 90 * it) }; val clock = SongClock(RATE)
        val pl = Player(Mix(listOf(p)), List(60) { Beat(it * 0.5, -1) }, clock); val b = FloatArray(2 * 960); val wave = click(RATE, true); var f = 0L
        repeat(180_000) {
            if (r.nextInt(40) == 0) when (r.nextInt(8)) {
                0, 1 -> pl.play(r.nextDouble() * 28, r.nextDouble() * 2, r.nextBoolean()); 2 -> pl.stop(); 3 -> pl.speed(0.25 + r.nextDouble() * 1.25)
                4 -> (r.nextDouble() * 25).let { a -> pl.loop(a, a + 0.25 + r.nextDouble() * 4) }; 5 -> pl.endLoop(); 6 -> pl.clicking = r.nextBoolean(); else -> pl.sound(wave, 1f, r.nextFloat() * 2 - 1)
            }
            pl.render(b, 960); f += 960
            for (x in b) if (!(abs(x) <= 1f)) throw AssertionError("sample $x at block $it")
            clock.at(f - 1.0).let { t -> if (!(t >= -2.1 && t < 4000)) throw AssertionError("clock $t at block $it") }
        }
    }
}
