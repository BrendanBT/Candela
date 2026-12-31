#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:fog.glsl>

layout(location = 0) in float vertexDistance;
layout(location = 1) in vec4 vertexColor;

layout(location = 0) out vec4 fragColor;

void main() {
#ifdef CLOUD_BLOCKS
    // Every pixel drawn is in the depth pass too, or the lighting takes it for land.
    if (vertexColor.a < 0.004) discard;
#endif
    float fade = 1.0 - linear_fog_value(vertexDistance, 0.5 * FogCloudsEnd, FogCloudsEnd);
    // The target is 8-bit and the colours are soft gradients: dither.
    float noise = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715)))) - 0.5;
    fragColor = vec4(vertexColor.rgb + noise / 255.0, vertexColor.a * fade);
}
