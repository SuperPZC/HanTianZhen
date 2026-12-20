#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
in vec2 uv;
uniform highp samplerExternalOES frame;
uniform mat4 transform;
out vec4 color;
void main(){ color=vec4(texture(frame,(transform*vec4(uv,0.,1.)).xy).rgb,1.); }
