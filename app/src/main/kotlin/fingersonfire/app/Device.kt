package fingersonfire.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ceil
import fingersonfire.audio.Pcm
import fingersonfire.chart.FormatException
import fingersonfire.game.Decoder
import fingersonfire.model.Picture
import fingersonfire.model.Pictures
import fingersonfire.own.Keep
import fingersonfire.own.Net
import fingersonfire.ui.Writer

/** Settings, scores and the wallet's session, in the app's own private store. Nothing else is written. */
class Prefs(context: Context) : Keep {
    private val p = context.getSharedPreferences("fingersonfire", Context.MODE_PRIVATE)
    override fun read(name: String): String? = p.getString(name, null)
    override fun write(name: String, text: String?) { p.edit().run { if (text == null) remove(name) else putString(name, text); apply() } }
}

/** Ordinary text, painted by the system in whatever writing it knows. */
class SystemWriter : Writer {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val bold = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    private fun set(size: Float, b: Boolean) { paint.textSize = size; paint.typeface = if (b) bold else Typeface.SANS_SERIF }

    override fun width(text: String, size: Float, bold: Boolean): Float { set(size, bold); return paint.measureText(text) }

    override fun paint(text: String, size: Float, bold: Boolean): Writer.Drawn {
        set(size, bold)
        val m = paint.fontMetricsInt
        val w = maxOf(1, ceil(paint.measureText(text)).toInt() + 2)
        val h = maxOf(1, m.descent - m.ascent)
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8)
        Canvas(b).drawText(text, 0f, -m.ascent.toFloat(), paint)
        // A row in the bitmap may be longer than the picture is wide.
        val row = b.rowBytes
        val all = ByteBuffer.allocate(row * h)
        b.copyPixelsToBuffer(all)
        b.recycle()
        val out = ByteArray(w * h)
        for (y in 0 until h) System.arraycopy(all.array(), y * row, out, y * w, w)
        return Writer.Drawn(w, h, out)
    }
}

/** PNG and JPEG, and whatever else the system reads, made no larger than a texture may be. */
object SystemPictures : Pictures {
    private const val MOST = 2048

    override fun read(b: ByteArray) = decode(b, MOST)
    override fun cover(b: ByteArray) = decode(b, 384)

    private fun decode(b: ByteArray, limit: Int): Picture? {
        val o = BitmapFactory.Options()
        o.inJustDecodeBounds = true
        BitmapFactory.decodeByteArray(b, 0, b.size, o)
        if (o.outWidth <= 0 || o.outHeight <= 0 || o.outWidth > 16_384 || o.outHeight > 16_384) return null
        o.inJustDecodeBounds = false
        o.inSampleSize = generateSequence(1) { it * 2 }.first { maxOf(o.outWidth, o.outHeight) / it <= limit }
        o.inPreferredConfig = Bitmap.Config.ARGB_8888
        // Colours as they are in the file: models use the fourth value for more than how clear a thing is.
        o.inPremultiplied = false
        val i = BitmapFactory.decodeByteArray(b, 0, b.size, o) ?: return null
        val all = ByteBuffer.allocate(i.rowBytes * i.height)
        i.copyPixelsToBuffer(all)
        val out = Picture(i.width, i.height, if (i.rowBytes == i.width * 4) all.array() else ByteArray(i.width * i.height * 4).also { for (y in 0 until i.height) System.arraycopy(all.array(), y * i.rowBytes, it, y * i.width * 4, i.width * 4) })
        i.recycle()
        return out
    }
}

/** Turns a stem into sound with the system's decoders, from memory to memory. */
object SystemDecoder : Decoder {
    private class Memory(private val b: ByteArray) : MediaDataSource() {
        override fun getSize() = b.size.toLong()
        override fun readAt(at: Long, into: ByteArray, offset: Int, size: Int): Int { if (at >= b.size) return -1; val n = minOf(size, b.size - at.toInt()); System.arraycopy(b, at.toInt(), into, offset, n); return n }
        override fun close() {}
    }

