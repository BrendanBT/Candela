#version 330
#extension GL_ARB_separate_shader_objects : require
#include <candela:lighting.glsl>
#include <candela:shadow_lookup.glsl>
#include <candela:tone.glsl>
#include <candela:light_volume.glsl>

uniform sampler2D DepthSampler;
uniform sampler2D WaterDepthSampler;
uniform sampler2D RayLightSampler;
uniform sampler2D RayShadowSampler;
layout(location = 0) in vec2 corner;
layout(location = 1) in vec4 pigment;
layout(location = 2) in vec3 centre;
layout(location = 3) flat in int kind;
layout(location = 4) in vec3 flame;
layout(location = 0) out vec4 fragColor;

void main() {
    float r2 = dot(corner, corner);
    if (r2 >= 1.0) discard;
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    vec2 uv = gl_FragCoord.xy / vec2(textureSize(DepthSampler, 0));
    float depth = texelFetch(DepthSampler, pixel, 0).r;
    if (Water.y > 0.0) depth = max(depth, texelFetch(WaterDepthSampler, pixel, 0).r);
    float distance = length(centre);
    float gap = depth > 0.0 ? length(position_at(uv, depth)) - distance : 1000.0;
    if (gap <= 0.0) discard;
    float alpha = pigment.a * smoothstep(0.0, kind == 5 ? 0.36 : 0.055, gap);
    if (kind == 6) {
        float rim = smoothstep(0.36, 0.8, r2) * (1.0 - smoothstep(0.8, 1.0, r2));
        vec2 highlight = corner - vec2(-0.38, 0.47);
        alpha *= 0.04 + 0.64 * rim + exp(-40.0 * dot(highlight, highlight));
    } else alpha *= kind == 5 ? exp(-3.8 * r2) : 1.0 - smoothstep(0.18, 1.0, r2);
    vec3 color = to_linear(pigment.rgb);
    ivec3 cell = ivec3(floor(centre + VolumeCamera.xyz));
    if (Particles.x >= 3.0 && (kind == 0 || kind >= 4) && volume_inside(cell)
            && texelFetch(BlockSampler, volume_texel(cell), 0).a > 0.75) discard;
    if (kind != 4 && Particles.y > 0.5) {
        float sun = ShadowParams.x > 0.0 ? shadow_lit(centre) : 1.0;
        vec3 local = flame;
        if (VolumeCamera.w > 0.0 && volume_inside(cell)) local += texelFetch(LightSampler, volume_texel(cell), 0).rgb;
        // Nearby surfaces supply indirect illumination. Reject distant backgrounds across depth edges.
        if (RayMore.w > distance && gap < 4.0) {
            float weight = 1.0 - smoothstep(0.5, 4.0, gap);
            local += min(textureLod(RayLightSampler, uv, 0.0).rgb, vec3(3.0)) * weight;
            if (RayLevels.x > 0.0) sun = mix(sun, textureLod(RayShadowSampler, uv, 0.0).r, weight);
        }
        if (HeldLight.w > 0.0) local += HeldLight.rgb * Display.z / (1.0 + dot(centre - Hand.xyz, centre - Hand.xyz));
        color *= 0.025 + local + MaterialParams.w * (0.28 * AmbientColor.rgb + LightColorPhase.rgb * sun);
    }
    if (kind >= 6) color *= exp(-vec3(0.15, 0.055, 0.028) * distance);
    fragColor = vec4(Display.x > 0.5 ? color : to_srgb(color), alpha);
}
