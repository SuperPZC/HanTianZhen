#version 300 es
precision highp float;
in vec2 uv;
uniform sampler2D estimates;
out vec4 color;

vec4 entry(ivec2 pos){
    vec4 a=texelFetch(estimates,clamp(pos,ivec2(0),textureSize(estimates,0)-1),0);
    return vec4(round(a.xy*255.)-128.,a.zw);
}
void main(){
    ivec2 p=ivec2(uv*vec2(textureSize(estimates,0)));
    vec4 local=entry(p);
    // Estimate the dominant *moving* layer. Flat areas have ambiguous zero
    // vectors and should not outvote small, distinctive features like eyes.
    vec2 best=local.xy;
    float peak=0.;
    for(int k=0;k<13;k++){
        int x=k<9?k%3-1:(k==9?-2:k==10?2:0);
        int y=k<9?k/3-1:(k==11?-2:k==12?2:0);
        vec4 v=entry(p+ivec2(x,y));
        if(v.z<.4 || dot(v.xy,v.xy)<.5 || (peak>0. && all(equal(v.xy,best))))continue;
        float evidence=0.;
        for(int j=-2;j<=2;j++)for(int i=-2;i<=2;i++){
            vec4 w=entry(p+ivec2(i,j));
            vec2 diff=w.xy-v.xy;
            float vote=w.z*w.z*(.2+.8*w.w)/(1.+.12*float(i*i+j*j));
            if(dot(w.xy,w.xy)>.5)evidence+=vote/(1.+.5*dot(diff,diff));
        }
        if(evidence>peak){best=v.xy;peak=evidence;}
        if(peak>8.)break;
    }
    float agree=1.-smoothstep(.7,3.,distance(local.xy,best));
    float support=smoothstep(.42,1.82,peak);
    float stationary=1.-smoothstep(.015,.16,local.w);
    float protect=stationary*(1.-smoothstep(1.8,4.,peak));
    float propagate=support*(1.-protect);
    vec2 d=propagate>.45 ? best:local.xy;
    float trust=max(propagate,local.z*(.32+.68*max(agree*support,stationary)));
    color=vec4((128.+round(d))/255.,trust,clamp(length(d)/160.,0.,1.));
}
