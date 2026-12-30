package fingersonfire.app

import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import fingersonfire.game.Game
import fingersonfire.ui.Go
import fingersonfire.ui.Role
import fingersonfire.ui.Seen

/**
 * Tells screen readers what is on the picture. The game draws everything itself, so without this a screen reader
 * would find one empty window; with it, every control is there with its name, state and place.
 */
class Reader(private val view: View, private val drawing: Drawing) : AccessibilityNodeProvider() {
    private val manager = view.context.getSystemService(AccessibilityManager::class.java)
    @Volatile private var shown: List<Seen> = emptyList()
    /** Numbers stay with a thing's name, so that the reader does not lose its place from picture to picture. */
    private val numbers = HashMap<String, Int>()
    private val names = ArrayList<String>()
    private var focus = -1
    private var told = 0L
    private var news = ""

    val on: Boolean get() = manager?.isTouchExplorationEnabled == true

    /** After each picture, on the drawing thread. */
    fun after(g: Game) {
        g.reader = on
        if (manager?.isEnabled != true) return
        val now = SystemClock.uptimeMillis()
        if (now - told < 300) return
        told = now
        val seen = g.seen
        if (seen.size == shown.size && seen.indices.all { seen[it].id == shown[it].id && seen[it].says == shown[it].says && seen[it].state == shown[it].state }) return
        shown = seen
        val said = seen.firstOrNull { it.id == "news" || it.id == "note" || it.id == "answer" }?.says ?: ""
        view.post {
            val e = AccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
            e.contentChangeTypes = AccessibilityEvent.CONTENT_CHANGE_TYPE_SUBTREE
            view.parent?.requestSendAccessibilityEvent(view, e.also { it.setSource(view) })
            // What has just happened is said without being looked for.
            if (said.isNotEmpty() && said != news) view.announceForAccessibility(said)
            news = said
        }
    }

    private fun number(id: String) = numbers.getOrPut(id) { names += id; names.size - 1 }
    private fun of(k: Int): Seen? = names.getOrNull(k)?.let { n -> shown.firstOrNull { it.id == n } }
    private fun rect(s: Seen): Rect { val k = 1 / drawing.scale; return Rect((s.box.x * k).toInt(), (s.box.y * k).toInt(), (s.box.right * k).toInt(), (s.box.bottom * k).toInt()) }

    override fun createAccessibilityNodeInfo(id: Int): AccessibilityNodeInfo? {
        if (id == HOST_VIEW_ID) {
            val n = AccessibilityNodeInfo(view)
            view.onInitializeAccessibilityNodeInfo(n)
            for (s in shown) n.addChild(view, number(s.id))
            return n
        }
        val s = of(id) ?: return null
        val n = AccessibilityNodeInfo(view, id)
        n.packageName = view.context.packageName
        n.setParent(view)
        n.className = when (s.role) { Role.BUTTON, Role.ITEM -> "android.widget.Button"; Role.SWITCH -> "android.widget.Switch"; Role.SLIDER -> "android.widget.SeekBar"; Role.PICTURE -> "android.widget.ImageView"; else -> "android.widget.TextView" }
        n.contentDescription = s.says
        if (s.role == Role.SWITCH) { n.isCheckable = true; n.isChecked = s.state == "on" } else if (s.state.isNotEmpty()) n.stateDescription = s.state
        n.isHeading = s.role == Role.HEADING
        n.isEnabled = s.usable || s.role == Role.TEXT || s.role == Role.HEADING
        n.isVisibleToUser = true
        n.isFocusable = s.usable
        if (s.usable) { n.isClickable = true; n.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK) }
        if (s.role == Role.SLIDER) { n.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD); n.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD) }
        if (s.id == "news" || s.id == "answer") n.liveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        n.isAccessibilityFocused = focus == id
        n.addAction(if (focus == id) AccessibilityNodeInfo.AccessibilityAction.ACTION_CLEAR_ACCESSIBILITY_FOCUS else AccessibilityNodeInfo.AccessibilityAction.ACTION_ACCESSIBILITY_FOCUS)
        val r = rect(s)
        val at = IntArray(2)
        view.getLocationOnScreen(at)
        r.offset(at[0], at[1])
        n.setBoundsInScreen(r)
        return n
    }

    override fun performAction(id: Int, action: Int, arguments: Bundle?): Boolean {
        if (id == HOST_VIEW_ID) return view.performAccessibilityAction(action, arguments)
        val s = of(id) ?: return false
        when (action) {
            AccessibilityNodeInfo.ACTION_CLICK -> { if (!s.usable) return false; drawing.post { it.use(s.id) }; tell(id, AccessibilityEvent.TYPE_VIEW_CLICKED) }
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> drawing.post { it.nudge(s.id, if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) Go.RIGHT else Go.LEFT) }
            AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS -> { focus = id; view.invalidate(); tell(id, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED) }
            AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS -> { if (focus == id) focus = -1; tell(id, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED) }
            else -> return false
        }
        return true
    }

    private fun tell(id: Int, kind: Int) {
        val e = AccessibilityEvent(kind)
        e.packageName = view.context.packageName
        e.setSource(view, id)
        view.parent?.requestSendAccessibilityEvent(view, e)
    }

    /** What lies under a finger that explores the screen. */
    fun hover(x: Float, y: Float): Int { val s = shown.lastOrNull { val r = rect(it); r.contains(x.toInt(), y.toInt()) && (it.usable || it.says.isNotEmpty()) } ?: return HOST_VIEW_ID; return number(s.id) }

    private var under = HOST_VIEW_ID
    fun hovered(x: Float, y: Float, inside: Boolean) {
        val k = if (inside) hover(x, y) else HOST_VIEW_ID
        if (k == under) return
        if (k != HOST_VIEW_ID) tell(k, AccessibilityEvent.TYPE_VIEW_HOVER_ENTER)
        if (under != HOST_VIEW_ID) tell(under, AccessibilityEvent.TYPE_VIEW_HOVER_EXIT)
        under = k
    }
}
