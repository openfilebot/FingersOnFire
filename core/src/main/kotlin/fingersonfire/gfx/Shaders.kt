package fingersonfire.gfx

/** Every shader of the highway, in GLSL ES 3.00. Colours are linear light; above 1 is what glows. */
object Shaders {
    private const val HEAD = "#version 300 es\nprecision highp float;\n"

    private const val NOISE = """
float hash(vec2 p){ vec3 q=fract(vec3(p.xyx)*.1031); q+=dot(q,q.yzx+33.33); return fract((q.x+q.y)*q.z); }
float noise(vec2 p){ vec2 i=floor(p),f=fract(p); f=f*f*(3.-2.*f); return mix(mix(hash(i),hash(i+vec2(1,0)),f.x),mix(hash(i+vec2(0,1)),hash(i+vec2(1,1)),f.x),f.y); }
float fbm(vec2 p){ float s=0.,a=.5; for(int i=0;i<5;i++){ s+=a*noise(p); p=p*2.03+vec2(17.,9.); a*=.5; } return s; }
"""

    /** Covers the picture; uv from the bottom left. */
    const val FULL_VS = HEAD + "layout(location=0) in vec2 p; out vec2 uv; void main(){ uv=p; gl_Position=vec4(p*2.-1.,0.,1.); }"

    /** The sky over the stage: night, drifting light, beams that move with the music, and a crowd on both sides. */
    const val SKY_FS = HEAD + NOISE + """
in vec2 uv; out vec4 o; uniform float uTime,uBeat,uHeat,uAspect,uHorizon,uSky; uniform vec3 uA,uB,uC;
float beam(vec2 p,vec2 at,float a,float w){ vec2 d=p-at; float r=length(d); float t=atan(d.x,d.y)-a; return exp(-t*t/(w*w))*exp(-r*2.2)*smoothstep(0.,.05,r); }
void main(){
  vec2 p=vec2((uv.x-.5)*uAspect,uv.y-uHorizon);
  float up=max(p.y,0.);
  vec3 c=mix(uA*.10+uB*.02,uB*.008,smoothstep(0.,.22,up));
  float n=fbm(vec2(p.x*1.6+uTime*.02,up*5.-uTime*.03)); float m=fbm(vec2(p.x*3.1-uTime*.035,up*8.+n*2.));
  float veil=pow(smoothstep(.38,.95,n*.62+m*.5),2.)*smoothstep(.0,.05,up);
  c+=mix(uB,uC,smoothstep(.3,.7,m))*veil*(.20+.12*uBeat+.15*uHeat);
  vec2 s=p*110.; float st=hash(floor(s)); float tw=.6+.4*sin(uTime*3.+st*60.);
  c+=vec3(.8,.9,1.)*smoothstep(.99,1.,st)*tw*smoothstep(.03,.15,up)*(1.-smoothstep(.0,.45,length(fract(s)-.5)))*.8;
  if(uSky>1.5){ // space: many stars, a planet with a lit edge, a ring about it
    vec2 s2=p*52.; float s3=hash(floor(s2)+9.); c+=mix(uB,vec3(1.),.6)*smoothstep(.975,1.,s3)*(1.-smoothstep(.0,.35,length(fract(s2)-.5)))*step(0.,p.y);
    vec2 q=p-vec2(.26*uAspect,.105); float r=length(q); float R=.085; float inside=1.-smoothstep(R-.0015,R+.0015,r);
    vec3 nrm=vec3(q/R,sqrt(max(0.,1.-r*r/(R*R)))); float li=max(0.,dot(nrm,normalize(vec3(-.7,.5,.25)))); float ba=fbm(vec2(q.x*10.+nrm.y*2.,q.y*46.));
    c=mix(c,mix(uA*.7,uB*.55,ba)*(.03+1.1*li)+uC*pow(1.-nrm.z,3.)*.35*li,inside); c+=uB*exp(-max(r-R,0.)*60.)*.10*step(R,r);
    vec2 e=vec2(q.x*.94+q.y*.34,(q.y*.94-q.x*.34)*4.2); float er=length(e); float hoop=smoothstep(.115,.12,er)*(1.-smoothstep(.165,.17,er))*(.55+.45*sin(er*620.)); float front=step(e.y,0.); c+=mix(uC,vec3(1.),.4)*hoop*.22*max(front,1.-inside); }
  if(uSky>.5&&uSky<1.5){ // ember: smoke lit from below, sparks rising
    c+=mix(uA,uC,m)*pow(smoothstep(.25,.9,n),2.)*exp(-up*9.)*(.55+.35*uBeat);
    for(int k=0;k<3;k++){ float f=float(k); float sc=16.+f*9.; vec2 g=vec2(p.x*sc+sin(uTime*.7+p.y*14.+f)*.6,p.y*sc-uTime*(1.1+f*.5)); float h=hash(floor(g)+f*17.); vec2 d=fract(g)-.5-.3*vec2(sin(h*40.),cos(h*30.));
      c+=mix(uC,vec3(1.,.8,.4),h)*smoothstep(.90,1.,h)*exp(-dot(d,d)*160.)*smoothstep(.0,.03,up)*exp(-up*4.)*2.4; } }
  float sw=sin(uTime*.55)*.32;
  for(int i=0;i<6;i++){ float k=float(i); float side=i<3?-1.:1.; float j=mod(k,3.); vec2 at=vec2(side*(.20+.19*j)*uAspect,-.015);
    vec3 col=i%2==0?uB:uC; c+=col*beam(p,at,-side*(.25+.22*j)+sw*(mod(k,2.)*2.-1.)*(1.+.3*j),.030+.012*uBeat)*(.35+.65*uBeat+.4*uHeat)*(uSky>.5?.35:1.); }
  float g=exp(-abs(p.y)*26.)*exp(-p.x*p.x*2.2); c+=(uA*.55+uC*.25)*g*(.8+.5*uBeat+.8*uHeat);
  if(p.y<0.) c=mix(uA*.05+uB*.012,uA*.006,smoothstep(0.,-.16,p.y))+(uA*.30+uC*.10)*exp(p.y*22.)*(.7+.3*uBeat)*exp(-p.x*p.x*1.2);
  if(uSky<1.5) for(int k=0;k<4;k++){ float f=float(k); float cell=.012+.009*f; float q=p.x/cell+f*7.3; float id=floor(q); float h=hash(vec2(id,f+3.)); float x=fract(q)-.5;
    float hop=max(0.,sin(uTime*7.+h*6.3))*.35*uBeat+.12*sin(uTime*2.2+h*20.);
    float base=-.006-.030*f-.012*f*f+(h-.5)*cell*.7+hop*cell; float y=(p.y-base)/cell;
    float head=1.-smoothstep(.26,.32,length(vec2(x,y))); float body=(1.-smoothstep(.36,.46,abs(x)))*step(y,-.15);
    float arm=step(.62,h)*(1.-smoothstep(.05,.09,abs(x-.30-.10*sin(uTime*4.+h*9.)*y)))*step(y,.95)*step(-.3,y);
    float a=max(max(head,body),arm)*smoothstep(.10+.03*f,.20+.03*f,abs(p.x)); if(base-cell>p.y) a=smoothstep(.10+.03*f,.20+.03*f,abs(p.x));
    float rimL=smoothstep(.16,.30,length(vec2(x,y)))*head*step(0.,y);
    vec3 dark=uA*.010+uB*.004; c=mix(c,dark+(uC*.35+uA*.35)*rimL*(.4+.6*uBeat)*exp(-f*.6),a);
    float ph=step(.93,hash(vec2(id,f+11.)))*exp(-dot(vec2(x-.3,y-1.),vec2(x-.3,y-1.))*40.); c+=vec3(.8,.9,1.)*ph*.5*smoothstep(.16,.24,abs(p.x)); }
  o=vec4(c,1.);
}"""

