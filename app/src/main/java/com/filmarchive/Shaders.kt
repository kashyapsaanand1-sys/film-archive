package com.filmarchive

object Shaders {
    const val VERT = """
attribute vec2 aPos;
varying vec2 vUv;
void main(){ vUv = aPos*0.5+0.5; gl_Position = vec4(aPos,0.0,1.0); }
"""

    const val FRAG = """
#extension GL_OES_EGL_image_external : require
precision highp float;
varying vec2 vUv;
uniform samplerExternalOES uTex;
uniform mat4 uTexMat;
uniform vec2 uTexel;
uniform vec2 uRes;
uniform float uOutAspect;
uniform float uAspect;
uniform float uSourceAspect;
uniform float uFlip;
uniform float uRotation;
uniform float uSeed;
uniform float uTime;
uniform vec2 uWeave;
uniform float uFlick;
uniform float uGrain;
uniform float uGrainSize;
uniform float uGrainChroma;
uniform float uHal;
uniform float uVig;
uniform float uSoft;
uniform float uChroma;
uniform float uFlare;
uniform float uDust;
uniform float uScratch;
uniform float uLeak;
uniform float uDist;
uniform vec3 uLift;
uniform vec3 uGain;
uniform vec3 uHalTint;
uniform float uGamma;
uniform float uSat;
uniform float uContrast;
uniform float uShoulder;

float hash(vec2 p){ vec3 p3 = fract(vec3(p.xyx)*0.1031); p3 += dot(p3,p3.yzx+33.33); return fract((p3.x+p3.y)*p3.z); }
vec3 samp(vec2 uv){ vec2 t=(uTexMat*vec4(clamp(uv,0.0,1.0),0.0,1.0)).xy; return texture2D(uTex,t).rgb; }
float luma(vec3 c){ return dot(c,vec3(0.2126,0.7152,0.0722)); }

void main(){
  // Fit the selected film gate to the output surface without distorting either axis.
  vec2 gs = uAspect < uOutAspect ? vec2(uAspect/uOutAspect,1.0) : vec2(1.0,uOutAspect/uAspect);
  vec2 g = (vUv-0.5)/gs+0.5;
  if(g.x<0.0||g.x>1.0||g.y<0.0||g.y>1.0){ gl_FragColor=vec4(0.0,0.0,0.0,1.0); return; }

  // Crop in rotated-image coordinates. Quarter-turn rotations invert source aspect.
  float sourceAspect = uSourceAspect;
  vec2 c = g - 0.5 + uWeave;
  vec2 fit = c;
  if(sourceAspect > uAspect) fit.x *= uAspect / sourceAspect;
  else fit.y *= sourceAspect / uAspect;
  fit = 0.5 + fit * (1.0 + uDist*dot(c,c)*4.0);

  // Map display-oriented coordinates back into the native camera buffer.
  vec2 s = fit;
  if(uRotation > 45.0 && uRotation < 135.0) s = vec2(fit.y, 1.0-fit.x);
  else if(uRotation >= 135.0 && uRotation < 225.0) s = 1.0-fit;
  else if(uRotation >= 225.0 && uRotation < 315.0) s = vec2(1.0-fit.y, fit.x);
  if(uFlip>0.5) s = vec2(1.0-s.x,s.y);
  vec2 ca = c*uChroma*dot(c,c)*0.02;
  vec3 col;
  col.r = samp(s+ca).r; col.g = samp(s).g; col.b = samp(s-ca).b;
  float rr = dot(c,c);

  if(uSoft>0.001){
    vec2 o = uTexel*2.5;
    vec3 b = (samp(s+vec2(o.x,0.0))+samp(s-vec2(o.x,0.0))+samp(s+vec2(0.0,o.y))+samp(s-vec2(0.0,o.y)))*0.25;
    col = mix(col,b,clamp(uSoft*(0.35+rr*5.0),0.0,1.0));
  }
  col *= uFlick;

  // Halation (red-orange glow around highlights) + bloom
  if(uHal>0.001){
    vec3 acc = vec3(0.0);
    for(int i=0;i<8;i++){
      float a = float(i)*0.785398;
      vec2 d = vec2(cos(a),sin(a));
      acc += max(samp(s+d*vec2(0.005625,0.010))-0.72,0.0);
      acc += max(samp(s+d*vec2(0.014625,0.026))-0.72,0.0);
    }
    vec3 h = acc*(1.0/16.0);
    col += vec3(luma(h))*uHalTint*uHal*4.0 + h*uHal;
  }
  // Anamorphic horizontal flare streak
  if(uFlare>0.001){
    vec3 f = vec3(0.0);
    for(int i=1;i<=8;i++){
      float o = float(i)*0.018;
      f += max(samp(s+vec2(o,0.0))-0.85,0.0) + max(samp(s-vec2(o,0.0))-0.85,0.0);
    }
    col += vec3(0.3,0.55,1.0)*luma(f)*uFlare*0.35;
  }

  // Tone: contrast, highlight shoulder, lifted blacks, stock gain/gamma, saturation
  col = max((col-0.45)*uContrast+0.45,0.0);
  float sh = 0.6;
  vec3 t = max(col-sh,0.0);
  col = min(col,vec3(sh)) + t/(1.0+t*uShoulder*2.0);
  col /= sh + (1.0-sh)/(1.0+(1.0-sh)*uShoulder*2.0);
  col = uLift + col*(1.0-uLift);
  col = pow(max(col*uGain,0.0),vec3(uGamma));
  float lm = luma(col);
  col = mix(vec3(lm),col,uSat);

  // Grain: luminance (midtone weighted) + colour, re-seeded every frame
  vec2 gp = floor(vUv*uRes/uGrainSize);
  float sd = uSeed;
  float n = (hash(gp+vec2(sd*7.13,sd*3.71)) + hash(gp*1.37+vec2(sd*1.91,sd*5.17)+19.0) + hash(gp*0.73+vec2(sd*4.43,sd*2.29)+57.0))/3.0 - 0.5;
  float amp = uGrain*(0.25+0.75*(1.0-abs(2.0*lm-1.0)));
  col += n*amp*0.4;
  col += (vec3(hash(gp+vec2(11.0,sd)),hash(gp+vec2(23.0,sd*1.3)),hash(gp+vec2(37.0,sd*0.7)))-0.5)*amp*uGrainChroma*0.25;

  // Dust and scratches (per frame)
  if(uDust>0.001){
    vec2 cells = vec2(28.0,16.0);
    vec2 cell = floor(g*cells);
    float h = hash(cell+vec2(sd*1.7,sd*0.3));
    if(h>1.0-0.012*uDust){
      vec2 cp = vec2(hash(cell+3.1+sd),hash(cell+7.7+sd));
      float d = length((fract(g*cells)-cp)*vec2(1.75,1.0));
      float sz = 0.05+0.1*hash(cell+sd*2.2);
      float m = smoothstep(sz,sz*0.4,d);
      col = mix(col,vec3(step(0.5,hash(cell+9.0+sd))),m*0.7);
    }
  }
  float sf = floor(sd/2.0);
  if(uScratch>0.001 && hash(vec2(sf,1.0))<0.12*uScratch){
    float x = hash(vec2(sf,2.0));
    float w = 0.0006+0.0006*hash(vec2(sf,3.0));
    float m = smoothstep(w,0.0,abs(g.x-x));
    col = mix(col,vec3(0.9),m*0.5*(0.5+0.5*hash(vec2(floor(g.y*40.0),sf))));
  }
  // Light leak from the left edge
  if(uLeak>0.001){
    float ph = 0.5+0.5*sin(uTime*0.9+sin(uTime*0.37)*2.0);
    float m = pow(max(0.0,1.0-g.x*2.2),2.0)*ph*(0.6+0.4*hash(vec2(floor(g.y*8.0),floor(sd/6.0))));
    col += vec3(1.0,0.32,0.08)*m*uLeak*1.2;
  }
  float d = length((g-0.5)*2.0)/1.4142;
  col *= 1.0 - uVig*smoothstep(0.35,1.0,d);
  gl_FragColor = vec4(clamp(col,0.0,1.0),1.0);
}
"""
}
