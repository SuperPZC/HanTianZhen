#version 300 es
precision highp float;
in vec2 uv;
uniform sampler2D first;
uniform vec4 region;
out vec4 color;
void main(){
    vec3 rgb=texture(first,region.z>0.?region.xy+uv*region.zw:uv).rgb;
    float y=dot(rgb,vec3(.2126,.7152,.0722));
    color=vec4(y,rgb.rg,1.);
}
