package fingersonfire.time

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLongArray

/**
 * Where the song is at each output frame. The mixer notes a new stretch whenever playback starts, stops,
 * jumps, loops or changes speed. Because the frame of each change is known exactly, a note struck just
 * after a loop comes round is judged against the right pass.
 *
 * The audio thread writes and never waits or allocates. Any thread may read.
 */
class SongClock(private val sampleRate: Int) {
    private val seq = AtomicInteger()
    private val cells = AtomicLongArray(SIZE * 3)
    private val count = AtomicInteger()

    /** From output [frame] on, the song is at [song] seconds and moves at [speed] (0 while stopped). */
    fun change(frame: Long, song: Double, speed: Double) {
        val n = count.get()
        val at = (n and (SIZE - 1)) * 3
        seq.incrementAndGet()
        cells.set(at, frame)
        cells.set(at + 1, song.toRawBits())
        cells.set(at + 2, speed.toRawBits())
        count.set(n + 1)
        seq.incrementAndGet()
    }

    /** How many changes there have been. */
    val changes: Int get() = count.get()

    /** Change number [n], counted from 0: its frame, song time and speed. Null when it is long gone. */
    fun change(n: Int): Triple<Long, Double, Double>? {
        val before = count.get()
        if (n < 0 || n >= before || n <= before - SIZE) return null
        val at = (n and (SIZE - 1)) * 3
        val v = Triple(cells.get(at), Double.fromBits(cells.get(at + 1)), Double.fromBits(cells.get(at + 2)))
        return if (count.get() < n + SIZE) v else null
    }

    /** Song time in seconds heard at an output frame. */
    fun at(frame: Double): Double {
        while (true) {
            val before = seq.get()
            if (before and 1 == 0) {
                val v = find(frame)
                if (seq.get() == before) return v
            }
            Thread.onSpinWait()
        }
    }

    private fun find(frame: Double): Double {
        val n = count.get()
        if (n == 0) return 0.0
        val oldest = (n - SIZE).coerceAtLeast(0)
        var k = n - 1
        while (k > oldest && cells.get((k and (SIZE - 1)) * 3) > frame) k--
        val at = (k and (SIZE - 1)) * 3
        val from = cells.get(at)
        val song = Double.fromBits(cells.get(at + 1))
        val speed = Double.fromBits(cells.get(at + 2))
        return song + (frame - from).coerceAtLeast(0.0) / sampleRate * speed
    }

    private companion object { const val SIZE = 64 }
}
