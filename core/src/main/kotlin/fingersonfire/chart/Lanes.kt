package fingersonfire.chart

/** The highway's six lanes. Charts number strings from 0, the lowest-pitched string. */
object Lanes {
    const val COUNT = 6

    /** Lane of a string, 0 at the left edge: low string left, high string right. */
    fun of(string: Int, leftHanded: Boolean = false): Int {
        require(string in 0 until COUNT) { "string $string has no lane" }
        return if (leftHanded) COUNT - 1 - string else string
    }

    /** Centre of a lane across the neck, from -1 at the left edge to 1 at the right. */
    fun centre(lane: Int): Float = (2f * lane + 1f) / COUNT - 1f
}
