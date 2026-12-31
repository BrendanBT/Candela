#version 330
#extension GL_ARB_separate_shader_objects : require

#ifdef TEXTURED
uniform sampler2D Sampler0;

layout(location = 0) in vec2 texCoord;
#endif

void main() {
    #ifdef TEXTURED
    if (textureLod(Sampler0, texCoord, 0.0).a < 0.3) {
        discard;
    }
    #endif
}
