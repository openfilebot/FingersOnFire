package fingersonfire.chart

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

internal fun utf8(bytes: ByteArray, what: String): String = try {
    Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")
} catch (e: CharacterCodingException) {
    throw FormatException("$what is not UTF-8 text", e)
}

/** Strict JSON, with optional comments (.jsonc). Numbers become Double. */
class Json private constructor(private val s: String, private val comments: Boolean) {
    private var i = 0
    private var values = 0

    private fun fail(what: String): Nothing = bad("JSON: $what at character $i")

    private fun space() {
        while (i < s.length) {
            val c = s[i]
            if (c == ' ' || c == '\n' || c == '\r' || c == '\t') i++
            else if (comments && s.startsWith("//", i)) i = s.indexOf('\n', i).let { if (it < 0) s.length else it }
            else if (comments && s.startsWith("/*", i)) {
                val end = s.indexOf("*/", i + 2)
                if (end < 0) fail("unfinished comment")
                i = end + 2
            } else return
        }
    }

    private fun value(depth: Int): Any? {
        if (depth > Limits.JSON_DEPTH) fail("nested too deeply")
        if (++values > Limits.JSON_VALUES) fail("too many values")
        space()
        if (i >= s.length) fail("unexpected end")
        return when (val c = s[i]) {
            '{' -> members(depth)
            '[' -> items(depth)
            '"' -> string()
            't' -> word("true", true)
            'f' -> word("false", false)
            'n' -> word("null", null)
            else -> if (c == '-' || c in '0'..'9') number() else fail("unexpected '$c'")
        }
    }

    private fun word(w: String, v: Any?): Any? {
        if (!s.startsWith(w, i)) fail("unknown word")
        i += w.length
        return v
    }

    private fun members(depth: Int): Map<String, Any?> {
        val out = LinkedHashMap<String, Any?>()
        i++
        space()
        if (i < s.length && s[i] == '}') { i++; return out }
        while (true) {
            space()
            if (i >= s.length || s[i] != '"') fail("expected a name")
            val key = string()
            space()
            if (i >= s.length || s[i] != ':') fail("expected ':'")
            i++
            out[key] = value(depth + 1)
            if (!more('}')) return out
        }
    }

    private fun items(depth: Int): List<Any?> {
        val out = ArrayList<Any?>()
        i++
        space()
        if (i < s.length && s[i] == ']') { i++; return out }
        while (true) {
            out.add(value(depth + 1))
            if (!more(']')) return out
        }
    }

    private fun more(close: Char): Boolean {
        space()
        if (i >= s.length) fail("unexpected end")
        val c = s[i++]
        if (c == ',') return true
        if (c == close) return false
        i--
        fail("expected ',' or '$close'")
    }

    private fun number(): Double {
        val from = i
        while (i < s.length && (s[i] in '0'..'9' || s[i] in "+-.eE")) i++
        val x = s.substring(from, i).toDoubleOrNull() ?: fail("bad number")
        if (!x.isFinite()) fail("number out of range")
        return x
    }

    private fun string(): String {
        i++
        var from = i
        var out: StringBuilder? = null
        while (i < s.length) {
            val c = s[i]
            if (c == '"') {
                val tail = s.substring(from, i++)
                return if (out == null) tail else out.append(tail).toString()
            }
            if (c < ' ') fail("control character in text")
            if (c != '\\') { i++; continue }
            val b = out ?: StringBuilder().also { out = it }
            b.append(s, from, i)
            if (i + 1 >= s.length) fail("unfinished text")
            when (val e = s[i + 1]) {
                '"', '\\', '/' -> b.append(e)
                'b' -> b.append('\b')
                'f' -> b.append('\u000C')
                'n' -> b.append('\n')
                'r' -> b.append('\r')
                't' -> b.append('\t')
                'u' -> {
                    if (i + 6 > s.length) fail("unfinished escape")
                    var code = 0
                    for (k in i + 2 until i + 6) {
                        val d = Character.digit(s[k], 16)
                        if (d < 0) fail("bad escape")
                        code = code * 16 + d
                    }
                    b.append(code.toChar())
                    i += 4
                }
                else -> fail("bad escape")
            }
            i += 2
            from = i
        }
        fail("unfinished text")
    }

    companion object {
        fun parse(bytes: ByteArray, comments: Boolean = false): Any? {
            if (bytes.size > Limits.JSON_BYTES) bad("JSON: ${bytes.size} bytes is too large to read safely")
            val p = Json(utf8(bytes, "JSON"), comments)
            val v = p.value(0)
            p.space()
            if (p.i < p.s.length) p.fail("extra text after the end")
            return v
        }
    }
}