    /** Half an hour, which no song exceeds. */
    private const val MOST = 48_000 * 1800 * 2

    override fun decode(b: ByteArray, name: String): Pcm {
        val x = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            x.setDataSource(Memory(b))
            val k = (0 until x.trackCount).firstOrNull { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: throw FormatException("This song's sound is of a kind this device cannot play.")
            x.selectTrack(k)
            val f = x.getTrackFormat(k)
            val c = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME)!!).also { codec = it }
            c.configure(f, null, null, 0)
            c.start()
            var rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var float = false
            var out = ShortArray(rate * 2 * 60)
            var n = 0
            val info = MediaCodec.BufferInfo()
            var fed = false
            var idle = 0
            while (true) {
                if (!fed) {
                    val i = c.dequeueInputBuffer(5_000)
                    if (i >= 0) {
                        val size = x.readSampleData(c.getInputBuffer(i)!!, 0)
                        if (size < 0) { c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true } else { c.queueInputBuffer(i, 0, size, x.sampleTime, 0); x.advance() }
                    }
                }
                val i = c.dequeueOutputBuffer(info, 5_000)
                if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val o = c.outputFormat
                    rate = o.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = o.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    float = o.containsKey(MediaFormat.KEY_PCM_ENCODING) && o.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                } else if (i >= 0) {
                    idle = 0
                    val d = c.getOutputBuffer(i)!!.order(ByteOrder.nativeOrder())
                    d.position(info.offset)
                    d.limit(info.offset + info.size)
                    val frames = info.size / channels / if (float) 4 else 2
                    if (n + frames * 2 > MOST) throw FormatException("This song is too long to open.")
                    if (n + frames * 2 > out.size) out = out.copyOf(maxOf(out.size * 3 / 2, n + frames * 2))
                    for (t in 0 until frames) for (e in 0..1) {
                        val at = info.offset + (t * channels + if (e < channels) e else 0) * if (float) 4 else 2
                        out[n++] = if (float) (d.getFloat(at) * 32767).toInt().coerceIn(-32768, 32767).toShort() else d.getShort(at)
                    }
                    c.releaseOutputBuffer(i, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                } else if (fed && ++idle > 400) throw FormatException("This song's sound is damaged.")
            }
            if (n == 0) throw FormatException("This song's sound is empty.")
            return Pcm(rate, out.copyOf(n))
        } catch (e: IOException) { throw FormatException("This song's sound could not be read.") }
        catch (e: IllegalStateException) { throw FormatException("This song's sound is damaged.") }
        catch (e: IllegalArgumentException) { throw FormatException("This song's sound is of a kind this device cannot play.") }
        finally { codec?.release(); x.release() }
    }
}

/** Safe connections only, with a limit on time and on size. */
object SystemNet : Net {
    override fun send(url: String, post: ByteArray?, headers: Map<String, String>, most: Int): Net.Reply {
        if (!url.startsWith("https://")) throw IOException("only safe connections are used")
        val c = java.net.URI(url).toURL().openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.useCaches = false
            for ((k, v) in headers) c.setRequestProperty(k, v)
            if (post != null) { c.requestMethod = "POST"; c.doOutput = true; c.setFixedLengthStreamingMode(post.size); c.outputStream.use { it.write(post) } }
            val status = c.responseCode
            if (c.contentLengthLong > most) throw IOException("the answer is too large")
            val out = ByteArrayOutputStream()
            (if (status in 200..299) c.inputStream else c.errorStream)?.use { s ->
                val b = ByteArray(65_536)
                while (true) { val n = s.read(b); if (n < 0) break; if (out.size() + n > most) throw IOException("the answer is too large"); out.write(b, 0, n) }
            }
            return Net.Reply(status, out.toByteArray())
        } finally { c.disconnect() }
    }
}
