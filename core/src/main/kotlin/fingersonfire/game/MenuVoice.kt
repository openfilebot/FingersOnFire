package fingersonfire.game

/** One replaceable voice. Decode at game creation; only the speaker thread advances the cursor. */
internal class MenuVoice(host: Host) {
    private fun decode(bytes: ByteArray, rate: Int): FloatArray {
        val count = bytes.size / 2
        fun sample(i: Int) = ((bytes[2 * i].toInt() and 255) + bytes[2 * i + 1] * 256) / 32768f
        return FloatArray((count.toLong() * rate / 48000).toInt()) { i ->
            val position = i * 48000.0 / rate
            val k = position.toInt()
            val a = sample(k)
            a + (sample(minOf(k + 1, count - 1)) - a) * (position - k).toFloat()
        }
    }

    val enter = decode(host.menuSound("enter"), host.rate)
    val back = decode(host.menuSound("back"), host.rate)
    val refused = decode(host.menuSound("refused"), host.rate)
    private class Stroke(val wave: FloatArray, val gain: Float, var cursor: Int = 0)
    @Volatile private var stroke: Stroke? = null

    fun play(wave: FloatArray, level: Float) {
        stroke = if (level > 0f && wave.isNotEmpty()) Stroke(wave, level.coerceAtMost(1f) * 0.65f) else null
    }

    fun stop() { stroke = null }

    fun mix(out: FloatArray, frames: Int) {
        val s = stroke ?: return
        for (i in 0 until minOf(frames, s.wave.size - s.cursor)) {
            val x = s.wave[s.cursor++] * s.gain
            out[2 * i] = (out[2 * i] + x).coerceIn(-1f, 1f)
            out[2 * i + 1] = (out[2 * i + 1] + x).coerceIn(-1f, 1f)
        }
    }
}
