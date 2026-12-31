package android.view;
public class Choreographer  {
public static android.view.Choreographer getInstance() { return null; } public void postVsyncCallback(android.view.Choreographer.VsyncCallback c) {  } public void removeVsyncCallback(android.view.Choreographer.VsyncCallback c) {  }
public static interface VsyncCallback  {
void onVsync(android.view.Choreographer.FrameData d);
}
public static class FrameData  {
public long getFrameTimeNanos() { return 0; } public android.view.Choreographer.FrameTimeline getPreferredFrameTimeline() { return null; }
}
public static class FrameTimeline  {
public long getDeadlineNanos() { return 0; }
public long getExpectedPresentationTimeNanos() { return 0; }
}
}
