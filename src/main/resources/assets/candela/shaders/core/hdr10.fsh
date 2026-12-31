#version 330
#extension GL_ARB_separate_shader_objects : require
#include <candela:tone.glsl>

layout(std140) uniform Calibration {
    vec4 Nits; // paper white, peak, UI white, scene exposure (zero for menus)
    vec4 Adjust; // shadow stops, calibration step (0 none, 1 black, 2 peak), unused, unused
    vec4 Pattern; // left, top and side of the calibration square in pixels, unused
};
uniform sampler2D FrameSampler;
uniform sampler2D BeforeSampler;
uniform sampler2D RadianceSampler;
layout(location = 0) out vec4 fragColor;

vec3 pq(vec3 nits) {
    vec3 p = pow(clamp(nits / 10000.0, 0.0, 1.0), vec3(2610.0 / 16384.0));
    return pow((3424.0 + 2413.0 * 32.0 * p) / (4096.0 + 2392.0 * 32.0 * p), vec3(2523.0 / 32.0));
}

// Fade the adjustment out over eight stops below 4% of paper white.
// Even at +4 EV the curve stays monotonic, and black stays black.
float shadowGain(float level) {
    float weight = clamp(log2(0.04 / max(level, 0.04 / 256.0)) / 8.0, 0.0, 1.0);
    return exp2(Adjust.x * weight);
}

void main() {
    ivec2 at = ivec2(gl_FragCoord.xy);
    vec3 finalColor = texelFetch(FrameSampler, at, 0).rgb;
    vec3 nits = to_linear(finalColor) * Nits.z;
    float limit = Nits.y;
    if (Adjust.y > 0.0) {
        vec2 p = (gl_FragCoord.xy - Pattern.xy) / max(Pattern.z, 1.0);
        if (min(p.x, p.y) >= 0.0 && max(p.x, p.y) < 1.0) {
            // Patterns are absolute nits, never held to the peak under test. The GUI frame is only the creeper mask.
            limit = 10000.0;
            if (Adjust.y < 1.5) {
                // Black: the left creeper at 0.05 nits (PQ 47), the right at 0.005 (PQ 15), on 0.
                float dim = p.x < 0.5 ? 0.05 : 0.005;
                nits = vec3(finalColor.r > 0.04 ? dim * shadowGain(dim / Nits.x) : 0.0);
            } else {
                // Peak: the creeper at the value under test on a square of 10000 nits.
                nits = vec3(finalColor.r > 0.87 ? Nits.y : 10000.0);
            }
        }
    } else if (Nits.w > 0.0) {
        vec3 before = texelFetch(BeforeSampler, at, 0).rgb;
        // Detect UI after the game's own blending, including all menus and mods.
        vec3 delta = abs(finalColor - before);
        float ui = smoothstep(0.0, 0.035, max(delta.r, max(delta.g, delta.b)));
        vec2 uv = gl_FragCoord.xy / vec2(textureSize(FrameSampler, 0));
        vec3 radiance = max(vec3(0.0), textureLod(RadianceSampler, uv, 0.0).rgb * Nits.w);
        float peak = max(radiance.r, max(radiance.g, radiance.b));
        float shoulder = peak > 0.62 ? 1.0 - 0.38 * exp((0.62 - peak) / 0.38) : peak;
        // Where the frame still is the 8-bit copy of the float scene (within a step or two of rounding and dither),
        // take the float value so no 8-bit bands remain. Anything drawn or filtered since (hands, sharpening,
        // grain, colour fringes, UI) differs by more and is kept from the frame.
        vec3 smoothed = to_srgb(radiance * (shoulder / max(peak, 1e-6)));
        vec3 off = abs(smoothed - finalColor) * 255.0;
        float exact = (1.0 - smoothstep(1.5, 3.0, max(off.r, max(off.g, off.b)))) * (1.0 - ui);
        vec3 world = to_linear(mix(finalColor, smoothed, exact));
        float visible = max(world.r, max(world.g, world.b));
        // Restore highlight energy from the float scene without brightening an occluding hand.
        float match = 1.0 - smoothstep(0.08, 0.38, abs(visible - shoulder));
        float headroom = max(Nits.y - Nits.x, 0.01);
        float highlight = Nits.x * min(1.0, peak) + headroom * (1.0 - exp(-max(peak - 1.0, 0.0) * Nits.x / headroom));
        float scale = mix(Nits.x, highlight / max(shoulder, 0.001), match);
        nits = mix(world * (scale * shadowGain(visible)), nits, ui);
    }
    mat3 to2020 = mat3(0.627404, 0.069097, 0.016392,
                       0.329283, 0.919540, 0.088013,
                       0.043313, 0.011363, 0.895595);
    // Half a 10-bit step of noise hides the swapchain's own rounding.
    float noise = fract(52.9829189 * fract(dot(gl_FragCoord.xy + 17.0, vec2(0.06711056, 0.00583715))));
    fragColor = vec4(clamp(pq(to2020 * min(nits, vec3(limit))) + (noise - 0.5) / 1023.0, 0.0, 1.0), 1.0);
}
