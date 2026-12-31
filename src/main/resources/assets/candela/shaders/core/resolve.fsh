#version 330
#extension GL_ARB_separate_shader_objects : require
#include <candela:lighting.glsl>
#include <candela:tone.glsl>

uniform sampler2D SceneSampler;
layout(location = 0) out vec4 fragColor;

void main() {
    vec4 hdr = texelFetch(SceneSampler, ivec2(gl_FragCoord.xy), 0);
    vec3 c = max(hdr.rgb * Display.y, vec3(0.0));
    // A continuous shoulder above diffuse white. One scale per pixel preserves hue.
    float peak = max(c.r, max(c.g, c.b));
    if (peak > 0.62) c *= (1.0 - 0.38 * exp((0.62 - peak) / 0.38)) / peak;
    float noise = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
    fragColor = vec4(to_srgb(c) + (TorchCounts.w < 0.5 ? (noise - 0.5) / 255.0 : 0.0), hdr.a);
}
