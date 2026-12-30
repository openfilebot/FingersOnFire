package fingersonfire.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.usb.UsbManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import fingersonfire.time.ClockMap

/**
 * Listens to the guitar: the Real Tone Cable first, then any other USB input, then the microphone. The sound goes
 * to the game and nowhere else. The input is open only while a screen that listens is on.
 */
class Guitar(private val context: Context, private val audio: AudioManager, private val rate: Int, private val clock: ClockMap, private val heard: (FloatArray, Int) -> Long) {
    @Volatile private var wanted = false
    @Volatile private var again = false
    private var thread: Thread? = null

    /** The input in the player's words. */
    @Volatile var status = "Plug in the Real Tone Cable"
        private set
    @Volatile var ready = false
        private set

    val allowed get() = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** There is something to listen to, and the player allows it. */
    val there get() = allowed && find().first != null

    private val changes = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<AudioDeviceInfo>) = look()
        override fun onAudioDevicesRemoved(removed: Array<AudioDeviceInfo>) = look()
    }

    init { audio.registerAudioDeviceCallback(changes, Handler(Looper.getMainLooper())) }

    fun close() { audio.unregisterAudioDeviceCallback(changes); listen(false) }

    fun listen(on: Boolean) {
        wanted = on
        if (!on) { thread?.join(1000); thread = null; return }
        look()
        if (allowed && thread == null) thread = Thread(::run, "guitar").also { it.start() }
    }

    /** What is plugged in now. A cable that comes or goes while playing is followed. */
    private var using = 0
    private fun look() {
        val (device, cable) = find()
        ready = cable && allowed
        status = when {
            !allowed -> if (cable) "The cable is there. Allow the microphone, so that the game can hear it" else "Allow the microphone, so that the game can hear your guitar"
            cable -> "Real Tone Cable ready"
            device == null -> "Plug in the Real Tone Cable"
            usb(device) -> "${device.productName.toString().take(30)} ready"
            else -> "Using the microphone. A cable hears better"
        }
        if ((device?.id ?: 0) != using) again = true
    }

    private fun usb(d: AudioDeviceInfo) = d.type == AudioDeviceInfo.TYPE_USB_DEVICE || d.type == AudioDeviceInfo.TYPE_USB_HEADSET || d.type == AudioDeviceInfo.TYPE_USB_ACCESSORY

    /** The input to use, and whether it is the Real Tone Cable. */
    private fun find(): Pair<AudioDeviceInfo?, Boolean> {
        val all = audio.getDevices(AudioManager.GET_DEVICES_INPUTS)
        val named = all.firstOrNull { it.isSource && NAME in it.productName.toString().lowercase() }
        if (named != null) return named to true
        // Some systems give the input another name, but the USB numbers are certain.
        val plugged = context.getSystemService(UsbManager::class.java)?.deviceList?.values?.any { it.vendorId == VENDOR && it.productId == PRODUCT } == true
        val others = all.filter(::usb)
        if (plugged && others.size == 1) return others[0] to true
        return (others.firstOrNull() ?: all.firstOrNull { it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET } ?: all.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }) to false
    }

    private fun run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        while (wanted) {
            try { record() } catch (e: RuntimeException) { Log.w("FingersOnFire", "the input failed", e); status = "The guitar's input could not be opened. Is another app using it?"; ready = false }
            if (wanted && !again) Thread.sleep(500)
        }
    }

    @SuppressLint("MissingPermission") // looked at in listen()
    private fun record() {
        again = false
        val (device, _) = find()
        using = device?.id ?: 0
        // The raw signal: a system that levels or cleans the sound would eat the quiet notes.
        val raw = audio.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        val format = AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build()
        val least = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        val r = AudioRecord.Builder().setAudioSource(if (raw) MediaRecorder.AudioSource.UNPROCESSED else MediaRecorder.AudioSource.VOICE_RECOGNITION).setAudioFormat(format).setBufferSizeInBytes(maxOf(least, rate / 10 * 4)).build()
        val helpers = ArrayList<android.media.audiofx.AudioEffect>()
        try {
            if (r.state != AudioRecord.STATE_INITIALIZED) { status = "The guitar's input could not be opened. Is another app using it?"; return }
            if (device != null) r.setPreferredDevice(device)
            if (AutomaticGainControl.isAvailable()) AutomaticGainControl.create(r.audioSessionId)?.let(helpers::add)
            if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(r.audioSessionId)?.let(helpers::add)
            if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(r.audioSessionId)?.let(helpers::add)
            for (h in helpers) h.setEnabled(false)
            r.startRecording()
            clock.reset()
            val b = FloatArray(rate / 200)
            val stamp = AudioTimestamp()
            var taken = 0L
            var ahead = Long.MIN_VALUE
            var seen = 0L
            var next = 0L
            var last = System.nanoTime()
            while (wanted && !again) {
                val n = r.read(b, 0, b.size, AudioRecord.READ_BLOCKING)
                if (n < 0) { Log.w("FingersOnFire", "the input is gone ($n)"); look(); return }
                val now = System.nanoTime()
                if (n == 0) { if (now - last > 1_000_000_000) return; continue }
                last = now
                // The game's count of what has come in, against this opening's own.
                val all = heard(b, n)
                taken += n
                if (all < 0) continue
                if (all - taken != ahead) { ahead = all - taken; clock.reset() }
                if (taken >= next) {
                    next = taken + if (clock.fitted) rate / 5 else rate / 40
                    if (r.getTimestamp(stamp, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS && stamp.nanoTime != seen) { seen = stamp.nanoTime; clock.add(stamp.nanoTime, (ahead + stamp.framePosition).toDouble()) }
                }
            }
        } finally { for (h in helpers) h.release(); r.release() }
    }


    private companion object { const val VENDOR = 0x12BA; const val PRODUCT = 0x00FF; const val NAME = "rocksmith" }
}
