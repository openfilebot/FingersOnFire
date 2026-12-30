package fingersonfire.test

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt
import fingersonfire.audio.*

/** Reads and writes headerless 16-bit stereo, as ffmpeg's s16le. */
fun readRaw(f: File, rate: Int): Pcm {
    val b = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
    return Pcm(rate, ShortArray(b.remaining()).also { b.get(it) })
}

fun writeRaw(f: File, p: Pcm) {
    val b = ByteBuffer.allocate(p.data.size * 2).order(ByteOrder.LITTLE_ENDIAN)
    b.asShortBuffer().put(p.data); f.writeBytes(b.array())
}

/** stretch <in.raw> <rate> <out-folder>: slows a real song and compares its attacks with where they belong. */
fun stretchTool(args: List<String>) {
    val rate = args[1].toInt(); val song = readRaw(File(args[0]), rate)
    println("%.1f s, %d attacks".format(song.seconds, song.attacks.size))
    for (speed in listOf(1.0, 0.75, 0.5, 0.25)) {
        val s = Stretcher(song, { it.toDouble() / rate * speed })
        val hops = (song.frames / speed / Stretcher.HOP).toInt()
        val out = ShortArray(hops * Stretcher.HOP * 2); val b = FloatArray(Stretcher.HOP * 2)
        val t0 = System.nanoTime()
        for (h in 0 until hops) { s.next(b); for (i in b.indices) out[h * b.size + i] = (b[i] * 32767).roundToInt().coerceIn(-32768, 32767).toShort() }
        val took = (System.nanoTime() - t0) / 1e9
        val slow = Pcm(rate, out); writeRaw(File(args[2], "x${(speed * 100).toInt()}.raw"), slow)
        val want = song.attacks.map { it / speed / rate * 1000 }; val got = slow.attacks.map { it * 1000.0 / rate }
        val off = want.mapNotNull { w -> got.minOfOrNull { abs(it - w) } }.sorted()
        val extra = got.count { g -> want.none { abs(it - g) < 10 } }
        println("speed %.2f: %d%% of attacks within 3 ms, %d%% within 10 ms, median %.2f ms, %d extra; %.0f times faster than playing".format(
            speed, off.count { it <= 3 } * 100 / off.size, off.count { it <= 10 } * 100 / off.size, off[off.size / 2], extra, slow.seconds / took))
        // The direct question: is the sound at each attack the original's, at the right moment?
        val n = rate / 60; val lag = rate / 100
        val match = song.attacks.filter { it > lag && it + n + lag < song.frames && it / speed + n + lag < slow.frames }.map { a ->
            fun x(p: Pcm, i: Int) = (p.data[2 * i] + p.data[2 * i + 1]).toDouble()
            val at = (a / speed).roundToInt(); var best = -1.0; var where = 0
            for (d in -lag..lag) {
                var xy = 0.0; var xx = 0.0; var yy = 0.0
                for (i in -32 until n) { val u = x(song, a + i); val v = x(slow, at + d + i); xy += u * v; xx += u * u; yy += v * v }
                val r = xy / kotlin.math.sqrt(xx * yy + 1.0); if (r > best) { best = r; where = d }
            }
            best to where * 1000.0 / rate
        }
        val alike = match.map { it.first }.sorted()
        println("           waveform at attacks: median likeness %.3f, lowest tenth %.3f; %d%% within 1 ms of their time".format(
            alike[alike.size / 2], alike[alike.size / 10], match.count { abs(it.second) <= 1 } * 100 / match.size))
        fun level(p: Pcm) = kotlin.math.sqrt(p.data.sumOf { (it / 32768.0) * (it / 32768.0) } / p.data.size)
        println("           level %.2f dB from the original".format(20 * kotlin.math.log10(level(slow) / level(song))))
    }
}
