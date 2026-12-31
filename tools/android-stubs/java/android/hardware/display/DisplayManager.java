package android.hardware.display;

public class DisplayManager {
    public interface DisplayListener {
        void onDisplayAdded(int displayId);
        void onDisplayRemoved(int displayId);
        void onDisplayChanged(int displayId);
    }
    public void registerDisplayListener(DisplayListener listener, android.os.Handler handler) {}
    public void unregisterDisplayListener(DisplayListener listener) {}
}
