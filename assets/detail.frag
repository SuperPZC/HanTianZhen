#version 300 es
precision highp float;
in vec2 uv;
uniform sampler2D first,second;
out vec4 color;
float change(vec2 p){
    vec3 d=abs(textureLod(first,p,1.).rgb-textureLod(second,p,1.).rgb);
    return dot(d,vec3(.25,.60,.15));
}
void main(){
    vec2 o=vec2(.25/64.,.25/36.);
    color=vec4(change(uv-o),change(uv+o),change(uv+vec2(-o.x,o.y)),change(uv+vec2(o.x,-o.y)));
}
