package android.view;
public abstract class ViewGroup extends android.view.View implements android.view.ViewParent {
public ViewGroup(android.content.Context c) { super(c); } public void addView(android.view.View v, android.view.ViewGroup.LayoutParams p) {  } public boolean requestSendAccessibilityEvent(android.view.View c, android.view.accessibility.AccessibilityEvent e) { return false; }
public static class LayoutParams  {
public static final int MATCH_PARENT = -1; public LayoutParams(int w, int h) {}
}
public static class MarginLayoutParams extends android.view.ViewGroup.LayoutParams {
public MarginLayoutParams(int w, int h) { super(w, h); }
}
}