    /** Flat things in the world. Mesh: a unit square across and along. */
    const val NECK_VS = HEAD + """
layout(location=0) in vec2 p; uniform mat4 uVP; uniform vec4 uBox; out vec3 w;
void main(){ w=vec3(mix(uBox.x,uBox.y,p.x),0.,mix(uBox.z,uBox.w,p.y)); gl_Position=uVP*vec4(w,1.); }"""

    const val NECK_FS = HEAD + NOISE + """
in vec3 w; out vec4 o; uniform float uTime,uBeat,uHeat,uScroll,uFar,uHalf; uniform float uLane[18]; uniform float uLit[6]; uniform vec3 uA,uB,uC,uEye;
void main(){
  float x=w.x/uHalf; float z=w.z+uScroll;
  float grain=fbm(vec2(w.x*3.2,z*.35))*.65+noise(vec2(w.x*26.,z*1.1))*.35;
  vec3 c=mix(vec3(.010,.005,.007),vec3(.046,.021,.017),grain);
  float l=(x*.5+.5)*6.; int i=clamp(int(floor(l)),0,5); float f=fract(l)-.5;
  vec3 lane=vec3(uLane[i*3],uLane[i*3+1],uLane[i*3+2]);
  float nearK=exp(-max(w.z,0.)*.10);
  c+=lane*(.010+.022*nearK)*(1.-smoothstep(.1,.5,abs(f)));
  c+=lane*uLit[i]*.11*(1.-smoothstep(.0,.48,abs(f)))*exp(-max(w.z,0.)*.16);
  c*=1.-.55*smoothstep(.42,.5,abs(f));
  vec3 v=normalize(uEye-w); float gl=pow(1.-max(v.y,0.),4.);
  c+=mix(uA,uC,.35)*gl*(.35+.2*uBeat)*(.7+.6*grain);
  float e=smoothstep(.965,.985,abs(x));
  float run=smoothstep(.75,1.,sin(z*1.6)*.5+.5);
  c=mix(c,vec3(.02),e); c+=e*mix(uB,uC,step(0.,x))*(.35+1.5*run*(.35+uBeat*.8+uHeat));
  float a=1.-smoothstep(uFar*.72,uFar,w.z);
  o=vec4(c,a);
}"""

