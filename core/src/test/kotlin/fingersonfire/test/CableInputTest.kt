package fingersonfire.test

import fingersonfire.listen.CableInput
import fingersonfire.listen.CableInput.Endpoint

val cableInputTest = suite("cableInput") {
    case("matches Googlebook Acer 14 endpoint by Rocksmith productName") {
        val mic = Endpoint(id = 9, name = "Acer Googlebook 14", usb = false, usbDevice = false, builtinMic = true, channels = intArrayOf(2), rates = intArrayOf(48_000))
        val cable = Endpoint(id = 24, name = "USB-Audio - Rocksmith USB Guitar Adapter", usb = true, usbDevice = true, channels = intArrayOf(1), rates = intArrayOf(48_000))
        val picked = CableInput.choose(listOf(mic, cable), usbCablePlugged = true)
        same(true, picked.isRealToneCable)
        same(24, picked.endpoint?.id)
    }

    case("disambiguates unnamed Real Tone Cable from USB-C dock headset when 0x12BA:0x00FF is on USB bus") {
        val dock = Endpoint(id = 101, name = "USB-C Digital AV Headset", usb = true, usbDevice = false, channels = intArrayOf(2), rates = intArrayOf(44_100, 48_000))
        val genericCable = Endpoint(id = 102, name = "USB-Audio - USB Guitar Adapter", usb = true, usbDevice = true, channels = intArrayOf(1), rates = intArrayOf(48_000))
        val picked = CableInput.choose(listOf(dock, genericCable), usbCablePlugged = true)
        same(true, picked.isRealToneCable)
        same(102, picked.endpoint?.id)
    }

    case("falls back from other USB input to wired headset to built-in mic when cable is unplugged") {
        val mic = Endpoint(id = 9, name = "Acer Googlebook 14", usb = false, usbDevice = false, builtinMic = true)
        val headset = Endpoint(id = 12, name = "Wired Headset", usb = false, usbDevice = false, wiredHeadset = true)
        val picked = CableInput.choose(listOf(mic, headset), usbCablePlugged = false)
        same(false, picked.isRealToneCable)
        same(12, picked.endpoint?.id)
    }

    case("tries UNPROCESSED before VOICE_RECOGNITION on USB even when system unprocessed property is false") {
        // Validated on Acer Googlebook 14: supportsUnprocessedProperty=false, yet UNPROCESSED (9) works on USB #24.
        same(listOf(9, 6), CableInput.sources(unprocessedProperty = false, isUsb = true).toList())
        same(listOf(9, 6), CableInput.sources(unprocessedProperty = true, isUsb = false).toList())
        same(listOf(6), CableInput.sources(unprocessedProperty = false, isUsb = false).toList())
    }

    case("waits 500 ms before fitting ClockMap timestamps on USB to clear 400 ms wake-up mute transient") {
        same(24_000L, CableInput.firstTimestampFrame(48_000, isUsb = true))
        same(2_400L, CableInput.firstTimestampFrame(48_000, isUsb = false))
    }

    case("converts native UAC1 S16_LE PCM samples to normalized float") {
        val src = shortArrayOf(0, 16384, -32768, 32767)
        val dst = FloatArray(4)
        CableInput.pcm16ToFloat(src, dst, 4)
        near(0.0, dst[0].toDouble(), 1e-6)
        near(0.5, dst[1].toDouble(), 1e-4)
        near(-1.0, dst[2].toDouble(), 1e-6)
        near(32767.0 / 32768.0, dst[3].toDouble(), 1e-5)
    }
}
