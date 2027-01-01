package fingersonfire.app

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.os.Process
import android.provider.Settings
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceView
import android.view.View
import android.view.WindowInsets
import android.view.accessibility.AccessibilityNodeProvider
import android.widget.FrameLayout
import android.window.OnBackInvokedDispatcher
import java.io.File
import java.util.TimeZone
import java.util.concurrent.Executors
import fingersonfire.game.Game
import fingersonfire.game.Host
import fingersonfire.game.Shelf
import fingersonfire.own.Index
import fingersonfire.own.Library
import fingersonfire.own.Unlocker
import fingersonfire.own.UnlockedStore
import fingersonfire.own.WalletLink
import fingersonfire.time.ClockMap
import fingersonfire.ui.Go

/** The game's one window. It joins the game to the device and does nothing else. */
class MainActivity : Activity(), Host {
    override val rate = 48_000
    override val store by lazy { Prefs(this) }
    override val pictures = SystemPictures
    override val writer = SystemWriter()
    override val output = ClockMap(rate)
    override val input = ClockMap(rate)
    override val clocked = true

    private val audio by lazy { getSystemService(AudioManager::class.java) }
    private val workers = Executors.newFixedThreadPool(3) { r -> Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND + Process.THREAD_PRIORITY_MORE_FAVORABLE); r.run() }, "work") }
    override fun work(job: () -> Unit) { if (!workers.isShutdown) workers.execute(job) }

    // ---- what is owned
    /** Settings of this build, put in the manifest by app/build.gradle.kts. */
    private fun built(name: String): String = packageManager.getApplicationInfo(packageName, PackageManager.GET_META_DATA).metaData?.getString("fingersonfire.$name").orEmpty().trim()

    override val wallet by lazy { WalletLink(store, built("walletProject"), wake = { visit(it) }) }
    private val kept by lazy { Kept(File(noBackupFilesDir, "kept")) }
    private val unlocker by lazy { Unlocker(SystemNet, NativeVetkeys, built("unlockCanister"), saved = Locked(kept)) }
    override val source by lazy {
        val at = built("indexUrl")
        val index = Index(SystemNet, at, built("indexKey"), saved = kept)
        val songs = UnlockedStore(File(noBackupFilesDir, "songs"))
        Shelf(Library(SystemNet, index, wallet, unlocker, FocPieces(this, "testnet" in at), kept, unlocked = songs), wallet, SystemDecoder, pictures, unlocker::forget) {
            android.util.Log.d("FoFLoad", it)
        }
    }

    override fun visit(address: String): Boolean = try {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(address)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: ActivityNotFoundException) { false } catch (e: SecurityException) { false }

    override fun day(): Long { val t = System.currentTimeMillis(); return Math.floorDiv(t + TimeZone.getDefault().getOffset(t), 86_400_000L) }

    private fun asset(name: String) = assets.open(name).use { String(it.readBytes()) }
    override fun privacy() = asset("privacy.txt")
    override fun notices() = asset("notices.txt")
    override fun menuSound(name: String) = assets.open("sfx/$name.pcm").use { it.readBytes() }
    override val reports by lazy { built("reports") }

    // ---- sound
    @Volatile private var game: Game? = null
    private val speaker by lazy { Speaker(audio, rate, output) { b, n -> game?.render(b, n) ?: -1L.also { b.fill(0f) } } }
    private val guitar by lazy { Guitar(this, audio, rate, input) { b, n -> game?.heard(b, n) ?: -1L } }
    override val cable get() = if (refused && !guitar.allowed) "The microphone is off for this game. Press here to allow it" else guitar.status
    override val cableReady get() = guitar.ready
    override val cableThere get() = guitar.plugged && !(refused && !guitar.allowed)
    override val canHear get() = guitar.there
    private var listening = false
    private var refused = false

    override fun listen(on: Boolean) = runOnUiThread {
        listening = on
        view.keepScreenOn = on
        // The song waits while the system asks.
        if (on && !guitar.allowed && !refused) { drawing.post { it.away() }; requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1) }
        if (visible) guitar.listen(on)
    }

    override fun askForInput() = runOnUiThread {
        // After a second no, the system asks no more; then only its settings help.
        if (guitar.allowed) return@runOnUiThread
        if (!refused || shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        else startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
    }

    override fun onRequestPermissionsResult(request: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(request, permissions, results)
        refused = results.isNotEmpty() && results[0] != PackageManager.PERMISSION_GRANTED
        if (visible) guitar.listen(listening)
    }

    @Volatile override var previewAllowed = false
        private set
    private val focus by lazy {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setOnAudioFocusChangeListener {
                previewAllowed = visible && it == AudioManager.AUDIOFOCUS_GAIN
                if (it == AudioManager.AUDIOFOCUS_LOSS || it == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) drawing.post { g -> g.away() }
            }.build()
    }

    // ---- the window
    private lateinit var view: Picture
    private lateinit var drawing: Drawing
    private lateinit var reader: Reader
    private var visible = false

    /** The surface the game is drawn on. */
    private inner class Picture : SurfaceView(this@MainActivity) {
        override fun getAccessibilityNodeProvider(): AccessibilityNodeProvider = reader
        override fun dispatchHoverEvent(e: MotionEvent): Boolean {
            if (reader.on) { reader.hovered(e.x, e.y, e.actionMasked != MotionEvent.ACTION_HOVER_EXIT); return true }
            return super.dispatchHoverEvent(e)
        }
    }

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        volumeControlStream = AudioManager.STREAM_MUSIC
        view = Picture()
        drawing = Drawing(view) { g -> Game(g, this).also { game = it } }
        reader = Reader(view, drawing)
        drawing.after = reader::after
        view.isFocusable = true
        view.isFocusableInTouchMode = true
        view.isFocusedByDefault = true
        view.defaultFocusHighlightEnabled = false
        view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        view.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob -> if (r - l != or - ol || b - t != ob - ot) drawing.fit() }
        val frame = FrameLayout(this)
        frame.setBackgroundColor(Color.BLACK)
        frame.addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        // The window's title bar and the system's bars lie over the content; the game keeps clear of them.
        frame.setOnApplyWindowInsetsListener { v, i ->
            val s = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            v.setPadding(s.left, s.top, s.right, s.bottom)
            WindowInsets.CONSUMED
        }
        setContentView(frame)
        view.requestFocus()
        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { back() }
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }

    private fun back() = drawing.post { g -> if (g.home) runOnUiThread { finish() } else g.key(Go.BACK) }

    override fun onStart() {
        super.onStart()
        visible = true
        previewAllowed = audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        speaker.open()
        guitar.listen(listening)
    }

    override fun onStop() {
        visible = false
        previewAllowed = false
        drawing.post { it.away() }
        guitar.listen(false)
        speaker.close()
        audio.abandonAudioFocusRequest(focus)
        super.onStop()
    }

    override fun onDestroy() {
        guitar.close()
        drawing.close()
        workers.shutdownNow()
        super.onDestroy()
    }

    override fun onWindowFocusChanged(has: Boolean) { super.onWindowFocusChanged(has); if (!has) drawing.post { it.gone() } }

    // ---- mouse, fingers and keys
    override fun onTouchEvent(e: MotionEvent): Boolean {
        // Where on the picture: the view does not begin at the window's corner, and may be drawn smaller.
        val at = IntArray(2)
        view.getLocationInWindow(at)
        val k = drawing.scale
        val x = (e.x - at[0]) * k
        val y = (e.y - at[1]) * k
        val finger = e.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { val at1 = moment(e.eventTime); drawing.post { it.press(x, y, at1) } }
            // More fingers, for chords on the strike line.
            MotionEvent.ACTION_POINTER_DOWN -> { val i = e.actionIndex; val px = (e.getX(i) - at[0]) * k; val py = (e.getY(i) - at[1]) * k; val at1 = moment(e.eventTime); drawing.post { it.touch(px, py, at1) } }
            MotionEvent.ACTION_MOVE -> drawing.post { it.point(x, y) }
            MotionEvent.ACTION_UP -> { drawing.post { it.release(x, y); if (finger) it.gone() } }
            MotionEvent.ACTION_CANCEL -> drawing.post { it.release(-1f, -1f); it.gone() }
        }
        return true
    }

    override fun onGenericMotionEvent(e: MotionEvent): Boolean {
        if (e.source and InputDevice.SOURCE_CLASS_POINTER == 0) return super.onGenericMotionEvent(e)
        val at = IntArray(2)
        view.getLocationInWindow(at)
        val k = drawing.scale
        val x = (e.x - at[0]) * k
        val y = (e.y - at[1]) * k
        when (e.actionMasked) {
            MotionEvent.ACTION_HOVER_MOVE, MotionEvent.ACTION_HOVER_ENTER -> drawing.post { it.point(x, y) }
            MotionEvent.ACTION_HOVER_EXIT -> drawing.post { it.gone() }
            MotionEvent.ACTION_SCROLL -> { val by = e.getAxisValue(MotionEvent.AXIS_VSCROLL); drawing.post { it.point(x, y); it.scroll(by) } }
            else -> return super.onGenericMotionEvent(e)
        }
        return true
    }

    /** Events carry whole milliseconds, cut off: on average they happened half a millisecond later. */
    private fun moment(ms: Long) = ms * 1_000_000 + 500_000

    override fun onKeyDown(code: Int, e: KeyEvent): Boolean {
        if (e.isCtrlPressed || e.isAltPressed || e.isMetaPressed) return super.onKeyDown(code, e)
        if (code in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_6) { val at = moment(e.eventTime); if (e.repeatCount == 0) drawing.post { it.strike(code - KeyEvent.KEYCODE_1, at) }; return true }
        val go = when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> Go.UP; KeyEvent.KEYCODE_DPAD_DOWN -> Go.DOWN; KeyEvent.KEYCODE_DPAD_LEFT -> Go.LEFT; KeyEvent.KEYCODE_DPAD_RIGHT -> Go.RIGHT
            KeyEvent.KEYCODE_TAB -> if (e.isShiftPressed) Go.UP else Go.DOWN
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_BUTTON_A -> Go.PRESS
            KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BUTTON_B -> { if (e.repeatCount == 0) back(); return true }
            else -> null
        }
        if (go != null) { drawing.post { it.key(go) }; return true }
        if (code in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z || code == KeyEvent.KEYCODE_DEL) {
            val c = if (code == KeyEvent.KEYCODE_DEL) '\b' else 'A' + (code - KeyEvent.KEYCODE_A)
            val quick = when (code) { KeyEvent.KEYCODE_L -> Game.Quick.LOOP; KeyEvent.KEYCODE_S -> Game.Quick.SOUND; else -> null }
            drawing.post { g -> if (g.spelling) g.type(c) else if (quick != null && g.playing) g.quick(quick) }
            return true
        }
        val quick = when (code) {
            KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> Game.Quick.STOP_AND_GO
            KeyEvent.KEYCODE_COMMA -> Game.Quick.BACK_A_NOTE; KeyEvent.KEYCODE_PERIOD -> Game.Quick.ON_A_NOTE
            KeyEvent.KEYCODE_MINUS -> Game.Quick.SLOWER; KeyEvent.KEYCODE_EQUALS, KeyEvent.KEYCODE_PLUS -> Game.Quick.FASTER
            else -> return super.onKeyDown(code, e)
        }
        // The space bar presses a button everywhere but in a song.
        drawing.post { g -> if (g.playing) g.quick(quick) else if (code == KeyEvent.KEYCODE_SPACE) g.key(Go.PRESS) }
        return true
    }
}
