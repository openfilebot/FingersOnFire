package android.view.accessibility;
public class AccessibilityEvent extends android.view.accessibility.AccessibilityRecord {
public static final int TYPE_VIEW_CLICKED = 1; public static final int TYPE_VIEW_HOVER_ENTER = 128; public static final int TYPE_VIEW_HOVER_EXIT = 256; public static final int TYPE_WINDOW_CONTENT_CHANGED = 2048; public static final int TYPE_VIEW_ACCESSIBILITY_FOCUSED = 32768; public static final int TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED = 65536; public static final int CONTENT_CHANGE_TYPE_SUBTREE = 1; public AccessibilityEvent(int t) {} public void setContentChangeTypes(int t) {  } public int getContentChangeTypes() { return 0; } public void setPackageName(CharSequence s) {  } public CharSequence getPackageName() { return null; }
}