    /** The stage beside the neck: dark, wet and mirror-like, with light running along its joints. */
    const val FLOOR_FS = HEAD + NOISE + """
in vec3 w; out vec4 o; uniform float uTime,uBeat,uHeat,uScroll,uFar; uniform vec3 uA,uB,uC,uEye;
void main(){ float z=w.z+uScroll*.35; float wet=fbm(vec2(w.x*.7,z*.7)); vec3 v=normalize(uEye-w); float gl=pow(1.-max(v.y,0.),5.);
  vec3 side=mix(uB,uC,step(0.,w.x)); float d=abs(w.x);
  vec3 c=side*.012+uA*gl*(.10+.35*wet)*(.6+.6*uBeat);
  c+=side*exp(-max(d-4.8,0.)*.75)*(.05+.10*uBeat+.08*uHeat)*(.5+wet);
  vec2 q=vec2(abs(fract(w.x/3.2)-.5),abs(fract(z/3.2)-.5)); float j=max(smoothstep(.485,.5,q.x),smoothstep(.485,.5,q.y));
  c+=side*j*(.05+.20*uBeat*smoothstep(.6,1.,sin(z*.4-uTime*4.)))*exp(-d*.05);
  o=vec4(c,(1.-smoothstep(uFar*.45,uFar,w.z))*(1.-smoothstep(16.,34.,d))); }"""

    /** The road under the frets: dark glass that ends softly at both sides, because the neck goes on beyond it. */
    const val GLASS_FS = HEAD + NOISE + """
in vec3 w; out vec4 o; uniform float uBeat,uScroll,uFar,uHalf; uniform vec3 uA,uB,uC,uEye;
void main(){ float x=abs(w.x)/uHalf; float n=fbm(vec2(w.x*.9,(w.z+uScroll)*.5)); vec3 v=normalize(uEye-w); float gl=pow(1.-max(v.y,0.),4.);
  vec3 c=mix(vec3(.004,.006,.014),uA*.045+uB*.012,n)+mix(uA,uB,.4)*gl*(.20+.12*uBeat);
  o=vec4(c,.90*(1.-smoothstep(.82,1.,x))*(1.-smoothstep(uFar*.72,uFar,w.z))); }"""

    /** The fretboard standing at the front: dark wood that can be seen through, each string's colour lying on it. */
    const val BOARD_VS = HEAD + """
layout(location=0) in vec2 p; uniform mat4 uVP; uniform vec4 uBox; uniform float uZ; out vec3 w;
void main(){ w=vec3(mix(uBox.x,uBox.y,p.x),mix(uBox.z,uBox.w,p.y),uZ); gl_Position=uVP*vec4(w,1.); }"""

    const val BOARD_FS = HEAD + NOISE + """
in vec3 w; out vec4 o; uniform float uPan,uHigh; uniform float uLane[18]; uniform float uLit[6]; uniform float uRow[6]; uniform vec2 uHand;
void main(){ float gx=w.x+uPan; float grain=fbm(vec2(gx*.5,w.y*5.))*.7+noise(vec2(gx*2.,w.y*26.))*.3; vec3 c=mix(vec3(.012,.006,.008),vec3(.060,.030,.022),grain);
  for(int i=0;i<6;i++){ float d=(w.y-uRow[i])/.20; vec3 l=vec3(uLane[i*3],uLane[i*3+1],uLane[i*3+2]); c+=l*exp(-d*d)*(.022+uLit[i]*.055); }
  float inside=smoothstep(uHand.x-.05,uHand.x+.05,w.x)*(1.-smoothstep(uHand.y-.05,uHand.y+.05,w.x)); c*=.55+.75*inside;
  float e=smoothstep(0.,.10,w.y)*(1.-smoothstep(uHigh-.10,uHigh,w.y));
  o=vec4(c,(.74+.16*(1.-w.y/uHigh))*e); }"""

    /** A string across the picture. Mesh: the same strip as strings along it. i0: height, thickness, shake; i1: colour, glow. */
    const val ACROSS_VS = HEAD + """
layout(location=0) in vec2 p; layout(location=1) in vec4 i0; layout(location=2) in vec4 i1;
uniform mat4 uVP; uniform float uTime,uZ; uniform vec2 uEnds; out float across; out float z; out vec4 col;
void main(){ float x=mix(uEnds.x,uEnds.y,p.y); float sh=i0.z*sin(x*2.1+uTime*70.)*sin(3.1416*p.y); across=p.x; col=i1; z=abs(x)*.5;
  gl_Position=uVP*vec4(x,i0.x+p.x*(i0.y+abs(i0.z)*.4)+sh,uZ,1.); }"""

