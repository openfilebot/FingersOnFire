package fingersonfire.test

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import fingersonfire.gfx.*

/** Writes down every drawing call as a web page that carries them out again in WebGL 2. */
class Recorder(private val width: Int, private val height: Int) : Gfx {
    private val calls = StringBuilder(); private val things = StringBuilder(); private var ids = 0; private var drawing = false
    private fun making() = check(!drawing) { "something is being made in the middle of a frame" }
    private fun f(v: FloatArray, n: Int = v.size): String { val b = ByteBuffer.allocate(n * 4).order(ByteOrder.LITTLE_ENDIAN); for (i in 0 until n) b.putFloat(v[i]); return "\"" + Base64.getEncoder().encodeToString(b.array()) + "\"" }
    private fun text(s: String) = "\"" + s.trimIndent().replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""
    private fun call(name: String, vararg a: Any?) { val calls = if (name in MAKES) things else calls; calls.append("[\"").append(name).append('"'); for (x in a) calls.append(',').append(if (x is String && !x.startsWith("\"")) "\"$x\"" else x); calls.append("],\n") }
    override fun shader(vertex: String, fragment: String) = (++ids).also { call("shader", it, text(vertex), text(fragment)) }
    override fun mesh(layout: IntArray, vertices: FloatArray, indices: IntArray) = (++ids).also { call("mesh", it, layout.toList(), f(vertices), indices.toList()) }
    override fun texture(width: Int, height: Int, pixels: ByteArray, single: Boolean) = (++ids).also { call("texture", it, width, height, "\"" + Base64.getEncoder().encodeToString(pixels) + "\"", single) }
    override fun free(id: Int) = call("free", id)
    override fun floats(id: Int, width: Int, height: Int, data: FloatArray) = (if (id == 0) ++ids else id).also { call("floats", it, width, height, f(data)) }
    override fun target(width: Int, height: Int, depth: Boolean) = making().let { ++ids }.also { call("target", it, width, height, depth) }
    override fun begin(target: Int, width: Int, height: Int, clear: FloatArray?) { drawing = true; call("begin", target, width, height, clear?.toList()) }
    override fun use(shader: Int) = call("use", shader)
    override fun set(name: String, vararg v: Float) = call("set", name, v.toList())
    override fun matrix(name: String, m: FloatArray) = call("matrix", name, m.toList())
    override fun texture(name: String, unit: Int, texture: Int) = call("bind", name, unit, texture)
    override fun state(blend: Blend, depthTest: Boolean, depthWrite: Boolean) = call("state", blend.ordinal, depthTest, depthWrite)
    override fun draw(mesh: Int) = call("draw", mesh)
    override fun drawMany(mesh: Int, layout: IntArray, data: FloatArray, count: Int) = call("many", mesh, layout.toList(), f(data, count * layout.sum()), count)

    /** Forgets what was drawn so far, to keep only the next frame. */
    fun fresh() { calls.setLength(0); drawing = false }
    fun last() = calls.toString()

    /** Several frames in one page, which draws each and reads how bright every part of the picture is. The page's text is then one line a frame of 32 by 18 brightnesses, from 0 to 99. */
    fun saveFilm(frames: List<String>, to: File) {
        save(to); val page = to.readText().replace(Regex("\\[\"free\",\\d+]"), "[\"none\"]"); // what was let go in the meantime is still needed for the frames before
        val a = page.indexOf("for(const[n,...a]of calls)"); val b = page.indexOf("document.title=")
        to.writeText(page.substring(0, a).replace(calls.toString(), "") + """for(const[n,...a]of calls)R[n](...a);
const small=g.createFramebuffer(),st=g.createTexture();g.bindTexture(g.TEXTURE_2D,st);g.texImage2D(g.TEXTURE_2D,0,g.RGBA8,$width,$height,0,g.RGBA,g.UNSIGNED_BYTE,null);const out=[];const px=new Uint8Array($width*$height*4);const lin=new Float32Array(256).map((_,i)=>i<11?i/255/12.92:Math.pow((i/255+.055)/1.055,2.4));
const frames=[${frames.joinToString(",\n") { "[$it]" }}];
for(const f of frames){for(const[n,...a]of f){try{R[n](...a)}catch(x){if(n!='free')errs.push(n+' '+x)}};g.bindFramebuffer(g.FRAMEBUFFER,null);g.readPixels(0,0,$width,$height,g.RGBA,g.UNSIGNED_BYTE,px);const s=new Float32Array(32*18),c=new Float32Array(32*18);for(let y=0;y<$height;y+=2)for(let x=0;x<$width;x+=2){const i=(y*$width+x)*4,k=(Math.floor(y*18/$height))*32+Math.floor(x*32/$width);s[k]+=.2126*lin[px[i]]+.7152*lin[px[i+1]]+.0722*lin[px[i+2]];c[k]++}out.push(Array.from(s,(v,k)=>Math.min(99,Math.round(v/c[k]*100))).join(' '))}
const e=g.getError();document.body.innerHTML='<pre id=errors>'+(errs.length||e?'FAILED '+errs.join(' ')+e:out.join('\n'))+'</pre>';</script></body>""")
    }

