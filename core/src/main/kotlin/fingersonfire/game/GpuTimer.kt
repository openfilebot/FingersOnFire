package fingersonfire.game

/** A fixed ring of elapsed-time queries owned by one drawing context. Never wait for
 * the GPU or publish a delayed result into a different profile window. */
class GpuTimer(private val queries: Queries) {
    interface Queries {
        fun start(slot: Int)
        fun finish()
        fun ready(slot: Int): Boolean
        fun elapsedNs(slot: Int): Long
        fun disjoint(): Boolean
    }

    companion object { const val SLOTS = 4 }
    private val pending = BooleanArray(SLOTS)
    private val valid = BooleanArray(SLOTS)
    private var next = 0
    private var active = -1
    private var window: FrameProfile? = null
    private var before = 0

    fun begin(profile: FrameProfile) {
        if (window !== profile) {
            valid.fill(false)
            window = profile
        }
        val slot = next
        next = (slot + 1) % SLOTS
        if (pending[slot] && !queries.ready(slot)) return
        val ns = if (pending[slot] && valid[slot]) queries.elapsedNs(slot) else -1L
        // Reading the disjoint flag resets it. Reject all overlapping measurements.
        if (queries.disjoint()) valid.fill(false)
        if (valid[slot] && ns in 1L until 0xffff_ffffL) profile.gpuSample(ns)
        active = slot
        before = profile.count
        queries.start(slot)
    }

    fun end() {
        if (active < 0) return
        queries.finish()
        pending[active] = true
        valid[active] = window!!.count > before
        active = -1
    }
}
