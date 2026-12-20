#version 300 es
precision highp float;
in vec2 uv;
uniform sampler2D first,second,motion;
uniform float phase;
uniform float motionScale;
out vec4 color;
void main(){
    vec3 a=texture(first,uv).rgb;
    if(phase==0.){color=vec4(a,1.);return;}
    vec3 b=texture(second,uv).rgb;
    vec4 m=texture(motion,uv);
    vec2 d=m.xy*255.-128.;
    vec2 v=d/(vec2(textureSize(first,0))*motionScale);
    vec3 l=textureLod(first,uv-phase*v,0.).rgb;
    vec3 r=textureLod(second,uv+(1.-phase)*v,0.).rgb;
    float conflict=m.w*160.-length(d);
    float trust=smoothstep(.32,.88,m.z)*(1.-smoothstep(1.,4.,conflict));
    // If the two warped samples disagree at a silhouette, avoid superimposing
    // both originals. Retain one crisp edge instead of drawing two outlines.
    float mismatch=length(l-r);
    float consistent=1.-smoothstep(.10,.38,mismatch);
    vec3 fallback=mix(a,b,smoothstep(.56,.78,phase));
    vec3 aligned=mix(l,r,phase*consistent+(1.-consistent)*smoothstep(.56,.78,phase));
    float quality=trust*(consistent+(1.-consistent)*smoothstep(.89,1.,m.z)*.72);
    // Stationary foreground lines and captions can occlude a moving layer.
    // Preserve an unchanged contour when the backwards projections disagree.
    float fixedEdge=(1.-smoothstep(.009,.045,length(a-b)))*smoothstep(.04,.21,mismatch);
    quality*=1.-fixedEdge;
    quality=smoothstep(.15,.80,quality);
    color=vec4(mix(fallback,aligned,quality),1.);
}