    /**
     * A chord's frame, standing on the road over the frets it needs, with the cut corners of the game's letters.
     * i0: middle, foot, place along the road, half width; i1: colour, alpha; i2: height, edge, darkness inside, light inside.
     */
    const val FRAME_VS = HEAD + """
layout(location=0) in vec2 p; layout(location=1) in vec4 i0; layout(location=2) in vec4 i1; layout(location=3) in vec4 i2;
uniform mat4 uVP; out vec2 q; flat out vec2 s; out vec4 col; flat out vec4 fx; out float z;
void main(){ s=vec2(i0.w,i2.x*.5); q=(p*2.-1.)*(s+.12); col=i1; fx=i2; z=i0.z; gl_Position=uVP*vec4(i0.x+q.x,i0.y+s.y+q.y,i0.z,1.); }"""

    const val FRAME_FS = HEAD + """
in vec2 q; flat in vec2 s; in vec4 col; flat in vec4 fx; in float z; out vec4 o; uniform float uFar;
void main(){ vec2 a=s-abs(q); float d=min(min(a.x,a.y),(a.x+a.y-.34)*.7071); float w=max(fwidth(d),.004); float in_=smoothstep(-w,w,d);
  float line=in_*(1.-smoothstep(fx.y-w,fx.y+w,d)); float soft=exp(-abs(d-fx.y*.5)*9.); float up=q.y/s.y*.5+.5;
  float dark=in_*fx.z*(.35+.65*(1.-up)); vec3 c=col.rgb*(line*1.25+soft*.22+in_*fx.w*(.25+.75*up)); float k=(1.-smoothstep(uFar*.7,uFar,z))*col.a;
  o=vec4(c/max(.001,max(dark,max(line,soft*.5))),max(dark,max(line,soft*.5))*k); }"""

    /** Round metal strings. Mesh: a strip, across from -1 to 1 and along from 0 to 1. */
    const val STRING_VS = HEAD + """
layout(location=0) in vec2 p; layout(location=1) in vec4 i0; layout(location=2) in vec4 i1;
uniform mat4 uVP; uniform float uTime,uNear,uFar; out float across; out float z; out vec4 col;
void main(){ z=mix(uNear,uFar,p.y*p.y); float sh=i0.z*sin(z*2.3+uTime*70.)*exp(-abs(z)*.09); across=p.x; col=i1;
  gl_Position=uVP*vec4(i0.x+p.x*(i0.y+abs(i0.z)*.5)+sh,.05,z,1.); }"""

    const val STRING_FS = HEAD + """
in float across,z; in vec4 col; out vec4 o; uniform float uFar;
void main(){ float n=sqrt(max(0.,1.-across*across)); float s=pow(max(0.,n*.9+across*.35),14.);
  float wound=.82+.18*sin(z*90.); vec3 c=mix(vec3(.13),col.rgb*.5,.55)*(.25+.75*n)*wound+vec3(1.)*s*.5+col.rgb*col.a*(.35+n*n*2.2);
  o=vec4(c,(1.-smoothstep(uFar*.7,uFar,z))*smoothstep(0.,.25,n)); }"""

    /** Hold trails. The same strip as strings; it climbs with a bend, shakes with vibrato and moves across with a slide. i3: height, how far across, from where on. */
    const val TRAIL_VS = HEAD + """
layout(location=0) in vec2 p; layout(location=1) in vec4 i0; layout(location=2) in vec4 i1; layout(location=3) in vec4 i2; layout(location=4) in vec4 i3;
uniform mat4 uVP; uniform float uTime; out vec2 q; out float z; out vec4 col; out vec4 fx;
void main(){ z=mix(i0.y,i0.z,p.y); q=vec2(p.x,p.y); col=i1; fx=i2; float y=.12+i3.x+i2.x*smoothstep(0.,.45,p.y);
  float x=i0.x+i2.y*sin(z*4.5-uTime*6.)*smoothstep(0.,.15,p.y)+i3.y*smoothstep(i3.z,1.,p.y);
  gl_Position=uVP*vec4(x+p.x*i0.w,y,z,1.); }"""

    const val TRAIL_FS = HEAD + NOISE + """
in vec2 q; in float z; in vec4 col; in vec4 fx; out vec4 o; uniform float uTime,uFar;
void main(){ float a=abs(q.x); float edge=smoothstep(.72,.9,a)*(1.-smoothstep(.94,1.,a)); float body=1.-smoothstep(.75,1.,a);
  float flow=fbm(vec2(q.x*2.,z*1.3-uTime*3.)); float dash=fx.w>.5?step(.5,fract(z*.9+a*.55)):0.;
  vec3 c=col.rgb*(body*(.16+.30*flow*(.4+fx.z*1.8))+edge*(1.1+fx.z*1.6)+dash*body*.35)+vec3(1.)*exp(-a*a*60.)*(.10+.9*fx.z);
  float k=(1.-smoothstep(uFar*.72,uFar,z))*col.a; o=vec4(c*k,(body*.55+edge)*k); }"""

