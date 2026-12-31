package fingersonfire.app

import android.opengl.GLES30.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import fingersonfire.gfx.Blend
import fingersonfire.gfx.Gfx

/** Carries out the game's drawing in OpenGL ES 3. Belongs to the drawing thread. */
class Gles : Gfx {
    private class Program(val id: Int) { val places = HashMap<String, Int>() }
    private class Mesh(val array: Int, val vertices: Int, val indices: Int, val count: Int, val attributes: Int, val more: Int)
    private class Picture(val texture: Int, val frame: Int = 0, val depth: Int = 0)

    private val made = HashMap<Int, Any>()
    private var ids = 0
    private var now: Program? = null
    private val one = IntArray(1)
    private val half: Boolean
    private var room: FloatBuffer = floats(4096)

    init {
        val all = (0 until glInt(GL_NUM_EXTENSIONS)).mapNotNull { glGetStringi(GL_EXTENSIONS, it) }.toSet()
        // Light brighter than white needs targets of half floats. Nearly every device has them; without, glow is weaker.
        half = "GL_EXT_color_buffer_half_float" in all || "GL_EXT_color_buffer_float" in all
        glDisable(GL_CULL_FACE)
        glDepthFunc(GL_LEQUAL)
        glPixelStorei(GL_UNPACK_ALIGNMENT, 1)
    }

    private fun glInt(what: Int): Int { glGetIntegerv(what, one, 0); return one[0] }
    private fun keep(x: Any) = (++ids).also { made[it] = x }
    private inline fun <reified T> get(id: Int): T = made[id] as? T ?: error("$id is not there")
    private fun floats(n: Int): FloatBuffer = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private fun direct(v: FloatArray, n: Int = v.size): FloatBuffer { if (room.capacity() < n) room = floats(maxOf(n, room.capacity() * 2)); room.clear(); room.put(v, 0, n); room.flip(); return room }
    private fun bytes(b: ByteArray): ByteBuffer = ByteBuffer.allocateDirect(b.size).also { it.put(b); it.flip() }

    override fun shader(vertex: String, fragment: String): Int {
        val p = glCreateProgram()
        for ((kind, text) in listOf(GL_VERTEX_SHADER to vertex, GL_FRAGMENT_SHADER to fragment)) {
            val s = glCreateShader(kind)
            glShaderSource(s, text.trimIndent())
            glCompileShader(s)
            glGetShaderiv(s, GL_COMPILE_STATUS, one, 0)
            check(one[0] != 0) { "shader: ${glGetShaderInfoLog(s)}" }
            glAttachShader(p, s)
            glDeleteShader(s)
        }
        glLinkProgram(p)
        glGetProgramiv(p, GL_LINK_STATUS, one, 0)
        check(one[0] != 0) { "shader: ${glGetProgramInfoLog(p)}" }
        return keep(Program(p))
    }

    private fun attributes(layout: IntArray, first: Int, each: Int) {
        val stride = layout.sum() * 4
        var at = 0
        for ((k, n) in layout.withIndex()) {
            glEnableVertexAttribArray(first + k)
            glVertexAttribPointer(first + k, n, GL_FLOAT, false, stride, at)
            glVertexAttribDivisor(first + k, each)
            at += n * 4
        }
    }

