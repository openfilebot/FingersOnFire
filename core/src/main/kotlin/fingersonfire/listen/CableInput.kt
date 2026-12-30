package fingersonfire.listen

import kotlin.math.min

/**
 * Pure policy for choosing and opening the guitar input, validated against the Rocksmith Real Tone Cable
 * (0x12BA:0x00FF, UAC1 48 kHz 16-bit mono) on Googlebook hardware.
 */
object CableInput {
    class Endpoint(
        val id: Int,
        val name: String,
        val usb: Boolean,
        val usbDevice: Boolean = usb,
        val wiredHeadset: Boolean = false,
        val builtinMic: Boolean = false,
        val channels: IntArray = IntArray(0),
        val rates: IntArray = IntArray(0),
    )

    class Choice(val endpoint: Endpoint?, val isRealToneCable: Boolean)

    fun choose(inputs: List<Endpoint>, usbCablePlugged: Boolean): Choice {
        val named = inputs.firstOrNull { isExplicitCableName(it.name) }
        if (named != null) return Choice(named, true)

        val usbInputs = inputs.filter { it.usb }
        if (usbCablePlugged && usbInputs.isNotEmpty()) {
            if (usbInputs.size == 1) return Choice(usbInputs[0], true)
            val ranked = usbInputs.sortedByDescending(::scoreUsbCandidate)
            val top = ranked[0]
            if (scoreUsbCandidate(top) > scoreUsbCandidate(ranked[1])) return Choice(top, true)
        }

        val fallback = usbInputs.firstOrNull()
            ?: inputs.firstOrNull { it.wiredHeadset }
            ?: inputs.firstOrNull { it.builtinMic }
        return Choice(fallback, false)
    }

    private fun isExplicitCableName(name: String): Boolean {
        val lower = name.lowercase()
        return "rocksmith" in lower || "real tone" in lower || "realtone" in lower
    }

    private fun scoreUsbCandidate(e: Endpoint): Int {
        var score = 0
        val lower = e.name.lowercase()
        if ("guitar" in lower || "adapter" in lower) score += 45
        if (e.usbDevice) score += 20
        if (e.channels.size == 1 && e.channels[0] == 1) score += 30
        else if (1 in e.channels && 2 !in e.channels) score += 20
        if (e.rates.size == 1 && e.rates[0] == 48_000) score += 25
        else if (e.rates.isEmpty() || 48_000 in e.rates) score += 10
        return score
    }

    /**
     * AudioSource values to try in order. On Googlebook, PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED reflects the
     * internal mic and may be false even when USB Audio Class inputs support UNPROCESSED natively.
     */
    fun sources(unprocessedProperty: Boolean, isUsb: Boolean, unprocessedSource: Int = 9, voiceRecognitionSource: Int = 6): IntArray =
        if (unprocessedProperty || isUsb) intArrayOf(unprocessedSource, voiceRecognitionSource)
        else intArrayOf(voiceRecognitionSource)

    /**
     * Frames to read before trusting AudioTimestamp pairs. On USB UAC1 (0x12BA:0x00FF), switching Interface 1
     * from alt=0 to alt=1 mutes the ADC for ~400 ms and introduces a ~15 ms startup timestamp offset.
     */
    fun firstTimestampFrame(rate: Int, isUsb: Boolean): Long =
        if (isUsb) (rate / 2).toLong() else (rate / 20).toLong()

    fun pcm16ToFloat(src: ShortArray, dst: FloatArray, count: Int) {
        val n = min(count, min(src.size, dst.size))
        for (i in 0 until n) dst[i] = src[i] * (1.0f / 32768.0f)
    }
}