    /** Note gems. i0: place and width; i1: colour and glow; i2: height, depth, fade, hollow. */
    const val GEM_VS = HEAD + """
layout(location=0) in vec3 p; layout(location=1) in vec3 n; layout(location=2) in vec2 t; layout(location=3) in vec4 i0; layout(location=4) in vec4 i1; layout(location=5) in vec4 i2;
uniform mat4 uVP; uniform float uStand; out vec3 w,nn; out vec2 q; out vec4 col; out vec4 fx;
void main(){ bool up=uStand>.5; vec3 P=up?vec3(p.x,p.z,-p.y):p, N=up?vec3(n.x,n.z,-n.y):n; vec3 s=up?vec3(i0.w,i2.y,i2.x):vec3(i0.w,i2.x,i2.y); w=i0.xyz+P*s; nn=normalize(N/s); q=t*2.-1.; col=i1; fx=i2; gl_Position=uVP*vec4(w,1.); }"""

    const val GEM_FS = HEAD + """
in vec3 w,nn; in vec2 q; in vec4 col; in vec4 fx; out vec4 o; uniform vec3 uEye,uA,uC; uniform float uFar,uStand;
void main(){ vec3 v=normalize(uEye-w),n=normalize(nn); float face=uStand>.5?-n.z:n.y; vec3 L=normalize(vec3(-.35,.8,-.55)); vec3 h=normalize(v+L);
  float d=max(dot(n,L),0.),s=pow(max(dot(n,h),0.),60.),r=pow(1.-max(dot(n,v),0.),3.);
  float top=smoothstep(.8,.95,face); vec3 base=col.rgb*(.10+.75*d); base=mix(base,col.rgb*.16+vec3(.012),top*.80);
  float e=max(abs(q.x),abs(q.y)*1.0); float rim=top*smoothstep(.60,.80,e);
  vec3 c=base+col.rgb*rim*((uStand>.5?.62:.9)+col.a)+vec3(1.)*s*.9+mix(uC,vec3(1.),.4)*r*.5+col.rgb*(1.-top)*(.25+col.a*.8);
  float f=smoothstep(uFar*.62,uFar,w.z); o=vec4(mix(c,uA*.6,f*.7),fx.z*(1.-smoothstep(uFar*.86,uFar,w.z))); }"""

    /** glTF models: stages, characters, guitars. Bones come from a table, so their number is not limited by the driver. */
    const val MODEL_VS = HEAD + """
layout(location=0) in vec3 p; layout(location=1) in vec3 n; layout(location=2) in vec2 t; layout(location=3) in vec4 c; layout(location=4) in vec4 j; layout(location=5) in vec4 k;
uniform mat4 uVP,uWorld; uniform float uSkinned; uniform vec3 uShiftX,uShiftY; uniform highp sampler2D uBones; out vec3 w,nn; out vec2 uv; out vec4 tint;
mat4 bone(float i){ int x=int(i)*4; return mat4(texelFetch(uBones,ivec2(x,0),0),texelFetch(uBones,ivec2(x+1,0),0),texelFetch(uBones,ivec2(x+2,0),0),texelFetch(uBones,ivec2(x+3,0),0)); }
void main(){ mat4 m=uWorld; if(uSkinned>.5) m=uWorld*(bone(j.x)*k.x+bone(j.y)*k.y+bone(j.z)*k.z+bone(j.w)*k.w);
  vec4 q=m*vec4(p,1.); w=q.xyz; nn=mat3(m)*n; uv=vec2(dot(uShiftX,vec3(t,1.)),dot(uShiftY,vec3(t,1.))); tint=c; gl_Position=uVP*q; }"""

