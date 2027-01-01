package android.media;
public class AudioManager  {
public static final int AUDIOFOCUS_REQUEST_GRANTED = 1;
public static final int STREAM_MUSIC = 3; public static final int AUDIOFOCUS_GAIN = 1; public static final int AUDIOFOCUS_LOSS = -1; public static final int AUDIOFOCUS_LOSS_TRANSIENT = -2; public static final int GET_DEVICES_INPUTS = 1; public static final String PROPERTY_OUTPUT_FRAMES_PER_BUFFER = "a"; public static final String PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED = "b"; public String getProperty(String k) { return null; } public android.media.AudioDeviceInfo[] getDevices(int f) { return null; } public void registerAudioDeviceCallback(android.media.AudioDeviceCallback c, android.os.Handler h) {  } public void unregisterAudioDeviceCallback(android.media.AudioDeviceCallback c) {  } public int requestAudioFocus(android.media.AudioFocusRequest r) { return 0; } public int abandonAudioFocusRequest(android.media.AudioFocusRequest r) { return 0; }
public static interface OnAudioFocusChangeListener  {
void onAudioFocusChange(int c);
}
}
