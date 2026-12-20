#version 300 es
precision highp float;
in vec2 uv;
uniform sampler2D first,second;
uniform bool comparePrevious;
out vec4 color;
// Fixed-cost luma and local change counts. This only runs on the 64x36 probe.
// No full-resolution mip chain is needed for the LSFG input or midpoint.
void main(){
    vec2 cell=1.0/vec2(64.,36.);
    vec3 sum=vec3(0.);
    float changed=0.,large=0.;
    for(int j=0;j<4;j++)for(int i=0;i<4;i++){
        vec2 p=uv+(vec2(float(i),float(j))-1.5)*.25*cell;
        vec3 c=textureLod(first,p,0.).rgb;
        sum+=c;
        if(comparePrevious){
            float d=dot(abs(c-textureLod(second,p,0.).rgb),vec3(.25,.60,.15));
            changed+=step(5.5/255.,d);
            large+=step(21.5/255.,d);
        }
    }
    float y=dot(sum/16.,vec3(.2126,.7152,.0722));
    color=vec4(y,changed/255.,large/255.,1.);
}
