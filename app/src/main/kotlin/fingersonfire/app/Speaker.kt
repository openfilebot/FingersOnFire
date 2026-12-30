package fingersonfire.app

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.os.Process
import android.util.Log
import fingersonfire.time.ClockMap

/**
 * Plays what the game makes, and keeps the clock that says which frame is heard at which moment. It runs as long
 * as the game is on the screen, also in silence: an output that has gone to sleep wakes up late.
 *
 * The game counts its frames from its own beginning; a track counts from when it was opened. [render] returns the
 * game's count, or -1 while there is no game yet, and the clock is always told in that one.
 */
class Speaker(private val audio: AudioManager, private val rate: Int, private val clock: ClockMap, private val render: (FloatArray, Int) -> Long) {
    @Volatile private var on = false
    private var thread: Thread? = null

    fun open() { if (on) return; on = true; thread = Thread(::run, "sound").also { it.start() } }
    fun close() { on = false; thread?.join(1000); thread = null }

    private fun run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        while (on) {
            try { play() } catch (e: RuntimeException) { Log.w("FingersOnFire", "the output failed", e) }
            if (on) Thread.sleep(200)
        }
    }

    private fun play() {
        val format = AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()
        val burst = (audio.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)?.toIntOrNull() ?: 0).coerceIn(96, 1024)
        val least = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(format).setBufferSizeInBytes(maxOf(least, burst * 8 * FRAME)).setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY).setTransferMode(AudioTrack.MODE_STREAM).build()
        try {
            // Two bursts to begin with; each time the sound breaks up, one more.
            var size = track.setBufferSizeInFrames(burst * 2)
            var breaks = track.underrunCount
            val b = FloatArray(burst * 2)
            var written = 0L
            var ahead = Long.MIN_VALUE
            val stamp = AudioTimestamp()
            var seen = 0L
            var next = 0L
            clock.reset()
            track.play()
            while (on) {
                val made = render(b, burst)
                var at = 0
                while (at < b.size && on) {
                    val n = track.write(b, at, b.size - at, AudioTrack.WRITE_BLOCKING)
                    if (n < 0) { Log.w("FingersOnFire", "the output is gone ($n)"); return }
                    at += n
                }
                written += burst
                if (made < 0) continue
                // How far the game's count is ahead of the track's. A new game begins again from nothing.
                if (made - written != ahead) { ahead = made - written; clock.reset() }
                if (written >= next) {
                    next = written + if (clock.fitted) rate / 5 else rate / 40
                    if (track.getTimestamp(stamp) && stamp.nanoTime != seen && stamp.framePosition > 0) { seen = stamp.nanoTime; clock.add(stamp.nanoTime, (ahead + stamp.framePosition).toDouble()) }
                    val u = track.underrunCount
                    if (u > breaks) { breaks = u; if (size < burst * 8) size = track.setBufferSizeInFrames(size + burst) }
                }
            }
        } finally { track.release() }
    }

    /** Bytes in a frame: two sides, four bytes each. */
    private companion object { const val FRAME = 8 }
}