    private companion object { val MAKES = setOf("shader", "mesh", "texture", "floats", "target", "free") }

    fun save(to: File) = to.writeText("""<!doctype html><body style="margin:0;background:#000"><canvas id=c width=$width height=$height style="display:block"></canvas><script>
const calls=[$things$calls];
const g=c.getContext('webgl2',{antialias:false,alpha:false,preserveDrawingBuffer:true});g.getExtension('EXT_color_buffer_float');g.getExtension('OES_texture_float_linear');
const O={},errs=[];let P=null;const B=s=>Uint8Array.from(atob(s),x=>x.charCodeAt(0)),F=s=>new Float32Array(B(s).buffer);
const U=n=>P.u[n]===undefined?(P.u[n]=g.getUniformLocation(P.p,n)):P.u[n];
function attribs(layout,from,div){let s=layout.reduce((a,b)=>a+b,0)*4,o=0;layout.forEach((n,i)=>{g.enableVertexAttribArray(from+i);g.vertexAttribPointer(from+i,n,g.FLOAT,false,s,o);g.vertexAttribDivisor(from+i,div);o+=n*4})}
const R={none(){},shader(id,v,f){const p=g.createProgram();for(const[t,s]of[[g.VERTEX_SHADER,v],[g.FRAGMENT_SHADER,f]]){const x=g.createShader(t);g.shaderSource(x,s);g.compileShader(x);if(!g.getShaderParameter(x,g.COMPILE_STATUS))errs.push('shader '+id+': '+g.getShaderInfoLog(x));g.attachShader(p,x)}g.linkProgram(p);if(!g.getProgramParameter(p,g.LINK_STATUS))errs.push('link '+id+': '+g.getProgramInfoLog(p));O[id]={p,u:{}}},
mesh(id,l,v,ix){const a=g.createVertexArray();g.bindVertexArray(a);g.bindBuffer(g.ARRAY_BUFFER,g.createBuffer());g.bufferData(g.ARRAY_BUFFER,F(v),g.STATIC_DRAW);attribs(l,0,0);g.bindBuffer(g.ELEMENT_ARRAY_BUFFER,g.createBuffer());g.bufferData(g.ELEMENT_ARRAY_BUFFER,new Uint32Array(ix),g.STATIC_DRAW);O[id]={a,n:ix.length,k:l.length,b:g.createBuffer()}},
texture(id,w,h,d,one){const t=g.createTexture();g.bindTexture(g.TEXTURE_2D,t);g.pixelStorei(g.UNPACK_ALIGNMENT,1);one?g.texImage2D(g.TEXTURE_2D,0,g.R8,w,h,0,g.RED,g.UNSIGNED_BYTE,B(d)):g.texImage2D(g.TEXTURE_2D,0,g.RGBA8,w,h,0,g.RGBA,g.UNSIGNED_BYTE,B(d));g.generateMipmap(g.TEXTURE_2D);g.texParameteri(g.TEXTURE_2D,g.TEXTURE_MIN_FILTER,g.LINEAR_MIPMAP_LINEAR);O[id]={t}},
free(id){const o=O[id];if(o.t)g.deleteTexture(o.t);if(o.f)g.deleteFramebuffer(o.f);if(o.p)g.deleteProgram(o.p);if(o.a)g.deleteVertexArray(o.a);delete O[id]},
floats(id,w,h,d){const t=O[id]?O[id].t:g.createTexture();g.bindTexture(g.TEXTURE_2D,t);g.texImage2D(g.TEXTURE_2D,0,g.RGBA32F,w,h,0,g.RGBA,g.FLOAT,F(d));g.texParameteri(g.TEXTURE_2D,g.TEXTURE_MIN_FILTER,g.NEAREST);g.texParameteri(g.TEXTURE_2D,g.TEXTURE_MAG_FILTER,g.NEAREST);O[id]={t}},
target(id,w,h,z){const t=g.createTexture(),f=g.createFramebuffer();g.bindTexture(g.TEXTURE_2D,t);g.texImage2D(g.TEXTURE_2D,0,g.RGBA16F,w,h,0,g.RGBA,g.HALF_FLOAT,null);for(const[k,v]of[[g.TEXTURE_MIN_FILTER,g.LINEAR],[g.TEXTURE_MAG_FILTER,g.LINEAR],[g.TEXTURE_WRAP_S,g.CLAMP_TO_EDGE],[g.TEXTURE_WRAP_T,g.CLAMP_TO_EDGE]])g.texParameteri(g.TEXTURE_2D,k,v);g.bindFramebuffer(g.FRAMEBUFFER,f);g.framebufferTexture2D(g.FRAMEBUFFER,g.COLOR_ATTACHMENT0,g.TEXTURE_2D,t,0);if(z){const r=g.createRenderbuffer();g.bindRenderbuffer(g.RENDERBUFFER,r);g.renderbufferStorage(g.RENDERBUFFER,g.DEPTH_COMPONENT24,w,h);g.framebufferRenderbuffer(g.FRAMEBUFFER,g.DEPTH_ATTACHMENT,g.RENDERBUFFER,r)}if(g.checkFramebufferStatus(g.FRAMEBUFFER)!==g.FRAMEBUFFER_COMPLETE)errs.push('target '+id);O[id]={t,f}},
begin(id,w,h,cl){g.bindFramebuffer(g.FRAMEBUFFER,id?O[id].f:null);g.viewport(0,0,w,h);if(cl){g.depthMask(true);g.clearColor(...cl);g.clear(g.COLOR_BUFFER_BIT|g.DEPTH_BUFFER_BIT)}},
use(id){P=O[id];g.useProgram(P.p)},set(n,v){const u=U(n);if(!u)return;if(v.length>4)g.uniform1fv(u,v);else g['uniform'+v.length+'f'](u,...v)},matrix(n,m){g.uniformMatrix4fv(U(n),false,m)},
bind(n,k,id){g.activeTexture(g.TEXTURE0+k);g.bindTexture(g.TEXTURE_2D,O[id].t);g.uniform1i(U(n),k)},
state(b,t,w){b?g.enable(g.BLEND):g.disable(g.BLEND);if(b==1)g.blendFuncSeparate(g.SRC_ALPHA,g.ONE_MINUS_SRC_ALPHA,g.ONE,g.ONE_MINUS_SRC_ALPHA);if(b==2)g.blendFunc(g.ONE,g.ONE);t?g.enable(g.DEPTH_TEST):g.disable(g.DEPTH_TEST);g.depthMask(w)},
draw(id){const m=O[id];g.bindVertexArray(m.a);g.drawElements(g.TRIANGLES,m.n,g.UNSIGNED_INT,0)},
many(id,l,d,n){const m=O[id];g.bindVertexArray(m.a);g.bindBuffer(g.ARRAY_BUFFER,m.b);g.bufferData(g.ARRAY_BUFFER,F(d),g.STREAM_DRAW);attribs(l,m.k,1);g.drawElementsInstanced(g.TRIANGLES,m.n,g.UNSIGNED_INT,0,n);l.forEach((_,i)=>g.disableVertexAttribArray(m.k+i))}};
for(const[n,...a]of calls){R[n](...a);const e=g.getError();if(e){errs.push(n+' '+JSON.stringify(a).slice(0,80)+' error '+e);if(errs.length>8)break}}
document.title=errs.length?'FAILED':'ok';if(errs.length)document.body.insertAdjacentHTML('beforeend','<pre id=errors style="color:#f66;position:absolute;top:0">'+errs.join('\n').replace(/</g,'&lt;')+'</pre>');
</script></body>""")
}
