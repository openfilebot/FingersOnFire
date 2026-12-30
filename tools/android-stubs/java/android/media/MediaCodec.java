package android.media;
public class MediaCodec  {
public static final int BUFFER_FLAG_END_OF_STREAM = 4; public static final int INFO_OUTPUT_FORMAT_CHANGED = -2; public static android.media.MediaCodec createDecoderByType(String t) throws java.io.IOException { return null; } public void configure(android.media.MediaFormat f, android.view.Surface s, android.media.MediaCrypto c, int l) {  } public final void start() {  } public final int dequeueInputBuffer(long us) { return 0; } public java.nio.ByteBuffer getInputBuffer(int i) { return null; } public final void queueInputBuffer(int i, int o, int n, long t, int f) {  } public final int dequeueOutputBuffer(android.media.MediaCodec.BufferInfo b, long us) { return 0; } public final android.media.MediaFormat getOutputFormat() { return null; } public java.nio.ByteBuffer getOutputBuffer(int i) { return null; } public final void releaseOutputBuffer(int i, boolean r) {  } public final void release() {  }
public static class BufferInfo  {
public int offset; public int size; public int flags;
}
}
