package fingersonfire.game

/** Drawing-thread only. No per-frame samples allocated; publish only after detaching from Game. */
class FrameProfile(val capacity: Int, private val refreshHz: Float = 60f, gpuEnabled: Boolean = false) {
    private val gpu = if (gpuEnabled) LongArray(capacity) else null
    private var gpuCount = 0

    internal fun gpuSample(ns: Long) {
        if (gpu != null && gpuCount < capacity) gpu[gpuCount++] = ns
    }
    private val update = LongArray(capacity)
    private val draw = LongArray(capacity)
    private val prep = LongArray(capacity)
    private val remaining = LongArray(capacity)
    private var preparedFrames = 0
    private val frame = LongArray(capacity)
    private val cpu = LongArray(capacity)
    private val swap = LongArray(capacity)
    private val callbackGap = LongArray(capacity)
    private val targetGap = LongArray(capacity)
    private val longGap = (1.5e9 / refreshHz).toLong()
    private var previousCallback = 0L
    private var previousTarget = 0L
    private var hasPrevious = false
    private var gapCount = 0
    private var longCallbacks = 0
    private var longTargets = 0
    private var lateEntry = 0
    private var lateDraw = 0
    private var lateSwap = 0
    private var start = 0L
    private var boundary = 0L
    private var drawing = false
    var count = 0
        private set
    private var deviceFrames = 0

    /** Only a reporting boundary continues cadence. Surface, rate and play changes start fresh. */
    fun nextWindow(): FrameProfile {
        check(deviceFrames == capacity && count == capacity)
        val next = FrameProfile(capacity, refreshHz, gpu != null)
        next.previousCallback = previousCallback
        next.previousTarget = previousTarget
        next.hasPrevious = true
        return next
    }

    internal fun begin() {
        drawing = false
        start = System.nanoTime()
    }
    internal fun drawing() {
        boundary = System.nanoTime()
        drawing = true
    }
    internal fun prepared(ns: Long) {
        if (drawing && count < capacity) {
            prep[count] = ns
            preparedFrames++
        }
    }
    internal fun end() {
        if (!drawing || count >= capacity) return
        val end = System.nanoTime()
        update[count] = boundary - start
        draw[count] = end - boundary
        remaining[count] = draw[count] - prep[count]
        frame[count++] = end - start
    }

    /** Target is Choreographer's prediction, not the time a buffer was actually displayed.
     * Attribute a missed deadline to the first measured boundary already past it. */
    fun submitted(cpuNs: Long, callback: Long, target: Long, deadline: Long, swapStart: Long, swapEnd: Long) {
        if (deviceFrames == count) return
        if (hasPrevious) {
            val i = gapCount++
            callbackGap[i] = callback - previousCallback
            targetGap[i] = target - previousTarget
            if (callbackGap[i] > longGap) longCallbacks++
            if (targetGap[i] > longGap) longTargets++
        }
        hasPrevious = true
        previousCallback = callback
        previousTarget = target
        cpu[deviceFrames] = cpuNs
        swap[deviceFrames++] = swapEnd - swapStart
        when {
            callback > deadline -> lateEntry++
            swapStart > deadline -> lateDraw++
            swapEnd > deadline -> lateSwap++
        }
    }

    fun summary(): String {
        check(count > 0)
        fun us(data: LongArray, n: Int = count): String {
            if (n == 0) return "n/a"
            val s = data.copyOf(n).also { it.sort() }
            fun p(percent: Int) = s[(n * percent - 1) / 100] / 1000
            return "${p(50)}/${p(95)}/${p(99)}"
        }
        val base = "n=$count us p50/95/99 update=${us(update)} draw+ui=${us(draw)} game=${us(frame)}" +
            (if (preparedFrames == count) " roadPrep=${us(prep)} otherDraw+ui=${us(remaining)}" else "")
        if (deviceFrames != count) return base
        return "$base callbackGap=${us(callbackGap, gapCount)} expectedGap=${us(targetGap, gapCount)}" +
            (if (gpu == null) " gpu=unavailable" else " gpuElapsed=${us(gpu, gpuCount)} gpuSamples=$gpuCount/$count") +
            " longCallbacks=$longCallbacks longExpected=$longTargets" +
            " lateAtEntry=$lateEntry lateDuringDraw=$lateDraw lateDuringSwap=$lateSwap" +
            " cpuThroughSwap=${us(cpu)} swap=${us(swap)} lateSubmit=${lateEntry + lateDraw + lateSwap}"
    }
}
