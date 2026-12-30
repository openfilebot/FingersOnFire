package android.media;
public class AudioTrack  {
public static final int PERFORMANCE_MODE_LOW_LATENCY = 1; public static final int MODE_STREAM = 1; public static final int WRITE_BLOCKING = 0; public static int getMinBufferSize(int r, int c, int e) { return 0; } public int setBufferSizeInFrames(int n) { return 0; } public int getUnderrunCount() { return 0; } public void play() {  } public int write(float[] b, int o, int n, int m) { return 0; } public boolean getTimestamp(android.media.AudioTimestamp t) { return false; } public void release() {  }
public static class Builder  {
public android.media.AudioTrack.Builder setAudioAttributes(android.media.AudioAttributes a) { return null; } public android.media.AudioTrack.Builder setAudioFormat(android.media.AudioFormat f) { return null; } public android.media.AudioTrack.Builder setBufferSizeInBytes(int n) { return null; } public android.media.AudioTrack.Builder setPerformanceMode(int m) { return null; } public android.media.AudioTrack.Builder setTransferMode(int m) { return null; } public android.media.AudioTrack build() { return null; }
}
}
