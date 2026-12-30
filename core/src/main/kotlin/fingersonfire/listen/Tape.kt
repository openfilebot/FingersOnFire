package fingersonfire.listen

/** The last few seconds of an input, by frame number. One thread writes; readers ask only for sound that is in. */
class Tape(val rate: Int, seconds: Double) {
    private val data = FloatArray((seconds * rate).toInt())

    /** Frames written so far. */
    @Volatile var end = 0L
        private set

    fun write(x: FloatArray, n: Int) {
        var at = (end % data.size).toInt()
        for (i in 0 until n) {
            data[at] = x[i]
            if (++at == data.size) at = 0
        }
        end += n
    }

    /** Copies [n] frames from [from]. False when they have not come in yet or are already gone. */
    fun read(from: Long, n: Int, into: FloatArray): Boolean {
        // A quarter of a second is left between a reader and the writer coming round.
        if (from + n > end || end > data.size && from < end - data.size + rate / 4) return false
        for (i in 0 until n) into[i] = if (from + i < 0) 0f else data[((from + i) % data.size).toInt()]
        return true
    }
}