    /** A key light from the player's side, coloured light from both sides that beats with the music, and the sky's glow. */
    const val MODEL_FS = HEAD + """
in vec3 w,nn; in vec2 uv; in vec4 tint; out vec4 o; uniform sampler2D uPic,uMetalPic,uGlowPic,uBumps,uShade; uniform vec2 uDetail; uniform vec4 uColour; uniform vec3 uSurface,uGlow,uEye,uA,uB,uC; uniform float uBeat,uFar;
vec3 lit(vec3 L,vec3 light,vec3 n,vec3 v,vec3 base,vec3 f0,float r,float metal){ float nl=max(dot(n,L),0.),nv=max(dot(n,v),1e-3); vec3 h=normalize(L+v); float nh=max(dot(n,h),0.),vh=max(dot(v,h),0.);
  float a=r*r,a2=a*a,d=nh*nh*(a2-1.)+1.; float D=a2/(3.14159*d*d); float k=(r+1.)*(r+1.)/8.; float G=1./((nl*(1.-k)+k)*(nv*(1.-k)+k)*4.); vec3 F=f0+(1.-f0)*pow(1.-vh,5.);
  return (base*(1.-metal)/3.14159*(1.-F)+D*G*F)*light*nl; }
void main(){ vec4 b=texture(uPic,uv); b.rgb=pow(b.rgb,vec3(2.2)); b*=uColour*tint; if(b.a<uSurface.z) discard; float fog=smoothstep(uFar*.35,uFar,w.z)*.8;
  if(uDetail.y>.5){ o=vec4(mix(b.rgb,uA*.10,fog),b.a); return; }
  vec4 mr=texture(uMetalPic,uv); float metal=uSurface.x*mr.b,r=clamp(uSurface.y*mr.g,.08,1.); vec3 n=normalize(nn),v=normalize(uEye-w); if(dot(n,v)<0.) n=-n;
  if(uDetail.x!=0.){ vec3 dx=dFdx(w),dy=dFdy(w); vec2 ux=dFdx(uv),uy=dFdy(uv); vec3 p=cross(dy,n),q=cross(n,dx); float s=sign(dot(dx,p)); vec3 T=s*(p*ux.x+q*uy.x),B=s*(p*ux.y+q*uy.y); float k=inversesqrt(max(max(dot(T,T),dot(B,B)),1e-20));
    vec3 m=texture(uBumps,uv).rgb*2.-1.; m.xy*=uDetail.x; n=normalize(T*k*m.x-B*k*m.y+n*max(m.z,.05)); }
  float shade=texture(uShade,uv).r; vec3 f0=mix(vec3(.04),b.rgb,metal);
  vec3 c=lit(normalize(vec3(-.25,.75,-.65)),vec3(1.5,1.45,1.6),n,v,b.rgb,f0,r,metal);
  c+=lit(normalize(vec3(-.9,.25,.35)),uB*(3.2+3.*uBeat),n,v,b.rgb,f0,r,metal)+lit(normalize(vec3(.9,.25,.35)),uC*(3.2+3.*uBeat),n,v,b.rgb,f0,r,metal);
  vec3 up=mix(uA*.05,uA*.30+uB*.10,n.y*.5+.5); vec3 R=reflect(-v,n); c+=(b.rgb*(1.-metal)*up*.6+f0*mix(uA*.10,uA*.9+uC*.3,smoothstep(-.1,.35,R.y))*(1.-r*.75)*.7)*shade;
  float rim=pow(1.-max(dot(n,v),0.),4.); c+=mix(uB,uC,step(0.,w.x))*rim*.35*(.6+.6*uBeat);
  vec3 own=uGlow*pow(texture(uGlowPic,uv).rgb,vec3(2.2)); float hot=max(own.r,max(own.g,own.b)); c+=own*(1./(1.+hot*.18)); o=vec4(mix(c,uA*.10,fog),b.a); }"""

    /** Letters standing in the world. i0: place and height; i1: colour; i2: picture corners; i3: tilt, shift across. */
    const val SIGN_VS = HEAD + """
layout(location=0) in vec2 p; layout(location=1) in vec4 i0; layout(location=2) in vec4 i1; layout(location=3) in vec4 i2; layout(location=4) in vec4 i3;
uniform mat4 uVP; out vec2 t; out vec4 col;
void main(){ t=mix(i2.xy,i2.zw,vec2(p.x,1.-p.y)); col=i1; float h=i0.w*1.5; vec2 q=vec2(p.x*h+i3.y,(p.y-.5)*h);
  gl_Position=uVP*vec4(i0.x+q.x,i0.y+q.y*sin(i3.x),i0.z+q.y*cos(i3.x),1.); }"""

    /** Letters in pixels. i0: left, top, height; the rest as above. */
    const val TEXT_VS = HEAD + """
layout(location=0) in vec2 p; layout(location=1) in vec4 i0; layout(location=2) in vec4 i1; layout(location=3) in vec4 i2; layout(location=4) in vec4 i3;
uniform mat4 uVP; out vec2 t; out vec4 col;
void main(){ t=mix(i2.xy,i2.zw,p); col=i1; float h=i0.z*1.5; gl_Position=uVP*vec4(i0.x+(p.x-1./6.)*h+(.5-p.y)*h*i3.x,i0.y+(p.y-1./6.)*h,0.,1.); }"""

    const val TEXT_FS = HEAD + """
in vec2 t; in vec4 col; out vec4 o; uniform sampler2D uFont; uniform float uShade;
void main(){ float d=texture(uFont,t).r; float w=max(fwidth(d),.02)*.8; float a=smoothstep(.5-w,.5+w,d); float b=smoothstep(.05,.32,d)*uShade;
  o=vec4(mix(vec3(0.),col.rgb,a),max(a,b)*col.a); }"""

