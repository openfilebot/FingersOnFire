package fingersonfire.chart

/**
 * The YAML that song manifests use: block and flow lists and maps, quoted, folded and literal text.
 * Anchors, aliases and tags are refused; manifests do not need them and aliases can multiply without end.
 */
class Yaml private constructor(text: String) {
    private class Line(val indent: Int, val text: String, val raw: String, val number: Int)

    private val lines = ArrayList<Line>()
    private var pos = 0

    init {
        text.split('\n').forEachIndexed { n, r ->
            val raw = r.trimEnd('\r')
            val body = raw.trim()
            val indent = raw.indexOfFirst { it != ' ' }.coerceAtLeast(0)
            if (body.isNotEmpty() && raw[indent] == '\t') bad("YAML line ${n + 1}: tab used as indent")
            if (body.isNotEmpty() && indent > Limits.YAML_INDENT) bad("YAML line ${n + 1}: indented too far")
            lines += Line(indent, body, raw, n + 1)
        }
    }

    private fun fail(what: String): Nothing =
        bad("YAML line ${lines.getOrNull(pos.coerceAtMost(lines.size - 1))?.number ?: 1}: $what")

    private fun skip() {
        while (pos < lines.size && (lines[pos].text.isEmpty() || lines[pos].text[0] == '#')) pos++
    }

    private fun isItem(t: String) = t == "-" || t.startsWith("- ")

    /** Where the ':' of a "key: value" line is, or -1. */
    private fun keyEnd(t: String): Int {
        var i = 0
        if (t[0] == '"' || t[0] == '\'') {
            i = closing(t, 0)
            if (i < 0) return -1
            i++
            while (i < t.length && t[i] == ' ') i++
            return if (i < t.length && t[i] == ':' && (i + 1 == t.length || t[i + 1] == ' ')) i else -1
        }
        if (t[0] in "[{") return -1
        while (i < t.length) {
            if (t[i] == ':' && (i + 1 == t.length || t[i + 1] == ' ')) return i
            if (t[i] == '#' && i > 0 && t[i - 1] == ' ') return -1
            i++
        }
        return -1
    }

    /** The index of the quote that closes the one at [from], within this text; -1 when it is not there. */
    private fun closing(t: String, from: Int): Int {
        val q = t[from]
        var i = from + 1
        while (i < t.length) {
            if (q == '"' && t[i] == '\\') i++
            else if (t[i] == q) {
                if (q == '\'' && i + 1 < t.length && t[i + 1] == '\'') i++ else return i
            }
            i++
        }
        return -1
    }

    private fun node(indent: Int, depth: Int): Any? {
        if (depth > Limits.YAML_DEPTH) fail("nested too deeply")
        val t = lines[pos].text
        return when {
            isItem(t) -> items(indent, depth)
            keyEnd(t) >= 0 -> members(indent, depth)
            else -> { pos++; value(t, indent - 1, depth, false) }
        }
    }

    private fun members(indent: Int, depth: Int): Map<String, Any?> {
        val out = LinkedHashMap<String, Any?>()
        while (true) {
            skip()
            val l = lines.getOrNull(pos) ?: break
            if (l.indent < indent || (l.indent == 0 && l.text == "...")) break
            if (l.indent > indent || isItem(l.text)) fail("unexpected indent")
            val at = keyEnd(l.text)
            if (at < 0) fail("expected 'name: value'")
            val name = l.text.substring(0, at).trim()
            if (name.isNotEmpty() && name[0] in "&*!?") fail("anchors, aliases and tags are not supported")
            val key = if (name.isNotEmpty() && name[0] in "\"'") quoted(name, false) else name
            pos++
            out[key] = value(l.text.substring(at + 1).trim(), indent, depth, true)
        }
        return out
    }

    private fun items(indent: Int, depth: Int): List<Any?> {
        val out = ArrayList<Any?>()
        while (true) {
            skip()
            val l = lines.getOrNull(pos) ?: break
            if (l.indent < indent || (l.indent == indent && !isItem(l.text))) break
            if (l.indent > indent) fail("unexpected indent")
            val rest = l.text.drop(1).trim()
            if (rest.isNotEmpty() && rest[0] != '#' && (isItem(rest) || keyEnd(rest) >= 0)) {
                val inner = indent + l.text.length - l.text.drop(1).trimStart().length
                lines[pos] = Line(inner, rest, l.raw, l.number)
                out += node(inner, depth + 1)
            } else {
                pos++
                out += value(rest, indent, depth, false)
            }
        }
        return out
    }

