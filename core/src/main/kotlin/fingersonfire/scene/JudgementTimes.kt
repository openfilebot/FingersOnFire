package fingersonfire.scene

/** Drawing-thread timestamps. A loop may overwrite a time with an earlier one:
 * a stale upper bound costs a block scan but never hides a live chord. */
class JudgementTimes(size: Int) {
    private val times = DoubleArray(size)
    private val latest = DoubleArray((size + 63) ushr 6)

    operator fun get(k: Int) = times[k]
    operator fun set(k: Int, time: Double) {
        times[k] = time
        val block = k ushr 6
        if (time > latest[block]) latest[block] = time
    }

    /** Keep chart order and the original strict age comparison, even after a seek. */
    internal inline fun recent(end: Int, now: Double, visit: (Int) -> Unit) {
        var start = 0
        while (start < end) {
            if (now - latest[start ushr 6] < 1.2) {
                for (k in start until minOf(end, start + 64))
                    if (now - times[k] < 1.2) visit(k)
            }
            start += 64
        }
    }
}
