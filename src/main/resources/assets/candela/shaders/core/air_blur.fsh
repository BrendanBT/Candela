#version 330
#extension GL_ARB_separate_shader_objects : require

#include <candela:lighting.glsl>
#include <candela:surface.glsl>
#include <candela:air.glsl>

layout(location = 0) in vec2 texCoord;

layout(location = 0) out vec4 fragColor;

float distance_at(ivec2 p) {
    ivec2 pixel = full_pixel(p);
    float depth = texelFetch(DepthSampler, pixel, 0).r;
    return depth > 0.0 ? length(pixel_position(pixel, depth)) : 100000.0;
}

// Averages one 4x4 noise pattern, or just the four coarse offsets for Low without AO.
void main() {
    ivec2 p = ivec2(gl_FragCoord.xy);
    ivec2 last = textureSize(AirSampler, 0) - 1;
    float distance = distance_at(p);
    vec4 sum = vec4(0.0);
    float weights = 0.0;
    int radius = AirParams.w == 1.0 && AirParams.y == 0.0 ? 1 : 2;
    for (int y = 1 - radius; y <= radius; y++) {
        for (int x = 1 - radius; x <= radius; x++) {
            ivec2 other = clamp(p + ivec2(x, y), ivec2(0), last);
            float weight = same_surface(distance, distance_at(other)) + 1e-4;
            sum += texelFetch(AirSampler, other, 0) * weight;
            weights += weight;
        }
    }
    fragColor = sum / weights;
}
