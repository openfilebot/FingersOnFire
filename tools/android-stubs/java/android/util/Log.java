package android.util;
public class Log  {
public static final int DEBUG = 3;
public static boolean isLoggable(String tag, int level) { return false; }
public static int d(String t, String m) { return 0; }
public static int w(String t, String m) { return 0; } public static int w(String t, String m, Throwable e) { return 0; }
}
