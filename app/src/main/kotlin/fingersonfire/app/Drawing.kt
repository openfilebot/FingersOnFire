package fingersonfire.app

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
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
    private var last = 0L
    private var usual = 16_666_667L
    private var frames = 0
    private var late = 0

    /** Told on the drawing thread after each picture, for screen readers. */
    var after: (Game) -> Unit = {}

    init { view.holder.addCallback(this) }

    /** Runs [f] on the drawing thread, where the game belongs. */
    fun post(f: (Game) -> Unit) { hand.post { game?.let(f) } }

    override fun surfaceCreated(holder: SurfaceHolder) { hand.post { open(holder.surface) } }
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) { hand.post { this.width = width; this.height = height } }
    override fun surfaceDestroyed(holder: SurfaceHolder) {
        // The surface is gone when this returns, so drawing must have stopped by then.
        val done = CountDownLatch(1)
        hand.post { shut(); done.countDown() }
        done.await(2, TimeUnit.SECONDS)
    }

    fun close() { hand.post { shut(); game = null; if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context); context = EGL14.EGL_NO_CONTEXT; thread.quitSafely() } }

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
        view.display?.refreshRate?.let { usual = (1e9 / it).toLong() }
        if (game == null) game = make(Gles())
        last = 0
        Choreographer.getInstance().postVsyncCallback(this)
    }

    private fun shut() {
        Choreographer.getInstance().removeVsyncCallback(this)
        if (surface == EGL14.EGL_NO_SURFACE) return
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, surface)
        surface = EGL14.EGL_NO_SURFACE
    }

    override fun onVsync(data: Choreographer.FrameData) {
        val g = game ?: return
        if (surface == EGL14.EGL_NO_SURFACE) return
        Choreographer.getInstance().postVsyncCallback(this)
        if (width == 0 || height == 0) return
        // The moment at which this picture will be seen, on the same clock as the sound's.
        g.frame(width, height, data.preferredFrameTimeline.expectedPresentationTimeNanos)
        if (!EGL14.eglSwapBuffers(display, surface) && EGL14.eglGetError() == EGL14.EGL_CONTEXT_LOST) return lost()
        after(g)
        pace(g, data.frameTimeNanos)
    }

    /** The graphics chip was reset and has forgotten everything: the game starts again with what is stored. */
    private fun lost() {
        game = null
        surface = EGL14.EGL_NO_SURFACE
        context = EGL14.EGL_NO_CONTEXT
        if (view.holder.surface.isValid) open(view.holder.surface)
    }

    private fun pace(g: Game, at: Long) {
        val gap = at - last
        last = at
        if (!g.playing || gap <= 0 || gap > 250_000_000) { frames = 0; late = 0; return }
        frames++
        if (gap > usual * 3 / 2) late++
        if (frames < 180) return
        if (late * 5 > frames && scale > LEAST) {
            scale = maxOf(LEAST, scale * 0.85f)
            view.post { fit() }
        }
        frames = 0
        late = 0
    }

    /** Gives the surface its size. On the window's thread. */
    fun fit() { if (view.width > 0 && view.height > 0) { if (scale >= 1f) view.holder.setSizeFromLayout() else view.holder.setFixedSize((view.width * scale).toInt(), (view.height * scale).toInt()) } }

    private companion object { const val ES3 = 0x40; const val LEAST = 0.5f }
}
