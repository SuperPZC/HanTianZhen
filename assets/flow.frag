#version 300 es
precision highp float;
in vec2 uv;
uniform sampler2D first,second,seed;
uniform float motionScale;
out vec4 color;
float cost(vec2 delta,vec2 stepUV,float lod){
    float level=lod+(motionScale<.99?1.:0.);
    float e=0.;
    for(int y=-1;y<=1;y++)for(int x=-1;x<=1;x++){
        vec2 p=uv+vec2(x,y)*stepUV;
        vec3 diff=textureLod(first,p-.5*delta,level).rgb-textureLod(second,p+.5*delta,level).rgb;
        e+=min(.075,dot(abs(diff),vec3(.25,.6,.15)));
    }
    return e/9.;
}
void main(){
    vec2 px=1./(vec2(textureSize(first,0))*motionScale);
    ivec2 grid=textureSize(seed,0);
    ivec2 cell=ivec2(uv*vec2(grid));
    vec2 d=vec2(0.);
    float base=cost(d,px*5.,1.6);
    float score=base;
    // Share hypotheses across neighbouring blocks. Textureless regions on
    // cheeks or clothes often have no usable motion estimate on their own.
    for(int y=-1;y<=1;y++)for(int x=-1;x<=1;x++){
        vec3 ref=texelFetch(seed,clamp(cell+ivec2(x,y),ivec2(0),grid-1),0).rgb;
        vec2 v=round(ref.xy*255.)-128.;
        if(all(equal(v,d)))continue;
        float e=cost(v*px,px*5.,1.6)+length(v)*.000055+(1.-ref.z)*.004;
        if(e<score){score=e;d=v;}
    }
    vec2 guide=d;
    if(base>.002 || length(d)>.5){
        for(int level=2;level>=0;level--){
            vec2 origin=d;
            float lod=max(.5,float(level)-.25);
            vec2 stepUV=px*max(2.,exp2(float(level))*1.2);
            score=cost(origin*px,stepUV,lod)+length(origin-guide)*.0009;
            for(int y=-1;y<=1;y++)for(int x=-1;x<=1;x++){
                if(x==0&&y==0)continue;
                vec2 trial=origin+vec2(x,y)*exp2(float(level));
                float e=cost(trial*px,stepUV,lod)+length(trial-guide)*.0009;
                if(e<score){score=e;d=trial;}
            }
        }
    }
    float detail=cost(d*px,px*4.,1.);
    float confidence=1.-smoothstep(.014,.105,max(detail,score));
    color=vec4((128.+d)/255.,confidence,clamp(base*16.,0.,1.));
}
