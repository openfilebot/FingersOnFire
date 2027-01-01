package fingersonfire.test

import java.util.Random
import kotlin.math.*
import fingersonfire.audio.*

private const val RATE = 48_000

fun sound(seconds: Double, f: (Double) -> Double): Pcm {
    val n = (seconds * RATE).toInt()
    return Pcm(RATE, ShortArray(n * 2) { (f((it / 2).toDouble() / RATE) * 32767).roundToInt().coerceIn(-32768, 32767).toShort() })
}

fun render(p: Pcm, seconds: Double, pitch: Double = 1.0, route: Route): FloatArray {
    val s = Stretcher(p, route, pitch)
    val hops = ceil(seconds * RATE / Stretcher.HOP).toInt()
    val out = FloatArray(hops * Stretcher.HOP)
    val b = FloatArray(Stretcher.HOP * 2)
    for (h in 0 until hops) { s.next(b); for (i in 0 until Stretcher.HOP) out[h * Stretcher.HOP + i] = b[2 * i] }
    return out
}

/** Level and phase of a frequency in part of a signal. */
private fun tone(x: FloatArray, from: Int, n: Int, hz: Double): Pair<Double, Double> {
    var re = 0.0; var im = 0.0; var w = 0.0
    for (i in 0 until n) {
        val h = 0.5 - 0.5 * cos(2 * PI * (i + 0.5) / n); val a = 2 * PI * hz * (from + i) / RATE
        re += x[from + i] * cos(a) * h; im -= x[from + i] * sin(a) * h; w += h
    }
    return 2 * hypot(re, im) / w to atan2(im, re)
}

private fun cents(x: FloatArray, hz: Double): Double {
    val n = 9600; var turn = 0.0; var count = 0
    var last = tone(x, 24_000, n, hz).second
    for (from in 24_000 + 1200 until x.size - n step 1200) {
        val p = tone(x, from, n, hz).second
        turn += (p - last).let { it - 2 * PI * round(it / (2 * PI)) }; last = p; count++
    }
    return 1200 * log2(1 + turn / (2 * PI) / (count * 1200.0 / RATE) / hz)
}

private fun referenceWindow(fft: Fft, samples: FloatArray, start: Int, window: FloatArray,
                            re: FloatArray, im: FloatArray): Float {
    var energy = 0f
    for (i in 0 until fft.size) {
        val v = samples[(start + i) % fft.size]
        energy += v * v
        re[i] = v * window[i]
        im[i] = 0f
    }
    fft.forward(re, im)
    return energy
}

/** Detector at 48 kHz. Alternate order to limit warmup bias. */
fun fftBench() {
    val clock = java.lang.management.ManagementFactory.getThreadMXBean()
    if (!clock.isCurrentThreadCpuTimeSupported || !clock.isThreadCpuTimeEnabled) {
        println("Thread CPU time unavailable")
        return
    }
    val fft = Fft(1024)
    val random = Random(33)
    val inputs = Array(32) { FloatArray(1024) { random.nextFloat() - 0.5f } }
    val window = FloatArray(1024) { (0.5 - 0.5 * cos(2 * PI * it / 1024)).toFloat() }
    val re = FloatArray(1024); val im = FloatArray(1024)
    var expected: Long? = null
    fun measure(prefix: Boolean): Long {
        var hash = 0L
        val start = clock.currentThreadCpuTime
        repeat(2048) { i ->
            val samples = inputs[i % inputs.size]
            val at = i * 128 % 1024
            val energy = if (prefix) fft.windowPrefix(samples, at, window, re, im, 130)
                else referenceWindow(fft, samples, at, window, re, im)
            hash = hash * 31 + energy.toRawBits()
            hash = hash * 31 + re[i % 130].toRawBits()
        }
        val elapsed = clock.currentThreadCpuTime - start
        check(expected == null || expected == hash)
        expected = hash
        return elapsed / 2048
    }
    repeat(4) { measure(false); measure(true) }
    val full = LongArray(10); val partial = LongArray(10)
    repeat(10) { i ->
        if (i % 2 == 0) { full[i] = measure(false); partial[i] = measure(true) }
        else { partial[i] = measure(true); full[i] = measure(false) }
    }
    println("host CPU ns/transform full=${full.toList()} prefix=${partial.toList()} hash=$expected")
    val note = Fft(16384)
    val sound = FloatArray(4080) { random.nextFloat() - 0.5f }
    val taper = FloatArray(sound.size) { random.nextFloat() }
    val x = FloatArray(note.size); val y = FloatArray(note.size)
    fun batch(prefix: Boolean): Long {
        var sum = 0L
        val begin = clock.currentThreadCpuTime
        repeat(128) { i ->
            if (prefix) note.paddedPrefix(sound, taper, x, y, 516)
            else fullNote(note, sound, taper, x, y)
            sum = sum * 31 + x[i].toRawBits() + y[i].toRawBits()
        }
        val ns = (clock.currentThreadCpuTime - begin) / 128
        check(sum == expected)
        return ns
    }
    fullNote(note, sound, taper, x, y)
    expected = (0 until 128).fold(0L) { sum, i -> sum * 31 + x[i].toRawBits() + y[i].toRawBits() }
    repeat(4) { batch(false); batch(true) }
    repeat(10) { i ->
        if (i % 2 == 0) { full[i] = batch(false); partial[i] = batch(true) }
        else { partial[i] = batch(true); full[i] = batch(false) }
    }
    println("host note ns/transform full=${full.toList()} padded=${partial.toList()} hash=$expected")
}