    /**
     * Light and marks. i0: place, kind; i1: colour, strength; i2: half width, half length, turn, detail; i3: standing.
     * Kinds: 0 soft light, 1 ring, 2 beam, 3 cell, 4 streak, 5 line, 6 star, 7 even.
     */
    const val LIGHT_VS = HEAD + """
layout(location=0) in vec2 p; layout(location=1) in vec4 i0; layout(location=2) in vec4 i1; layout(location=3) in vec4 i2; layout(location=4) in vec4 i3;
uniform mat4 uVP; uniform vec3 uRight,uUp; out vec2 q; out vec4 col; flat out float kind; flat out vec2 d; out float z;
void main(){ q=p*2.-1.; col=i1; kind=i0.w; d=vec2(i2.w,i2.x/max(i2.y,1e-4)); float c=cos(i2.z),s=sin(i2.z); vec2 r=vec2(q.x*i2.x,q.y*i2.y); r=vec2(r.x*c-r.y*s,r.x*s+r.y*c);
  vec3 w=i0.xyz; if(i3.x<.5) w+=vec3(r.x,0.,r.y); else if(i3.x<1.5) w+=uRight*r.x+uUp*r.y; else w+=vec3(r.x,r.y+i2.y,0.);
  z=w.z; gl_Position=uVP*vec4(w,1.); }"""

    const val LIGHT_FS = HEAD + """
in vec2 q; in vec4 col; flat in float kind; flat in vec2 d; in float z; out vec4 o; uniform float uFar,uTime,uGain;
void main(){ float r=length(q),a=0.;
  if(kind<.5){ a=exp(-r*r*4.5)-.011; }
  else if(kind<1.5){ float t=(r-.78)/max(d.x,.02); a=exp(-t*t)*step(r,1.); }
  else if(kind<2.5){ a=exp(-q.x*q.x*7.)*pow(.5-.5*q.y,1.6)*smoothstep(-1.,-.92,q.y); }
  else if(kind<3.5){ vec2 b=abs(q)*vec2(d.y,1.); vec2 c=vec2(d.y,1.)-.22; float s=length(max(b-c,0.))-.22; float w=.05; float line=smoothstep(w,0.,abs(s+.07)); float fill=smoothstep(.0,-.08,s)*step(q.y*.5+.5,d.x); a=line+fill*.45; }
  else if(kind<4.5){ a=exp(-q.x*q.x*9.)*exp(-q.y*q.y*3.)-.03; }
  else if(kind<5.5){ a=(1.-smoothstep(.55,1.,abs(q.y)))*(1.-smoothstep(.94,1.,abs(q.x))); }
  else if(kind>6.5){ a=1.-smoothstep(.97,1.,abs(q.x)); }
  else { float s=exp(-abs(q.x)*14.)*exp(-q.y*q.y*3.)+exp(-abs(q.y)*14.)*exp(-q.x*q.x*3.); a=s+exp(-r*r*20.)*1.5-.06; }
  a=max(a,0.)*col.a*(1.-smoothstep(uFar*.7,uFar,z)); o=vec4(col.rgb*a*uGain,a); }"""

    /**
     * Lays the effects' own picture over the world. However many add up, their light nears a ceiling and never
     * passes it, and over the neck that ceiling is low: the notes come after, and have to stand out.
     */
    const val EFFECTS_FS = HEAD + """
in vec2 uv; out vec4 o; uniform sampler2D uPic; uniform float uAspect,uHorizon; uniform vec2 uEdge2; uniform float uOver,uBeside;
void main(){ vec3 c=texture(uPic,uv).rgb; float down=clamp((uHorizon-uv.y)/uHorizon,0.,1.); float half_=mix(uEdge2.x,uEdge2.y,down); float x=abs(uv.x-.5)*uAspect;
  float neck=(1.-smoothstep(half_*.92,half_*1.12,x))*smoothstep(-.02,.08,down); float top=mix(uBeside,uOver,neck); float m=max(c.r,max(c.g,c.b)); o=vec4(c*top/(top+m),1.); }"""

    /** Panels in pixels. i0: left, top, width, height; i1, i2: colour at the top and the bottom; i3: corner, edge, edge light. */
    const val PANEL_VS = HEAD + """
layout(location=0) in vec2 p; layout(location=1) in vec4 i0; layout(location=2) in vec4 i1; layout(location=3) in vec4 i2; layout(location=4) in vec4 i3;
uniform mat4 uVP; out vec2 q; flat out vec2 s; out vec4 col; flat out vec4 fx;
void main(){ q=(p-.5)*i0.zw; s=i0.zw*.5; col=mix(i1,i2,p.y); fx=i3; gl_Position=uVP*vec4(i0.xy+p*i0.zw,0.,1.); }"""

