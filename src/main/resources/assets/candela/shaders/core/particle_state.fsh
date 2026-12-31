#version 330
#extension GL_ARB_separate_shader_objects : require
#include <candela:lighting.glsl>

uniform sampler2D DepthSampler;
uniform sampler2D WaterDepthSampler;

layout(location = 0) in vec4 pigment;
layout(location = 1) in float distance_to;
layout(location = 2) in vec2 corner_at;
layout(location = 3) flat in float mist_seed;
layout(location = 0) out vec4 fragColor;

void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    float depth = texelFetch(DepthSampler, pixel, 0).r;
    if (Water.y > 0.0) depth = max(depth, texelFetch(WaterDepthSampler, pixel, 0).r);
    float gap = depth > 0.0 ? length(position_at(gl_FragCoord.xy / vec2(textureSize(DepthSampler, 0)), depth)) - distance_to : 1000.0;
    if (gap <= 0.0) discard;
    fragColor = pigment;
    if (mist_seed > 0.0) {
        // Still square cells, five a side, thinner towards the edge and uneven, so a puff has no outline.
        vec2 cell = floor((corner_at * 0.5 + 0.5) * 4.999);
        vec2 from = (cell + 0.5) / 2.5 - 1.0;
        float grain = fract(sin(dot(cell, vec2(12.9898, 78.233)) + mist_seed * 37.0) * 43758.5453);
        fragColor.a *= max(1.0 - 0.75 * dot(from, from), 0.0) * (0.4 + 1.2 * grain) * smoothstep(0.0, 0.7, gap);
    }
}
