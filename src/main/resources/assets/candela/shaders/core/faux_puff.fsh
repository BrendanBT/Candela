#version 330
#extension GL_ARB_separate_shader_objects : require
#include <candela:lighting.glsl>

// Square specks the size of the real drops, falling slowly through the puff, over a faint haze of coarser squares.
uniform sampler2D DepthSampler;
uniform sampler2D WaterDepthSampler;

layout(location = 0) in vec2 at;
layout(location = 1) flat in vec4 shape;
layout(location = 2) flat in vec3 tone;
layout(location = 3) in float distance_to;
layout(location = 0) out vec4 fragColor;

const float SPECK = 1.0 / 14.0;

float hash(vec2 p) {
    p = fract(p * vec2(0.1031, 0.1137));
    p += dot(p, p.yx + 33.33);
    return fract((p.x + p.y) * p.x);
}

// Soft towards the edge, and nothing before the rim of the quad.
float within(vec2 p) {
    p.y /= 0.55; // the veil is wider than tall, as in the vertex shader
    float d = max(1.0 - dot(p, p) / (shape.x * shape.x), 0.0);
    return d * sqrt(d);
}

void main() {
    // A negative density is a cluster of thrown drops: bigger specks, many of them, no haze.
    bool spray = shape.y < 0.0;
    float size = spray ? 2.0 * SPECK : SPECK;
    vec2 q = (at + vec2(shape.z, shape.z * 0.37 + shape.w * 0.22)) / size;
    vec2 cell = floor(q);
    // The middle of this speck, back on the puff's face.
    vec2 middle = at + (cell + 0.5 - q) * size;
    vec2 coarse = floor(q / 4.0);
    float lump = 0.25 + 1.5 * hash(coarse + 7.0);
    float haze = spray ? 0.0 : 0.55 * within(at + (coarse * 4.0 + 2.0 - q) * size) * lump;
    float chance = (spray ? 0.9 : 0.55) * within(middle) * lump;
    float speck = hash(cell) < chance ? 0.7 : 0.0;
    // Under a pixel wide, specks would flicker: take their mean.
    float small = smoothstep(0.6, 1.4, max(fwidth(q.x), fwidth(q.y)));
    speck = mix(speck, chance * 0.7, small);
    float alpha = abs(shape.y) * (speck + haze * (1.0 - speck));
    if (alpha < 0.008) discard;
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    float depth = texelFetch(DepthSampler, pixel, 0).r;
    if (Water.y > 0.0) depth = max(depth, texelFetch(WaterDepthSampler, pixel, 0).r);
    float gap = depth > 0.0 ? length(position_at(gl_FragCoord.xy / vec2(textureSize(DepthSampler, 0)), depth)) - distance_to : 1000.0;
    if (gap <= 0.0) discard;
    fragColor = vec4(tone, alpha * smoothstep(0.0, 0.8, gap) * smoothstep(2.0, 3.5, distance_to));
}
