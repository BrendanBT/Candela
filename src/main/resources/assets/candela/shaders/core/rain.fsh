#version 330
#extension GL_ARB_separate_shader_objects : require
#include <candela:lighting.glsl>
#include <candela:tone.glsl>
#include <candela:rain_fall.glsl>
#include <candela:rain_veil.glsl>

uniform sampler2D DepthSampler;
uniform sampler2D WaterDepthSampler;
uniform sampler2D SceneSampler;
layout(location = 4) in vec2 bend;
layout(location = 0) in vec2 corner;
layout(location = 1) in vec4 light;
layout(location = 2) in vec3 place;
layout(location = 3) flat in int kind;
layout(location = 5) flat in int under;
layout(location = 0) out vec4 fragColor;

void main() {
    // Exact to the column: nothing below a roof, not even the tail of a streak, but for what blew in under it.
    vec4 cover = cover_at(place.xz);
    vec2 space = rain_space(cover);
    float top = cover.r;
    float height = RainEye.y + place.y;
    if (height < top && !(under == 1 && height <= space.x && height >= space.y) || kind == 2 && height > top + 0.1) discard;
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    vec2 uv = gl_FragCoord.xy / vec2(textureSize(DepthSampler, 0));
    float depth = texelFetch(DepthSampler, pixel, 0).r;
    if (Water.y > 0.0) depth = max(depth, texelFetch(WaterDepthSampler, pixel, 0).r);
    float gap = depth > 0.0 ? length(position_at(uv, depth)) - length(place) : 1000.0;
    // A veil greys what stands behind it. The sky there is rain and cloud already.
    if (gap <= 0.0 || kind == 4 && depth <= 0.0) discard;
    float shape, core;
    float r = length(corner);
    float soft = 0.05;
    if (kind == 4) {
        // Only under cloud that rains, and nowhere a roof covers.
        shape = veil_shape(place, RainWind.w) * cloud_rain(place, 9.0);
        core = 1.0;
        soft = 6.0;
    } else if (kind == 0) {
        // Soft all round, with long soft tips.
        shape = (1.0 - smoothstep(0.3, 1.0, abs(corner.x))) * (1.0 - smoothstep(0.2, 1.0, abs(corner.y)));
        core = 1.0;
    } else if (kind == 2) {
        shape = smoothstep(0.35, 0.55, r) * (1.0 - smoothstep(0.85, 1.0, r));
        core = 1.0 - smoothstep(0.55, 0.8, r);
    } else {
        shape = 1.0 - smoothstep(0.7, 1.0, r);
        core = 1.0 - smoothstep(0.3, 0.8, r);
    }
    float alpha = light.a * shape * smoothstep(0.0, soft, gap);
    if (alpha < 0.002) discard;
    // A drop has no colour of its own: it shows the light round it, so it all but vanishes against the sky.
    // Flakes are white stuff, with a bright heart.
    vec3 color = kind == 1 ? mix(light.rgb * 1.1, light.rgb * 2.6 + 0.001, core) : light.rgb;
    if (kind == 0 && RainEye.w > 2.5) {
        // High mixes in what the drop bends towards the eye; Extreme bends it across too and mirrors the sky at the rim.
        vec3 seen = textureLod(SceneSampler, uv + bend, 0.0).rgb;
        if (Display.x < 0.5) seen = to_linear(seen);
        float rim = RainEye.w > 3.5 ? smoothstep(0.1, 0.8, abs(corner.x)) : 0.5;
        color = mix(seen * 1.15, light.rgb, 0.45 + 0.45 * rim);
    }
    fragColor = vec4(Display.x > 0.5 ? color : to_srgb(color), alpha);
}
