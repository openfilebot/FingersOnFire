package android.view;
public interface SurfaceHolder  {
void addCallback(android.view.SurfaceHolder.Callback c); android.view.Surface getSurface(); void setFixedSize(int w, int h); void setSizeFromLayout();
public static interface Callback  {
void surfaceCreated(android.view.SurfaceHolder h); void surfaceChanged(android.view.SurfaceHolder h, int f, int w, int e); void surfaceDestroyed(android.view.SurfaceHolder h);
}
}
