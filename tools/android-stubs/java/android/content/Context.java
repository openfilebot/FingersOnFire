package android.content;
public abstract class Context  {
public static final int MODE_PRIVATE = 0; public Context getApplicationContext() { return this; } public java.io.File getNoBackupFilesDir() { return null; } public android.content.SharedPreferences getSharedPreferences(String n, int m) { return null; } public final <T> T getSystemService(Class<T> c) { return null; } public int checkSelfPermission(String p) { return 0; } public android.content.pm.PackageManager getPackageManager() { return null; } public String getPackageName() { return null; } public android.content.res.AssetManager getAssets() { return null; } public void startActivity(android.content.Intent i) {  }
}