    /** What follows a ':' or '-', which may go on over the next lines. */
    private fun value(rest: String, parent: Int, depth: Int, inMap: Boolean): Any? {
        if (rest.isEmpty() || rest[0] == '#') {
            skip()
            val l = lines.getOrNull(pos) ?: return null
            if (l.indent > parent) return node(l.indent, depth + 1)
            if (inMap && l.indent == parent && isItem(l.text)) return items(l.indent, depth + 1)
            return null
        }
        return when (rest[0]) {
            '|', '>' -> block(rest, parent)
            '&', '*', '!', '%', '@', '`' -> fail("anchors, aliases and tags are not supported")
            '"', '\'' -> quoted(rest, true)
            '[', '{' -> flow(rest)
            else -> {
                val b = StringBuilder(uncomment(rest))
                while (true) {
                    val l = lines.getOrNull(pos) ?: break
                    if (l.text.isEmpty() || l.text[0] == '#' || l.indent <= parent) break
                    if (keyEnd(l.text) >= 0) fail("unexpected 'name: value'")
                    b.append(' ').append(uncomment(l.text))
                    pos++
                }
                plain(b.toString())
            }
        }
    }

    private fun uncomment(t: String): String = t.indexOf(" #").let { if (it < 0) t else t.substring(0, it).trimEnd() }

    private fun quoted(first: String, multiline: Boolean): String {
        val q = first[0]
        val b = StringBuilder()
        var t = first
        var i = 1
        while (true) {
            if (i >= t.length) {
                if (!multiline) fail("unfinished text")
                var blank = 0
                while (pos < lines.size && lines[pos].text.isEmpty()) { blank++; pos++ }
                if (pos >= lines.size) fail("unfinished text")
                if (blank > 0) repeat(blank) { b.append('\n') } else b.append(' ')
                t = lines[pos++].text
                i = 0
                continue
            }
            val c = t[i]
            if (c == q) {
                if (q == '\'' && i + 1 < t.length && t[i + 1] == '\'') { b.append('\''); i += 2; continue }
                val after = t.substring(i + 1).trim()
                if (after.isNotEmpty() && after[0] != '#') fail("extra text after a quote")
                return b.toString()
            }
            if (q == '"' && c == '\\') {
                if (i + 1 == t.length) {
                    if (!multiline || pos >= lines.size) fail("unfinished text")
                    t = lines[pos++].text
                    i = 0
                    continue
                }
                i = escape(t, i + 1, b)
                continue
            }
            b.append(c)
            i++
        }
    }

    /** Appends the escape whose letter is at [i]; returns the index after it. */
    private fun escape(t: String, i: Int, b: StringBuilder): Int {
        val hex = when (t[i]) { 'x' -> 2; 'u' -> 4; 'U' -> 8; else -> 0 }
        if (hex > 0) {
            val code = if (i + 1 + hex <= t.length) t.substring(i + 1, i + 1 + hex).toLongOrNull(16) else null
            if (code == null || code !in 0..0x10FFFF) fail("bad escape")
            b.appendCodePoint(code.toInt())
            return i + 1 + hex
        }
        b.append(
            when (t[i]) {
                'n' -> '\n'; 't' -> '\t'; 'r' -> '\r'; '0' -> '\u0000'; 'a' -> '\u0007'; 'b' -> '\b'
                'e' -> '\u001B'; 'f' -> '\u000C'; 'v' -> '\u000B'; 'N' -> '\u0085'; '_' -> '\u00A0'
                'L' -> '\u2028'; 'P' -> '\u2029'; ' ', '"', '/', '\\' -> t[i]
                else -> fail("bad escape")
            },
        )
        return i + 1
    }

    private fun block(head: String, parent: Int): String {
        val h = uncomment(head)
        if (h.drop(1).any { it !in "+-123456789" } || h.length > 3) fail("bad text marker")
        var indent = h.firstOrNull { it in '1'..'9' }?.let { parent.coerceAtLeast(0) + (it - '0') } ?: -1
        val body = ArrayList<String>()
        while (pos < lines.size) {
            val l = lines[pos]
            if (l.text.isEmpty()) { body += ""; pos++; continue }
            if (indent < 0 && l.indent > parent) indent = l.indent
            if (indent < 0 || l.indent < indent) break
            body += l.raw.substring(indent)
            pos++
        }
        var trailing = 0
        while (body.isNotEmpty() && body.last().isEmpty()) { body.removeAt(body.size - 1); trailing++ }
        val b = StringBuilder()
        body.forEachIndexed { k, s ->
            if (h[0] == '|') { if (k > 0) b.append('\n') }
            else if (s.isEmpty()) b.append('\n')
            else if (k > 0 && body[k - 1].isNotEmpty()) b.append(' ')
            b.append(s)
        }
        if ('-' !in h && body.isNotEmpty()) b.append('\n')
        if ('+' in h) repeat(trailing) { b.append('\n') }
        return b.toString()
    }

