#version 330
#extension GL_ARB_separate_shader_objects : require

#include <candela:upscale.glsl>

uniform sampler2D SceneSampler;
uniform sampler2D DepthSampler;
uniform sampler2D HistorySampler;   // rgb: colour, a: how much has been seen of this pixel

layout(location = 0) in vec2 texCoord;

layout(location = 0) out vec4 fragColor;

const float LONGEST = 14.0;

vec3 to_ycocg(vec3 c) {
    return vec3(dot(c, vec3(0.25, 0.5, 0.25)), dot(c, vec3(0.5, 0.0, -0.5)), dot(c, vec3(-0.25, 0.5, -0.25)));
}

vec3 from_ycocg(vec3 c) {
    return vec3(c.x + c.y - c.z, c.x + c.z, c.x - c.y - c.z);
}

// Bicubic lookup, which keeps the picture from getting softer every frame.
vec4 history_at(vec2 uv) {
    vec2 at = uv * Sizes.zw;
    vec2 middle = floor(at - 0.5) + 0.5;
    vec2 f = at - middle;
    vec2 w0 = f * (-0.5 + f * (1.0 - 0.5 * f));
    vec2 w1 = 1.0 + f * f * (-2.5 + 1.5 * f);
    vec2 w2 = f * (0.5 + f * (2.0 - 1.5 * f));
    vec2 w3 = f * f * (-0.5 + 0.5 * f);
    vec2 w12 = w1 + w2;
    vec2 t0 = (middle - 1.0) / Sizes.zw;
    vec2 t12 = (middle + w2 / w12) / Sizes.zw;
    vec2 t3 = (middle + 2.0) / Sizes.zw;
    vec4 sum = textureLod(HistorySampler, t12, 0.0) * w12.x * w12.y;
    float weight = w12.x * w12.y;
    sum += textureLod(HistorySampler, vec2(t12.x, t0.y), 0.0) * w12.x * w0.y;
    sum += textureLod(HistorySampler, vec2(t0.x, t12.y), 0.0) * w0.x * w12.y;
    sum += textureLod(HistorySampler, vec2(t3.x, t12.y), 0.0) * w3.x * w12.y;
    sum += textureLod(HistorySampler, vec2(t12.x, t3.y), 0.0) * w12.x * w3.y;
    weight += w12.x * w0.y + w0.x * w12.y + w3.x * w12.y + w12.x * w3.y;
    return max(sum / weight, vec4(0.0));
}

void main() {
    // Where this pixel ended up in the small, shifted picture.
    vec2 at = texCoord * Sizes.xy + Jitter.xy;
    ivec2 base = ivec2(floor(at));
    ivec2 last = ivec2(Sizes.xy) - 1;
    float narrow = 1.6 * Sizes.z / Sizes.x;

    vec3 sum = vec3(0.0);
    float weights = 0.0;
    float seen = 0.0;
    vec3 mean = vec3(0.0);
    vec3 square = vec3(0.0);
    vec3 low = vec3(1e9);
    vec3 high = vec3(-1e9);
    float depth = 0.0;
    for (int y = -1; y <= 1; y++) {
        for (int x = -1; x <= 1; x++) {
            ivec2 p = clamp(base + ivec2(x, y), ivec2(0), last);
            vec3 c = to_ycocg(texelFetch(SceneSampler, p, 0).rgb);
            vec2 away = vec2(base + ivec2(x, y)) + 0.5 - at;
            float weight = exp(-dot(away, away) * narrow);
            sum += c * weight;
            weights += weight;
            seen = max(seen, weight);
            mean += c;
            square += c * c;
            low = min(low, c);
            high = max(high, c);
            // The nearest surface decides about movement, so edges move with what is in front.
            depth = max(depth, texelFetch(DepthSampler, p, 0).r);
        }
    }
    vec3 now = sum / weights;
    mean /= 9.0;
    vec3 spread = sqrt(max(square / 9.0 - mean * mean, 0.0)) * 1.4 + 0.003;

    #ifndef RENDERPEARL_DEPTH_IS_ZERO_TO_ONE
    float z = max(depth, 1e-7) * 2.0 - 1.0;
    #else
    float z = max(depth, 1e-7);
    #endif
    vec4 world = ClipToWorld * vec4(texCoord * 2.0 - 1.0, z, 1.0);
    vec4 clip = LastWorldToClip * vec4(world.xyz / world.w + CameraStep.xyz, 1.0);
    vec2 before = clip.xy / clip.w * 0.5 + 0.5;
    if (CameraStep.w < 0.5 || clip.w <= 0.0 || any(lessThan(before, vec2(0.0))) || any(greaterThan(before, vec2(1.0)))) {
        fragColor = vec4(from_ycocg(now), seen);
        return;
    }
    vec4 old = history_at(before);
    vec3 past = to_ycocg(old.rgb);
    // What was here before has to resemble what is around here now, or moving things would leave trails.
    vec3 from = max(mean - spread, low);
    vec3 to = min(mean + spread, high);
    vec3 kept = clamp(past, from, to);
    float changed = length(kept - past) / (length(spread) + 0.02);
    float known = min(old.a, LONGEST) / (1.0 + 2.0 * changed);
    float total = known + seen;
    vec3 color = mix(kept, now, seen / max(total, 1e-4));
    fragColor = vec4(max(from_ycocg(color), vec3(0.0)), total);
}
