package android.graphics;
public class Paint  {
public static final int ANTI_ALIAS_FLAG = 1; public static final int SUBPIXEL_TEXT_FLAG = 128; public Paint(int f) {} public void setTextSize(float s) {  } public float getTextSize() { return 0; } public android.graphics.Typeface setTypeface(android.graphics.Typeface t) { return null; } public android.graphics.Typeface getTypeface() { return null; } public float measureText(String s) { return 0; } public android.graphics.Paint.FontMetricsInt getFontMetricsInt() { return null; }
public static class FontMetricsInt  {
public int ascent; public int descent;
}
}