private fun fullNote(fft: Fft, sound: FloatArray, window: FloatArray, re: FloatArray, im: FloatArray) {
    re.fill(0f); im.fill(0f)
    for (i in sound.indices) re[i] = sound[i] * window[i]
    fft.forward(re, im)
}

val stretchTest = suite("stretch") {
    case("FFT four-point real stage preserves cancellation and signed zeros") {
        val fft = Fft(4)
        val values = floatArrayOf(0f, -0f, 1f, -1f)
        val window = FloatArray(4) { 1f }
        val re = FloatArray(4); val im = FloatArray(4)
        repeat(256) { pattern ->
            val input = FloatArray(4) { values[(pattern ushr (2 * it)) and 3] }
            val x = input.copyOf(); val y = FloatArray(4)
            fft.forward(x, y)
            fft.windowPrefix(input, 0, window, re, im, 4)
            for (i in 0..3) {
                same(x[i].toRawBits(), re[i].toRawBits())
                same(y[i].toRawBits(), im[i].toRawBits())
            }
        }
    }
    case("FFT padded note bins match full transform across changing cutoffs") {
        val fft = Fft(16384)
        val random = Random(821)
        val x = FloatArray(fft.size); val y = FloatArray(fft.size)
        val re = FloatArray(fft.size) { Float.NaN }; val im = re.copyOf()
        for (rate in listOf(22050, 44100, 48000, 96000)) for (seconds in listOf(0.085, 0.130)) {
            val sound = FloatArray((seconds * rate).roundToInt()) { random.nextFloat() - 0.5f }
            val window = FloatArray(sound.size) { random.nextFloat() }
            for (bins in listOf(8192, 516, 1, 1026, 8190)) {
                if (bins == 8190) sound.fill(-0f)
                fullNote(fft, sound, window, x, y)
                fft.paddedPrefix(sound, window, re, im, bins)
                for (i in 0 until bins) {
                    check(x[i].toRawBits() == re[i].toRawBits() && y[i].toRawBits() == im[i].toRawBits())
                }
            }
        }
    }
    case("FFT prefix matches full transform bit for bit across detector rates") {
        val random = Random(457)
        for (n in listOf(2, 4, 8, 64, 1024, 16384)) {
            val fft = Fft(n)
            val widths = listOf(1, n / 2, n / 2 + 1, n) +
                listOf(22050, 44100, 48000, 96000).map { min(n / 2, 6000 * n / it + 2) }
            for (width in widths) repeat(6) { pass ->
                val samples = FloatArray(n) { random.nextFloat() - 0.5f }
                if (pass == 4) samples.fill(0f)
                if (pass == 5) for (i in samples.indices) samples[i] = if (i < n / 2) 0f else -0f
                val window = FloatArray(n) { random.nextFloat() }
                val start = when (pass) { 0 -> 0; 1 -> n - 1; else -> random.nextInt(n) }
                val x = FloatArray(n); val y = FloatArray(n)
                val re = FloatArray(n); val im = FloatArray(n) { Float.NaN }
                val expected = referenceWindow(fft, samples, start, window, x, y)
                val energy = fft.windowPrefix(samples, start, window, re, im, width)
                check(expected.toRawBits() == energy.toRawBits())
                for (i in 0 until width) {
                    check(x[i].toRawBits() == re[i].toRawBits() && y[i].toRawBits() == im[i].toRawBits())
                }
            }
        }
    }
    case("FFT equals the definition, and comes back") {
        val r = Random(3); val n = 64; val x = FloatArray(n) { r.nextFloat() - 0.5f }; val y = FloatArray(n) { r.nextFloat() - 0.5f }
        val re = x.clone(); val im = y.clone(); val f = Fft(n); f.forward(re, im)
        for (k in 0 until n) {
            var a = 0.0; var b = 0.0
            for (i in 0 until n) { val t = -2 * PI * k * i / n; a += x[i] * cos(t) - y[i] * sin(t); b += x[i] * sin(t) + y[i] * cos(t) }
            near(a, re[k].toDouble(), 1e-4); near(b, im[k].toDouble(), 1e-4)
        }
        f.inverse(re, im); for (i in 0 until n) near(x[i].toDouble(), re[i].toDouble(), 1e-5)
    }
    case("at normal speed the sound is untouched, attacks included") {
        val r = Random(4)
        val p = sound(3.0) { t -> 0.3 * sin(2 * PI * 220 * t) + 0.5 * exp(-(t % 0.5) * 60) * (r.nextDouble() - 0.5) }
        val out = render(p, 2.5) { it.toDouble() / RATE }
        near(0.0, out.indices.maxOf { abs(out[it] - p.data[2 * it] / 32768.0) }, 2e-4, "largest difference")
    }
    case("pitch within 5 cents and level within 1 dB, 25 % to 150 % (the M2 gate)") {
        for (hz in listOf(41.2, 82.41, 440.0, 1318.5)) for (speed in listOf(0.25, 0.5, 0.8, 1.25, 1.5)) {
            val out = render(sound(8.0) { 0.5 * sin(2 * PI * hz * it) }, 4.0) { it.toDouble() / RATE * speed + 0.5 }
            near(0.0, cents(out, hz), 5.0, "$hz Hz at $speed: cents")
            for (from in 24_000 until out.size - 9600 step 4800)
                near(0.0, 20 * log10(tone(out, from, 9600, hz).first / 0.5), 1.0, "$hz Hz at $speed: dB")
        }
    }
    case("a chord keeps the balance of its notes") {
        val notes = listOf(110.0, 164.8, 220.0, 277.2, 329.6)
        val out = render(sound(6.0) { t -> notes.sumOf { 0.12 * sin(2 * PI * it * t) } }, 4.0) { it.toDouble() / RATE * 0.5 + 0.5 }
        for (hz in notes) for (from in 24_000 until out.size - 24_000 step 9600)
            near(0.0, 20 * log10(tone(out, from, 24_000, hz).first / 0.12), 1.5, "$hz Hz: dB")
    }
    case("each attack is heard once, within 2 ms of its time") {
        val r = Random(5)
        val p = sound(9.0) { t -> 0.2 * sin(2 * PI * 196 * t) + if (t % 0.5 < 0.03 && t > 0.4) 0.7 * exp(-(t % 0.5) * 300) * (r.nextDouble() * 2 - 1) else 0.0 }
        same(17, p.attacks.size, "attacks found")
        for (speed in listOf(0.25, 0.5, 0.75, 1.0, 1.5)) {
            val out = render(p, 5.0) { it.toDouble() / RATE * speed }
            // The bursts are the only sound with any treble.
            val edge = FloatArray(out.size); for (i in 2 until out.size) edge[i] = abs(out[i] - 2 * out[i - 1] + out[i - 2])
            fun loud(a: Double, b: Double) = (max(0, (a * RATE).toInt())..min(edge.size - 1, (b * RATE).toInt())).maxOf { edge[it] }
            var k = 1
            while (k * 0.5 / speed < 4.8) {
                val at = k * 0.5 / speed; val top = loud(at, at + 0.006)
                val first = ((at - 0.02) * RATE).toInt().let { s -> (s until edge.size).first { edge[it] > 0.3f * top } } / RATE.toDouble()
                near(at, first, 0.002, "attack $k at speed $speed")
                same(true, loud(at - 0.06, at - 0.003) < 0.1 * top, "quiet before attack $k at $speed: ${loud(at - 0.06, at - 0.003) / top}")
                same(true, loud(at + 0.02, at + 0.08) < 0.1 * top, "no second attack after $k at $speed: ${loud(at + 0.02, at + 0.08) / top}")
                k++
            }
        }
    }
    case("moved up and down: pitch within 5 cents, level within 1 dB, attacks within 2 ms, once each (gate T1)") {
        for (by in listOf(-5, -2, -1, 1, 2, 5)) for (speed in listOf(0.5, 1.0)) for (hz in listOf(55.0, 440.0, 1318.5)) {
            val up = 2.0.pow(by / 12.0); val out = render(sound(8.0) { 0.5 * sin(2 * PI * hz * it) }, 4.0, up) { it.toDouble() / RATE * speed + 0.5 }
            near(0.0, cents(out, hz * up), 5.0, "$hz Hz moved $by at $speed: cents")
            for (from in 24_000 until out.size - 9600 step 4800) near(0.0, 20 * log10(tone(out, from, 9600, hz * up).first / 0.5), 1.0, "$hz Hz moved $by at $speed: dB")
        }
        val r = Random(5); val p = sound(9.0) { t -> 0.2 * sin(2 * PI * 196 * t) + if (t % 0.5 < 0.03 && t > 0.4) 0.7 * exp(-(t % 0.5) * 300) * (r.nextDouble() * 2 - 1) else 0.0 }; var worst = 0.0
        for (by in listOf(-5, -1, 1, 5)) for (speed in listOf(0.5, 1.0)) {
            val out = render(p, 5.0, 2.0.pow(by / 12.0)) { it.toDouble() / RATE * speed }; val edge = FloatArray(out.size); for (i in 2 until out.size) edge[i] = abs(out[i] - 2 * out[i - 1] + out[i - 2])
            fun loud(a: Double, b: Double) = (max(0, (a * RATE).toInt())..min(edge.size - 1, (b * RATE).toInt())).maxOf { edge[it] }
            var k = 1
            while (k * 0.5 / speed < 4.8) {
                val at = k * 0.5 / speed; val top = loud(at, at + 0.006); val first = ((at - 0.02) * RATE).toInt().let { s -> (s until edge.size).first { edge[it] > 0.3f * top } } / RATE.toDouble()
                worst = max(worst, abs(at - first)); near(at, first, 0.002, "attack $k moved $by at speed $speed"); same(true, loud(at + 0.03, at + 0.08) < 0.12 * top, "a second attack after $k moved $by at $speed: ${loud(at + 0.03, at + 0.08) / top}"); k++
            }
        }
        println("        attacks at most %.2f ms off".format(worst * 1000))
    }
    case("a loop joins without a click") {
        val p = sound(6.0) { 0.5 * sin(2 * PI * 146.83 * it) }
        for (speed in listOf(0.5, 1.0)) {
            val len = 1.237
            val out = render(p, 6.0) { 1.0 + (it.toDouble() / RATE * speed) % len }
            fun bend(a: Int, b: Int) = (a until b).maxOf { abs(out[it] - 2 * out[it - 1] + out[it - 2]) }
            val steady = bend(5000, 20_000)
            for (k in 1..2) (k * len / speed * RATE).toInt().let { if (it + 3000 < out.size) same(true, bend(it - 3000, it + 3000) < 2 * steady, "join $k at $speed: ${bend(it - 3000, it + 3000) / steady}") }
        }
    }
}
