package fingersonfire.game

import fingersonfire.audio.Mix

/** Read the prepared recording directly, without seeking the player or owning a second song clock. */
internal class SongPreview {
    private class Clip(val mix: Mix, val start: Int, val gain: Float) {
        val end = minOf(mix.frames, start + 30 * mix.rate)
        val fade = (mix.rate / 5).coerceIn(1, maxOf(1, (end - start) / 3))
        var cursor = start // speaker thread only
    }

    @Volatile private var clip: Clip? = null

    fun stop() { if (clip != null) clip = null }

    fun select(song: Opened, level: Float) {
        if (!song.ready || level <= 0f) return stop()
        val mix = song.mix
        val gain = level.coerceAtMost(1f) * 0.5f / 32768f
        val current = clip
        if (current?.mix === mix && current.gain == gain) return
        if (mix.frames == 0) return stop()
        // Skip a long silent count-in, leaving a little room before the first note.
        val first = song.parts.minOfOrNull { it.strikes.firstOrNull()?.time ?: Double.MAX_VALUE } ?: 0.0
        val start = ((first - 0.5) * mix.rate).toInt().coerceIn(0, maxOf(0, mix.frames - 5 * mix.rate))
        clip = Clip(mix, start, gain)
    }

    fun render(out: FloatArray, frames: Int) {
        val c = clip ?: return
        val mix = c.mix
        for (i in 0 until frames) {
            val f = c.cursor
            var left = 0f
            var right = 0f
            for (k in mix.stems.indices) {
                val stem = mix.stems[k]
                if (f >= stem.frames) continue
                left += stem.data[2 * f] * mix.gains[k]
                right += stem.data[2 * f + 1] * mix.gains[k]
            }
            val volume = c.gain * minOf(c.fade, f - c.start + 1, c.end - f) / c.fade
            out[2 * i] = (out[2 * i] + left * volume).coerceIn(-1f, 1f)
            out[2 * i + 1] = (out[2 * i + 1] + right * volume).coerceIn(-1f, 1f)
            c.cursor = if (f + 1 == c.end) c.start else f + 1
        }
    }
}