    const val PANEL_FS = HEAD + """
in vec2 q; flat in vec2 s; in vec4 col; flat in vec4 fx; out vec4 o;
void main(){ float r=min(fx.x,min(s.x,s.y)); float d=length(max(abs(q)-s+r,0.))-r; float a=1.-smoothstep(-.6,.6,d); float e=fx.y>0.?smoothstep(-fx.y-1.,-fx.y,d)*fx.z:0.;
  o=vec4(col.rgb*(1.+e*3.)+e*.25,min(1.,col.a+e)*a); }"""

    /** Halves a picture for the glow; the first time it keeps only what is bright. */
    const val DOWN_FS = HEAD + """
in vec2 uv; out vec4 o; uniform sampler2D uPic; uniform vec2 uPixel; uniform float uCut;
vec3 s(vec2 d){ return texture(uPic,uv+d*uPixel).rgb; }
void main(){ vec3 c=s(vec2(0))*.25+(s(vec2(-1,-1))+s(vec2(1,-1))+s(vec2(-1,1))+s(vec2(1,1)))*.125+(s(vec2(-2,0))+s(vec2(2,0))+s(vec2(0,-2))+s(vec2(0,2)))*.0625;
  if(uCut>0.){ float l=max(c.r,max(c.g,c.b)); c*=max(l-uCut,0.)/max(l,1e-4); c=min(c,vec3(12.)); } o=vec4(c,1.); }"""

    const val UP_FS = HEAD + """
in vec2 uv; out vec4 o; uniform sampler2D uPic; uniform vec2 uPixel; uniform float uGain;
vec3 s(float x,float y){ return texture(uPic,uv+vec2(x,y)*uPixel).rgb; }
void main(){ o=vec4((s(-1.,-1.)+s(1.,-1.)+s(-1.,1.)+s(1.,1.)+2.*(s(-1.,0.)+s(1.,0.)+s(0.,-1.)+s(0.,1.))+4.*s(0.,0.))/16.*uGain,1.); }"""

    /** Smooths the stair-steps of edges, by blending along them where neighbours differ in brightness. */
    const val SMOOTH_FS = HEAD + """
in vec2 uv; out vec4 o; uniform sampler2D uPic; uniform vec2 uPixel; const vec3 L=vec3(.299,.587,.114);
void main(){ vec3 m=texture(uPic,uv).rgb; float a=dot(texture(uPic,uv+vec2(-1,-1)*uPixel).rgb,L),b=dot(texture(uPic,uv+vec2(1,-1)*uPixel).rgb,L),c=dot(texture(uPic,uv+vec2(-1,1)*uPixel).rgb,L),d=dot(texture(uPic,uv+vec2(1,1)*uPixel).rgb,L),e=dot(m,L);
  float lo=min(e,min(min(a,b),min(c,d))),hi=max(e,max(max(a,b),max(c,d))); if(hi-lo<max(.035,hi*.11)){ o=vec4(m,1.); return; }
  vec2 g=vec2(-((a+b)-(c+d)),(a+c)-(b+d)); float k=1./(min(abs(g.x),abs(g.y))+max((a+b+c+d)*.03125,.0078)); g=clamp(g*k,-8.,8.)*uPixel;
  vec3 p=.5*(texture(uPic,uv+g*(1./3.-.5)).rgb+texture(uPic,uv+g*(2./3.-.5)).rgb); vec3 q=p*.5+.25*(texture(uPic,uv-g*.5).rgb+texture(uPic,uv+g*.5).rgb); float l=dot(q,L); o=vec4(l<lo||l>hi?p:q,1.); }"""

    /** Glow added, light brought into range, a trace of colour fringe and grain, darker corners. */
    const val FINISH_FS = HEAD + NOISE + """
in vec2 uv; out vec4 o; uniform sampler2D uPic,uGlow; uniform float uTime,uGlowGain,uFringe,uLimit; uniform vec3 uEdge;
vec3 film(vec3 x){ return clamp((x*(2.51*x+.03))/(x*(2.43*x+.59)+.14),0.,1.); }
void main(){ vec2 d=uv-.5; vec2 k=d*dot(d,d)*uFringe; vec3 c=vec3(texture(uPic,uv+k).r,texture(uPic,uv).g,texture(uPic,uv-k).b);
  c+=texture(uGlow,uv).rgb*uGlowGain; c*=uLimit; float v=dot(d*vec2(1.,.85),d*vec2(1.,.85)); c*=1.-v*.75; c+=uEdge*smoothstep(.12,.5,v);
  c=pow(film(c*1.05),vec3(1./2.2)); c+=(hash(uv*vec2(1931.,1097.)+fract(uTime))-.5)*.016; o=vec4(c,1.); }"""
}
