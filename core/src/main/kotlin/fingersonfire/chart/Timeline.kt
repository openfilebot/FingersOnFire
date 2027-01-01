package fingersonfire.chart

import java.util.function.ToDoubleFunction

/** Last matching chart entry, including ties. Chart lists are replaced, not edited, on part changes. */
internal class Timeline<T>(private val time: ToDoubleFunction<T>) {
    private var checked: List<T>? = null
    private var ordered = false

    fun at(entries: List<T>, now: Double): T? {
        if (checked !== entries) {
            var previous = Double.NEGATIVE_INFINITY
            ordered = entries.all {
                val next = time.applyAsDouble(it)
                val sorted = previous <= next
                previous = next
                sorted
            }
            checked = entries
        }
        if (!ordered) return entries.lastOrNull { time.applyAsDouble(it) <= now }
        var lo = 0
        var hi = entries.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (time.applyAsDouble(entries[mid]) <= now) lo = mid + 1 else hi = mid
        }
        return if (lo == 0) null else entries[lo - 1]
    }
}