    private fun flow(first: String): Any? {
        val b = StringBuilder(first)
        var open = 0
        var i = 0
        while (true) {
            if (i >= b.length) {
                if (pos >= lines.size) fail("unfinished list")
                b.append(' ').append(lines[pos++].text)
            }
            val c = b[i]
            if (c == '"' || c == '\'') {
                val end = closing(b.toString(), i)
                if (end < 0) fail("unfinished text in a list")
                i = end
            } else if (c == '[' || c == '{') { if (++open > Limits.YAML_DEPTH) fail("nested too deeply") }
            else if (c == ']' || c == '}') { if (--open == 0) break }
            i++
        }
        val after = b.substring(i + 1).trim()
        if (after.isNotEmpty() && after[0] != '#') fail("extra text after a list")
        return Flow(b.substring(0, i + 1)).read()
    }

    private inner class Flow(val s: String) {
        var i = 0

        fun space() { while (i < s.length && s[i] == ' ') i++ }

        fun read(): Any? {
            space()
            if (i >= s.length) fail("unfinished list")
            return when (s[i]) {
                '[' -> {
                    i++
                    val out = ArrayList<Any?>()
                    while (true) {
                        space()
                        if (i < s.length && s[i] == ']') { i++; return out }
                        out += read()
                        separator(']')
                    }
                    @Suppress("UNREACHABLE_CODE") out
                }
                '{' -> {
                    i++
                    val out = LinkedHashMap<String, Any?>()
                    while (true) {
                        space()
                        if (i < s.length && s[i] == '}') { i++; return out }
                        val key = scalar(true).text()
                        space()
                        if (i < s.length && s[i] == ':') { i++; out[key] = read() } else out[key] = null
                        separator('}')
                    }
                    @Suppress("UNREACHABLE_CODE") out
                }
                else -> scalar(false)
            }
        }

        private fun separator(close: Char) {
            space()
            if (i < s.length && s[i] == ',') i++
            else if (i >= s.length || s[i] != close) fail("expected ',' or '$close'")
        }

        private fun scalar(key: Boolean): Any? {
            if (i >= s.length) fail("unfinished list")
            if (s[i] == '"' || s[i] == '\'') {
                val end = closing(s, i)
                if (end < 0) fail("unfinished text in a list")
                return quoted(s.substring(i, end + 1), false).also { i = end + 1 }
            }
            if (s[i] in "&*!") fail("anchors, aliases and tags are not supported")
            val from = i
            while (i < s.length && s[i] !in ",[]{}" && !(s[i] == ':' && (key || i + 1 == s.length || s[i + 1] == ' '))) i++
            if (i == from && !key) fail("empty entry in a list")
            return plain(s.substring(from, i).trim())
        }
    }

    companion object {
        private val NUMBER = Regex("[-+]?(\\d+(\\.\\d*)?|\\.\\d+)([eE][-+]?\\d+)?")

        private fun plain(t: String): Any? = when (t) {
            "", "~", "null", "Null", "NULL" -> null
            "true", "True", "TRUE" -> true
            "false", "False", "FALSE" -> false
            else -> if (t.length < 40 && NUMBER.matches(t)) RawNumber(t.toDouble(), t) else t
        }

        fun parse(bytes: ByteArray): Any? {
            if (bytes.size > Limits.YAML_BYTES) bad("YAML: ${bytes.size} bytes is too large to read safely")
            val text = utf8(bytes, "YAML")
            if (text.count { it == '[' || it == '{' } > Limits.YAML_FLOWS) bad("YAML: too many lists")
            val p = Yaml(text)
            p.skip()
            if (p.pos < p.lines.size && p.lines[p.pos].text == "---") { p.pos++; p.skip() }
            if (p.pos >= p.lines.size) return null
            val v = p.node(p.lines[p.pos].indent, 0)
            p.skip()
            if (p.pos < p.lines.size && p.lines[p.pos].text != "...") p.fail("unexpected text")
            return v
        }
    }
}