    override fun mesh(layout: IntArray, vertices: FloatArray, indices: IntArray): Int {
        glGenVertexArrays(1, one, 0)
        val array = one[0]
        glBindVertexArray(array)
        val b = IntArray(3)
        glGenBuffers(3, b, 0)
        glBindBuffer(GL_ARRAY_BUFFER, b[0])
        glBufferData(GL_ARRAY_BUFFER, vertices.size * 4, direct(vertices), GL_STATIC_DRAW)
        attributes(layout, 0, 0)
        glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, b[1])
        val ix = ByteBuffer.allocateDirect(indices.size * 4).order(ByteOrder.nativeOrder()).asIntBuffer()
        ix.put(indices)
        ix.flip()
        glBufferData(GL_ELEMENT_ARRAY_BUFFER, indices.size * 4, ix, GL_STATIC_DRAW)
        glBindVertexArray(0)
        return keep(Mesh(array, b[0], b[1], indices.size, layout.size, b[2]))
    }

    private fun filter(min: Int, mag: Int) { glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, min); glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, mag) }

    override fun texture(width: Int, height: Int, pixels: ByteArray, single: Boolean): Int {
        glGenTextures(1, one, 0)
        val t = one[0]
        glActiveTexture(GL_TEXTURE0)
        glBindTexture(GL_TEXTURE_2D, t)
        glTexImage2D(GL_TEXTURE_2D, 0, if (single) GL_R8 else GL_RGBA8, width, height, 0, if (single) GL_RED else GL_RGBA, GL_UNSIGNED_BYTE, bytes(pixels))
        glGenerateMipmap(GL_TEXTURE_2D)
        filter(GL_LINEAR_MIPMAP_LINEAR, GL_LINEAR)
        return keep(Picture(t))
    }

    override fun floats(id: Int, width: Int, height: Int, data: FloatArray): Int {
        val old = if (id == 0) null else get<Picture>(id)
        glActiveTexture(GL_TEXTURE0)
        if (old != null) {
            glBindTexture(GL_TEXTURE_2D, old.texture)
            glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, width, height, GL_RGBA, GL_FLOAT, direct(data))
            return id
        }
        glGenTextures(1, one, 0)
        glBindTexture(GL_TEXTURE_2D, one[0])
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA32F, width, height, 0, GL_RGBA, GL_FLOAT, direct(data))
        filter(GL_NEAREST, GL_NEAREST)
        return keep(Picture(one[0]))
    }

    override fun target(width: Int, height: Int, depth: Boolean): Int {
        glGenTextures(1, one, 0)
        val t = one[0]
        glActiveTexture(GL_TEXTURE0)
        glBindTexture(GL_TEXTURE_2D, t)
        if (half) glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA16F, width, height, 0, GL_RGBA, GL_HALF_FLOAT, null)
        else glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, width, height, 0, GL_RGBA, GL_UNSIGNED_BYTE, null)
        filter(GL_LINEAR, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
        glGenFramebuffers(1, one, 0)
        val f = one[0]
        glBindFramebuffer(GL_FRAMEBUFFER, f)
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, t, 0)
        var d = 0
        if (depth) {
            glGenRenderbuffers(1, one, 0)
            d = one[0]
            glBindRenderbuffer(GL_RENDERBUFFER, d)
            glRenderbufferStorage(GL_RENDERBUFFER, GL_DEPTH_COMPONENT24, width, height)
            glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, d)
        }
        check(glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE) { "a target of $width by $height could not be made" }
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
        return keep(Picture(t, f, d))
    }

    override fun free(id: Int) {
        when (val x = made.remove(id)) {
            is Program -> glDeleteProgram(x.id)
            is Mesh -> { one[0] = x.array; glDeleteVertexArrays(1, one, 0); glDeleteBuffers(3, intArrayOf(x.vertices, x.indices, x.more), 0) }
            is Picture -> {
                one[0] = x.texture
                glDeleteTextures(1, one, 0)
                if (x.frame != 0) { one[0] = x.frame; glDeleteFramebuffers(1, one, 0) }
                if (x.depth != 0) { one[0] = x.depth; glDeleteRenderbuffers(1, one, 0) }
            }
        }
    }

    override fun begin(target: Int, width: Int, height: Int, clear: FloatArray?) {
        glBindFramebuffer(GL_FRAMEBUFFER, if (target == 0) 0 else get<Picture>(target).frame)
        glViewport(0, 0, width, height)
        if (clear != null) { glDepthMask(true); glClearColor(clear[0], clear[1], clear[2], clear[3]); glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT) }
    }

    override fun use(shader: Int) { now = get<Program>(shader).also { glUseProgram(it.id) } }

    private fun place(name: String): Int { val p = now!!; return p.places.getOrPut(name) { glGetUniformLocation(p.id, name) } }

    override fun set(name: String, x: Float) {
        val u = place(name)
        if (u >= 0) glUniform1f(u, x)
    }

    override fun set(name: String, x: Float, y: Float) {
        val u = place(name)
        if (u >= 0) glUniform2f(u, x, y)
    }

    override fun set(name: String, x: Float, y: Float, z: Float) {
        val u = place(name)
        if (u >= 0) glUniform3f(u, x, y, z)
    }

    override fun set(name: String, x: Float, y: Float, z: Float, w: Float) {
        val u = place(name)
        if (u >= 0) glUniform4f(u, x, y, z, w)
    }

    override fun set(name: String, vararg v: Float) {
        val u = place(name)
        if (u < 0) return
        when (v.size) { 1 -> glUniform1f(u, v[0]); 2 -> glUniform2f(u, v[0], v[1]); 3 -> glUniform3f(u, v[0], v[1], v[2]); 4 -> glUniform4f(u, v[0], v[1], v[2], v[3]); else -> glUniform1fv(u, v.size, v, 0) }
    }

    override fun matrix(name: String, m: FloatArray) { val u = place(name); if (u >= 0) glUniformMatrix4fv(u, 1, false, m, 0) }

    override fun texture(name: String, unit: Int, texture: Int) {
        glActiveTexture(GL_TEXTURE0 + unit)
        glBindTexture(GL_TEXTURE_2D, get<Picture>(texture).texture)
        val u = place(name)
        if (u >= 0) glUniform1i(u, unit)
    }

    override fun state(blend: Blend, depthTest: Boolean, depthWrite: Boolean) {
        when (blend) {
            Blend.NONE -> glDisable(GL_BLEND)
            Blend.ALPHA -> { glEnable(GL_BLEND); glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ONE_MINUS_SRC_ALPHA) }
            Blend.ADD -> { glEnable(GL_BLEND); glBlendFunc(GL_ONE, GL_ONE) }
        }
        if (depthTest) glEnable(GL_DEPTH_TEST) else glDisable(GL_DEPTH_TEST)
        glDepthMask(depthWrite)
    }

    override fun draw(mesh: Int) {
        val m = get<Mesh>(mesh)
        glBindVertexArray(m.array)
        glDrawElements(GL_TRIANGLES, m.count, GL_UNSIGNED_INT, 0)
    }

    override fun drawMany(mesh: Int, layout: IntArray, data: FloatArray, count: Int) {
        val m = get<Mesh>(mesh)
        val n = count * layout.sum()
        glBindVertexArray(m.array)
        glBindBuffer(GL_ARRAY_BUFFER, m.more)
        // A new store each time: the last one may still be in use by the frame before.
        glBufferData(GL_ARRAY_BUFFER, n * 4, direct(data, n), GL_STREAM_DRAW)
        attributes(layout, m.attributes, 1)
        glDrawElementsInstanced(GL_TRIANGLES, m.count, GL_UNSIGNED_INT, 0, count)
        for (k in layout.indices) glDisableVertexAttribArray(m.attributes + k)
    }
}
