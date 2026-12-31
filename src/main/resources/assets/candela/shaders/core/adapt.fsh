#version 330
#extension GL_ARB_separate_shader_objects : require
#include <candela:lighting.glsl>
#include <candela:brightness.glsl>

uniform sampler2D SceneSampler;
uniform sampler2D DepthSampler;
// The water surface is not in the depth of the frame. The same as that without water.
uniform sampler2D WaterDepthSampler;
layout(location = 0) out vec4 fragColor;

// The last word on how dark the finished world is.
// Eyes used to the dark: a curve that lifts only dark colours. Black stays black, and what a torch lights stays as it was.
// Brighter still comes out brighter for any factor below 8.
void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    vec4 color = texelFetch(SceneSampler, pixel, 0);
    float peak = clamp(max(color.r, max(color.g, color.b)), 0.0, 1.0);
    vec3 c = color.rgb * (1.0 + (Adapt.x - 1.0) * exp(-peak / Adapt.y));
    bool linear = Display.x > 0.5;
    // The game's Brightness, judged by what the screen will show.
    float level = max(c.r, max(c.g, c.b));
    if (linear) level = pow(max(level * Display.y, 0.0), 1.0 / 2.2);
    if (Sight.w != 0.0) {
        float gain = brightness_gain(level, Sight.w);
        c *= linear ? pow(gain, 2.2) : gain;
        level *= gain;
    }
    // The pulse of darkness. The game takes it from its lightmap, which Candela's own light does not come from. Less where
    // it is bright, where the frame still carries the lightmap. Below zero: path traced, which carries none of it.
    if (Sight.z != 0.0) {
        float taken = Sight.z < 0.0 ? -Sight.z : Sight.z * max(1.0 - level, 0.0);
        float kept = max(level - taken, 0.0) / max(level, 1e-4);
        c *= linear ? pow(kept, 2.2) : kept;
    }
    // Blindness and darkness are a black fog. The game's own went on the surfaces before Candela lit them, and never on
    // Candela's sky, water or mist.
    if (Sight.y > 0.0) {
        float depth = max(texelFetch(DepthSampler, pixel, 0).r, texelFetch(WaterDepthSampler, pixel, 0).r);
        float seen = 0.0;
        if (depth > 0.0) {
            float distance = length(position_at(gl_FragCoord.xy / vec2(textureSize(SceneSampler, 0)), depth));
            seen = 1.0 - clamp((distance - Sight.x) / max(Sight.y - Sight.x, 0.001), 0.0, 1.0);
        }
        c *= seen;
    }
    fragColor = vec4(c, color.a);
}
