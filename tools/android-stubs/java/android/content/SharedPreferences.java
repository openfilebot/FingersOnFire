package android.content;
public interface SharedPreferences  {
String getString(String k, String d); android.content.SharedPreferences.Editor edit();
public static interface Editor  {
android.content.SharedPreferences.Editor putString(String k, String v); android.content.SharedPreferences.Editor remove(String k); void apply();
}
}
