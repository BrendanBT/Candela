#version 330
#extension GL_ARB_separate_shader_objects : require

#include <candela:upscale.glsl>
#include <candela:tone.glsl>

uniform sampler2D SceneSampler;

layout(location = 0) in vec2 texCoord;

layout(location = 0) out vec4 fragColor;

vec3 near(ivec2 p) {
    vec3 c = max(texelFetch(SceneSampler, clamp(p, ivec2(0), ivec2(Sizes.zw) - 1), 0).rgb, vec3(0.0));
    return min(Jitter.w > 0.5 ? compress(c) : c, vec3(1.0));
}

// Sharpens only as far as the neighbouring pixels allow, so edges get no halo.
void main() {
    ivec2 p = ivec2(gl_FragCoord.xy);
    vec3 c = near(p);
    vec3 n = near(p + ivec2(0, 1));
    vec3 s = near(p - ivec2(0, 1));
    vec3 e = near(p + ivec2(1, 0));
    vec3 w = near(p - ivec2(1, 0));
    vec3 low = min(min(n, s), min(e, w));
    vec3 high = max(max(n, s), max(e, w));
    vec3 room = min(low / max(4.0 * high, 1e-4), (1.0 - high) / max(4.0 * (1.0 - low), 1e-4));
    float amount = -min(min(room.r, min(room.g, room.b)), 0.1875) * Jitter.z;
    vec3 color = (c + (n + s + e + w) * amount) / (1.0 + 4.0 * amount);
    vec2 radial = texCoord * 2.0 - 1.0;
    float r2 = dot(radial, radial) * 0.5;
    if (Lens.z > 0.0) {
        vec2 offset = radial * r2 * Lens.z * 0.003;
        vec3 split = vec3(textureLod(SceneSampler, texCoord + offset, 0.0).r, 0.0,
                          textureLod(SceneSampler, texCoord - offset, 0.0).b);
        if (Jitter.w > 0.5) split = compress(split);
        color.rb += clamp(split.rb, 0.0, 1.0) - c.rb;
    }
    color *= 1.0 - 0.72 * Lens.x * smoothstep(0.06, 1.0, r2);
    if (Lens.y > 0.0) {
        vec3 seed = fract(vec3(gl_FragCoord.xy, Lens.w) * vec3(0.1031, 0.1030, 0.0973));
        seed += dot(seed, seed.yxz + 33.33);
        float grain = fract((seed.x + seed.y) * seed.z) + fract((seed.x + seed.z) * seed.y) - 1.0;
        float luma = clamp(dot(color, vec3(0.2126, 0.7152, 0.0722)), 0.0, 1.0);
        color += Lens.y * grain * (0.018 + 0.26 * luma * (1.0 - luma));
    }
    float noise = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
    fragColor = vec4(clamp(color, 0.0, 1.0) + (noise - 0.5) / 255.0, 1.0);
}
