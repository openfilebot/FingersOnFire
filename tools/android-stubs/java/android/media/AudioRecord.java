package android.media;
public class AudioRecord  {
public static final int STATE_INITIALIZED = 1; public static final int READ_BLOCKING = 0; public static final int SUCCESS = 0; public static int getMinBufferSize(int r, int c, int e) { return 0; } public int getState() { return 0; } public boolean setPreferredDevice(android.media.AudioDeviceInfo d) { return false; } public int getAudioSessionId() { return 0; } public void startRecording() {  } public int read(float[] b, int o, int n, int m) { return 0; } public int read(short[] b, int o, int n, int m) { return 0; } public int getTimestamp(android.media.AudioTimestamp t, int b) { return 0; } public void release() {  }
public static class Builder  {
public android.media.AudioRecord.Builder setAudioSource(int s) { return null; } public android.media.AudioRecord.Builder setAudioFormat(android.media.AudioFormat f) { return null; } public android.media.AudioRecord.Builder setBufferSizeInBytes(int n) { return null; } public android.media.AudioRecord build() { return null; }
}
}
