package fingersonfire.game

/** Drawing-thread policy for deciding when to reduce surface resolution. */
class FramePacing {
    var refreshHz = 60f
        private set
    private var last = 0L
    private var usual = 16_666_667L
    private var frames = 0
    private var late = 0

    fun open(hz: Float) {
        refreshHz = if (hz.isFinite() && hz > 0f) hz else 60f
        usual = (1e9 / refreshHz).toLong()
        last = 0L
        frames = 0
        late = 0
    }

    /** The interval spanning two display modes cannot be judged against either one. */
    fun refresh(hz: Float): Boolean {
        if (!hz.isFinite() || hz <= 0f || hz == refreshHz) return false
        open(hz)
        return true
    }

    fun sample(at: Long, playing: Boolean): Boolean {
        val gap = at - last
        val first = last == 0L
        last = if (playing) at else 0L
        if (first || !playing || gap <= 0 || gap > 250_000_000) { frames = 0; late = 0; return false }
        frames++
        if (gap > usual * 3 / 2) late++
        if (frames < 180) return false
        val reduce = late * 5 > frames
        frames = 0
        late = 0
        return reduce
    }
}
