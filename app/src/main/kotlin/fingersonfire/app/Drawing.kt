package fingersonfire.app

import android.hardware.display.DisplayManager

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.os.Debug
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.util.Log
import android.view.Choreographer
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import fingersonfire.game.Game
import fingersonfire.game.FrameProfile
import fingersonfire.game.FramePacing
import fingersonfire.gfx.Gfx

/**
 * Draws the game on a thread of its own, once for each refresh of the screen. The game and its OpenGL context
 * live as long as this does; the surface comes and goes with the window. When the device cannot keep up while
 * a song is on, the picture is made smaller in steps and the screen enlarges it: notes that move evenly matter
 * more than fine edges.
 */
class Drawing(private val view: SurfaceView, private val make: (Gfx) -> Game) : SurfaceHolder.Callback, Choreographer.VsyncCallback {
    private val thread = HandlerThread("drawing", Process.THREAD_PRIORITY_DISPLAY).also { it.start() }
    private val hand = Handler(thread.looper)
    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var config: EGLConfig? = null
    private var surface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var width = 0
    private var height = 0
    @Volatile private var game: Game? = null

    /** How much of the window's detail is drawn. */
    @Volatile var scale = 1f
        private set
    private val pacing = FramePacing()
    private val displays = view.context.getSystemService(DisplayManager::class.java)
    private val changes = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
        override fun onDisplayChanged(displayId: Int) {
            val screen = view.display ?: return
            if (screen.displayId != displayId) return
            val hz = screen.refreshRate
            hand.post {
                val previous = pacing.refreshHz
                if (pacing.refresh(hz)) game?.let { publish(it, previous) }
            }
        }
    }
    private var profiling = false
    private var queries: ElapsedQueries? = null

    /** Told on the drawing thread after each picture, for screen readers. */
    var after: (Game) -> Unit = {}

    init { view.holder.addCallback(this) }

    /** Runs [f] on the drawing thread, where the game belongs. */
    fun post(f: (Game) -> Unit) { hand.post { game?.let(f) } }

    override fun surfaceCreated(holder: SurfaceHolder) {
        displays?.registerDisplayListener(changes, null)
        hand.post { open(holder.surface) }
    }
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        hand.post {
            if (this.width != width || this.height != height) game?.let { publish(it, pacing.refreshHz) }
            this.width = width
            this.height = height
        }
    }
    override fun surfaceDestroyed(holder: SurfaceHolder) {
        displays?.unregisterDisplayListener(changes)
        // The surface is gone when this returns, so drawing must have stopped by then.
        val done = CountDownLatch(1)
        hand.post { shut(); done.countDown() }
        done.await(2, TimeUnit.SECONDS)
    }

    fun close() {
        displays?.unregisterDisplayListener(changes)
        hand.post { shut(); game = null; if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context); context = EGL14.EGL_NO_CONTEXT; thread.quitSafely() }
    }

    private fun start() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "no EGL" }
        val found = arrayOfNulls<EGLConfig>(1)
        val n = IntArray(1)
        EGL14.eglChooseConfig(display, intArrayOf(EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_RENDERABLE_TYPE, ES3, EGL14.EGL_NONE), 0, found, 0, 1, n, 0)
        config = checkNotNull(found[0]) { "no OpenGL ES 3" }
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
        check(context != EGL14.EGL_NO_CONTEXT) { "no OpenGL ES 3" }
    }

    private fun open(s: Surface) {
        if (context == EGL14.EGL_NO_CONTEXT) start()
        surface = EGL14.eglCreateWindowSurface(display, config, s, intArrayOf(EGL14.EGL_NONE), 0)
        if (surface == EGL14.EGL_NO_SURFACE || !EGL14.eglMakeCurrent(display, surface, surface, context)) { Log.w("FingersOnFire", "no surface: ${EGL14.eglGetError()}"); return }
        val fastest = view.display?.supportedModes?.maxOfOrNull { it.refreshRate } ?: 60f
        s.setFrameRate(fastest, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT)
        pacing.open(view.display?.refreshRate ?: 60f)
        if (game == null) game = make(Gles())
        profiling = Log.isLoggable(PROFILE, Log.DEBUG)
        queries = if (profiling) ElapsedQueries.open() else null
        game?.profile = null
        if (profiling) Log.d(PROFILE, "renderer=${GLES30.glGetString(GLES30.GL_RENDERER)}")
        Choreographer.getInstance().postVsyncCallback(this)
    }

    private fun shut() {
        Choreographer.getInstance().removeVsyncCallback(this)
        game?.let { publish(it, pacing.refreshHz) }
        if (surface == EGL14.EGL_NO_SURFACE) return
        queries?.close()
        queries = null
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, surface)
        surface = EGL14.EGL_NO_SURFACE
    }

    override fun onVsync(data: Choreographer.FrameData) {
        val callback = if (profiling) System.nanoTime() else 0L
        val g = game ?: return
        if (surface == EGL14.EGL_NO_SURFACE) return
        Choreographer.getInstance().postVsyncCallback(this)
        if (width == 0 || height == 0) return
        // The moment at which this picture will be seen, on the same clock as the sound's.
        val timeline = data.preferredFrameTimeline
        if (profiling && g.playing && g.profile == null) g.profile = FrameProfile(300, pacing.refreshHz, queries != null)
        val probe = g.profile
        val timer = if (probe != null) queries?.timer else null
        if (probe != null) timer?.begin(probe)
        val cpu = if (probe != null) Debug.threadCpuTimeNanos() else 0L
        g.frame(width, height, timeline.expectedPresentationTimeNanos)
        timer?.end()
        val swap = if (probe != null) System.nanoTime() else 0L
        if (!EGL14.eglSwapBuffers(display, surface) && EGL14.eglGetError() == EGL14.EGL_CONTEXT_LOST) return lost()
        if (probe != null) {
            val end = System.nanoTime()
            probe.submitted(Debug.threadCpuTimeNanos() - cpu, callback, timeline.expectedPresentationTimeNanos,
                timeline.deadlineNanos, swap, end)
            if (probe.count == probe.capacity || !g.playing) publish(g, pacing.refreshHz, continuous = g.playing)
        }
        after(g)
        if (pacing.sample(data.frameTimeNanos, g.playing) && scale > LEAST) {
            publish(g, pacing.refreshHz)
            scale = maxOf(LEAST, scale * 0.85f)
            view.post { fit() }
        }
    }

    /** The graphics chip was reset and has forgotten everything: the game starts again with what is stored. */
    private fun lost() {
        queries = null
        game = null
        surface = EGL14.EGL_NO_SURFACE
        context = EGL14.EGL_NO_CONTEXT
        if (view.holder.surface.isValid) open(view.holder.surface)
    }

    private fun publish(g: Game, hz: Float, continuous: Boolean = false) {
        val probe = g.profile ?: return
        g.profile = if (continuous) probe.nextWindow() else null
        if (probe.count == 0) return
        val mode = "${width}x$height hz=$hz requestedScale=$scale"
        view.post { Log.d(PROFILE, "$mode ${probe.summary()}") }
    }

    /** Gives the surface its size. On the window's thread. */
    fun fit() { if (view.width > 0 && view.height > 0) { if (scale >= 1f) view.holder.setSizeFromLayout() else view.holder.setFixedSize((view.width * scale).toInt(), (view.height * scale).toInt()) } }

    private companion object { const val ES3 = 0x40; const val LEAST = 0.5f; const val PROFILE = "FoFFrames" }
}
