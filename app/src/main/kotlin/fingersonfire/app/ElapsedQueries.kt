package fingersonfire.app

import android.opengl.GLES30.*
import fingersonfire.game.GpuTimer

/** ES 3 core query entry points with GL_EXT_disjoint_timer_query targets.
 * Elapsed time is not a GPU utilization counter or a display timestamp. */
internal class ElapsedQueries private constructor(private val ids: IntArray) : GpuTimer.Queries {
    private val result = IntArray(1)
    val timer = GpuTimer(this)

    override fun start(slot: Int) = glBeginQuery(TIME_ELAPSED, ids[slot])
    override fun finish() = glEndQuery(TIME_ELAPSED)
    override fun ready(slot: Int): Boolean {
        result[0] = 0
        glGetQueryObjectuiv(ids[slot], GL_QUERY_RESULT_AVAILABLE, result, 0)
        return result[0] != 0
    }
    override fun elapsedNs(slot: Int): Long {
        result[0] = 0
        glGetQueryObjectuiv(ids[slot], GL_QUERY_RESULT, result, 0)
        return result[0].toLong() and 0xffff_ffffL
    }
    override fun disjoint(): Boolean {
        result[0] = 1
        glGetIntegerv(GPU_DISJOINT, result, 0)
        return result[0] != 0
    }
    fun close() = glDeleteQueries(ids.size, ids, 0)

    companion object {
        private const val TIME_ELAPSED = 0x88BF
        private const val COUNTER_BITS = 0x8864
        private const val GPU_DISJOINT = 0x8FBB

        fun open(): ElapsedQueries? {
            val n = IntArray(1)
            glGetIntegerv(GL_NUM_EXTENSIONS, n, 0)
            if ((0 until n[0]).none { glGetStringi(GL_EXTENSIONS, it) == "GL_EXT_disjoint_timer_query" }) return null
            n[0] = 0
            glGetQueryiv(TIME_ELAPSED, COUNTER_BITS, n, 0)
            if (n[0] < 32) return null
            val ids = IntArray(GpuTimer.SLOTS)
            glGenQueries(ids.size, ids, 0)
            if (ids.any { it == 0 }) {
                glDeleteQueries(ids.size, ids, 0)
                return null
            }
            return ElapsedQueries(ids)
        }
    }
}
