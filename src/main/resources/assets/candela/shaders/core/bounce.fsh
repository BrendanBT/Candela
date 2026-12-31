#version 330
#extension GL_ARB_separate_shader_objects : require

#include <candela:lighting.glsl>
#include <candela:light_volume.glsl>
#include <candela:surface.glsl>
#include <candela:bounce.glsl>

layout(location = 0) in vec2 texCoord;

layout(location = 0) out vec4 fragColor;

// Bounce light changes slowly from pixel to pixel, so weak hardware looks it up for every fourth one only.
void main() {
    ivec2 pixel = min(ivec2(gl_FragCoord.xy) * 2, textureSize(DepthSampler, 0) - 1);
    float depth = texelFetch(DepthSampler, pixel, 0).r;
    if (depth <= 0.0) {
        fragColor = vec4(0.0);
        return;
    }
    vec3 position = pixel_position(pixel, depth);
    float solid;
    vec3 normal = surface_normal(pixel, position, depth, solid);
    fragColor = vec4(bounce_light(position, normal, 1.0), 1.0);
}
