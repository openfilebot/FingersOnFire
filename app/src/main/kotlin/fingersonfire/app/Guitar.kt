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
import fingersonfire.listen.CableInput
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
    /** The Real Tone Cable is in, whether or not it may be listened to yet. */
    @Volatile var plugged = false
        private set
    val ready get() = plugged && allowed

    val allowed get() = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** There is something to listen to, and the player allows it. */
    val there get() = allowed && find().first != null

    private val changes = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<AudioDeviceInfo>) = look()
        override fun onAudioDevicesRemoved(removed: Array<AudioDeviceInfo>) = look()
    }

    fun close() { audio.unregisterAudioDeviceCallback(changes); listen(false) }

    fun listen(on: Boolean) {
        wanted = on
        look()
        if (!on) { thread?.join(1000); thread = null; return }
        if (allowed && thread == null) thread = Thread(::run, "guitar").also { it.start() }
    }

    private var using = 0
    // Looked at straight away: the first question about the cable must not be answered before anyone has looked.
    init { audio.registerAudioDeviceCallback(changes, Handler(Looper.getMainLooper())); look() }

    /** What is plugged in now. A cable that comes or goes while playing is followed. */
    private fun look() {
        val (device, cable) = find()
        plugged = cable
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
        val sources = audio.getDevices(AudioManager.GET_DEVICES_INPUTS).filter { it.isSource }
        val plugged = context.getSystemService(UsbManager::class.java)?.deviceList?.values?.any { it.vendorId == VENDOR && it.productId == PRODUCT } == true
        val endpoints = sources.map { d ->
            CableInput.Endpoint(
                id = d.id,
                name = d.productName?.toString().orEmpty(),
                usb = usb(d),
                usbDevice = d.type == AudioDeviceInfo.TYPE_USB_DEVICE,
                wiredHeadset = d.type == AudioDeviceInfo.TYPE_WIRED_HEADSET,
                builtinMic = d.type == AudioDeviceInfo.TYPE_BUILTIN_MIC,
                channels = d.channelCounts,
                rates = d.sampleRates,
            )
        }
        val choice = CableInput.choose(endpoints, plugged)
        val picked = choice.endpoint?.let { e -> sources.firstOrNull { it.id == e.id } }
        return picked to choice.isRealToneCable
    }

    private fun run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        while (wanted) {
            try { record() } catch (e: RuntimeException) { Log.w("FingersOnFire", "the input failed", e); status = "The guitar's input could not be opened. Is another app using it?"; plugged = false }
            if (wanted && !again) Thread.sleep(500)
        }
    }

    private class Opened(val record: AudioRecord, val floatEncoding: Boolean)

    @SuppressLint("MissingPermission")
    private fun openRecord(isUsb: Boolean): Opened? {
        val rawProp = audio.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        val sources = CableInput.sources(rawProp, isUsb, MediaRecorder.AudioSource.UNPROCESSED, MediaRecorder.AudioSource.VOICE_RECOGNITION)
        val encodings = intArrayOf(AudioFormat.ENCODING_PCM_FLOAT, AudioFormat.ENCODING_PCM_16BIT)
        for (source in sources) {
            for (encoding in encodings) {
                val least = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, encoding)
                if (least <= 0) continue
                val bytesPerFrame = if (encoding == AudioFormat.ENCODING_PCM_FLOAT) 4 else 2
                val format = AudioFormat.Builder().setSampleRate(rate).setEncoding(encoding).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build()
                val candidate = try {
                    AudioRecord.Builder().setAudioSource(source).setAudioFormat(format).setBufferSizeInBytes(maxOf(least, rate / 10 * bytesPerFrame)).build()
                } catch (_: RuntimeException) {
                    null
                } ?: continue
                if (candidate.state == AudioRecord.STATE_INITIALIZED) return Opened(candidate, encoding == AudioFormat.ENCODING_PCM_FLOAT)
                candidate.release()
            }
        }
        return null
    }

    @SuppressLint("MissingPermission") // looked at in listen()
    private fun record() {
        again = false
        val (device, _) = find()
        using = device?.id ?: 0
        val isUsb = device != null && usb(device)
        val opened = openRecord(isUsb)
        if (opened == null) { status = "The guitar's input could not be opened. Is another app using it?"; return }
        val r = opened.record
        val helpers = ArrayList<android.media.audiofx.AudioEffect>()
        try {
            if (device != null) r.setPreferredDevice(device)
            if (AutomaticGainControl.isAvailable()) AutomaticGainControl.create(r.audioSessionId)?.let(helpers::add)
            if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(r.audioSessionId)?.let(helpers::add)
            if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(r.audioSessionId)?.let(helpers::add)
            for (h in helpers) h.setEnabled(false)
            r.startRecording()
            clock.reset()
            val b = FloatArray(rate / 200)
            val pcm16 = if (opened.floatEncoding) null else ShortArray(b.size)
            val stamp = AudioTimestamp()
            var taken = 0L
            var ahead = Long.MIN_VALUE
            var seen = 0L
            var next = CableInput.firstTimestampFrame(rate, isUsb)
            var last = System.nanoTime()
            while (wanted && !again) {
                val n = if (pcm16 == null) {
                    r.read(b, 0, b.size, AudioRecord.READ_BLOCKING)
                } else {
                    r.read(pcm16, 0, pcm16.size, AudioRecord.READ_BLOCKING).also { read ->
                        if (read > 0) CableInput.pcm16ToFloat(pcm16, b, read)
                    }
                }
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
                    if (r.getTimestamp(stamp, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS && stamp.nanoTime != seen && stamp.framePosition > 0) {
                        seen = stamp.nanoTime
                        clock.add(stamp.nanoTime, (ahead + stamp.framePosition).toDouble())
                    }
                }
            }
        } finally { for (h in helpers) h.release(); r.release() }
    }

    private companion object { const val VENDOR = 0x12BA; const val PRODUCT = 0x00FF }
}
