#version 300 es
precision highp float;
in vec2 uv;
uniform sampler2D first,second;
uniform float motionScale;
out vec4 color;

// Wide search at 1/32 resolution. The displacement maps corresponding
// source features across the midpoint, in motion-analysis pixels.
float cost(vec2 d,vec2 pixel,float lod){
    vec2 stepUV=pixel*max(6.,exp2(lod)*1.55);
    vec2 h=.5*d*pixel;
    float level=lod+(motionScale<.99?1.:0.);
    float e=0.;
    for(int y=-1;y<=1;y++)for(int x=-1;x<=1;x++){
        vec2 p=uv+vec2(x,y)*stepUV;
        vec3 diff=textureLod(first,p-h,level).rgb-textureLod(second,p+h,level).rgb;
        // Cap the influence of isolated high-contrast occluders.
        e+=min(.075,dot(abs(diff),vec3(.25,.6,.15)));
    }
    return e/9.;
}
void main(){
    vec2 px=1./(vec2(textureSize(first,0))*motionScale);
    vec2 best=vec2(0.);
    float base=cost(best,px,3.);
    float score=base;
    if(base>.003){
        // Include short displacements before the wide grid: repeated patterns
        // can otherwise win at a distant alias even for a 3px motion.
        for(int y=-1;y<=1;y++)for(int x=-1;x<=1;x++){
            if(x==0&&y==0)continue;
            vec2 d=4.*vec2(x,y);
            float e=cost(d,px,3.)+.00015*length(d);
            if(e<score){best=d;score=e;}
        }
        for(int y=-1;y<=1;y++)for(int x=-1;x<=1;x++){
            if(x==0&&y==0)continue;
            vec2 d=8.*vec2(x,y);
            float e=cost(d,px,3.)+.00015*length(d);
            if(e<score){best=d;score=e;}
        }
        for(int y=-4;y<=4;y++)for(int x=-6;x<=6;x++){
            if(x==0&&y==0)continue;
            vec2 d=16.*vec2(x,y);
            if(any(lessThan(min(uv,1.-uv),abs(d)*px*.5)))continue;
            float e=cost(d,px,3.)+.00022*length(d);
            if(e<score){best=d;score=e;}
        }
        for(int level=3;level>=1;level--){
            vec2 origin=best;
            float lod=max(1.,float(level)-.5);
            score=cost(origin,px,lod)+.00007*length(origin);
            for(int j=-1;j<=1;j++)for(int i=-1;i<=1;i++){
                if(i==0 && j==0)continue;
                vec2 d=origin+vec2(i,j)*exp2(float(level));
                float e=cost(d,px,lod)+.00007*length(d);
                if(e<score){score=e;best=d;}
            }
        }
    }
    color=vec4((128.+best)/255.,1.-smoothstep(.025,.13,score),1.);
}
