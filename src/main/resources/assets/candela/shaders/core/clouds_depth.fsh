#version 330
#extension GL_ARB_separate_shader_objects : require

// Depth only: tells the lighting which pixels are cloud.
#ifdef CLOUD_DEPTH
layout(location = 1) in vec4 vertexColor;
#endif

void main() {
#ifdef CLOUD_DEPTH
    // As the colour pass: a cloud pixel left out here would be lit as land.
    if (vertexColor.a < 0.004) discard;
#endif
}
