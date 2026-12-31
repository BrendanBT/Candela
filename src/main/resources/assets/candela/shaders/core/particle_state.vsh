#version 330
#extension GL_ARB_separate_shader_objects : require
#include <candela:lighting.glsl>
#include <candela:shadow_lookup.glsl>
#include <candela:tone.glsl>
#include <candela:light_volume.glsl>

// Hard squares for the simulated particles; each is lit once, here. Written by particle/simulate.comp.
uniform sampler2D ParticleState;
uniform sampler2D RayLightSampler;
uniform sampler2D RayShadowSampler;

layout(location = 0) out vec4 pigment;
layout(location = 1) out float distance_to;
layout(location = 2) out vec2 corner_at;
layout(location = 3) flat out float mist_seed;

void main() {
    int id = gl_VertexIndex / 6;
    int v = gl_VertexIndex % 6;
    ivec2 at = ivec2((id % 512) * 2, id / 512);
    vec4 place = texelFetch(ParticleState, at, 0);
    vec4 colour = texelFetch(ParticleState, at + ivec2(1, 0), 0);
    vec3 centre = place.xyz;
    float distance = length(centre);
    bool mist = place.w < 0.0;
    float alpha = colour.a * (mist ? smoothstep(1.0, 4.0, distance) : smoothstep(1.0, 3.0, distance));
    // Far off, faked clusters stand for most of the drops; these thin out as those come in (core/faux_puff.vsh).
    if (!mist) alpha *= clamp((1.0 - 0.75 * smoothstep(16.0, 40.0, distance) - fract(float(id) * 0.7548776662)) * 10.0 + 0.5, 0.0, 1.0);
    mist_seed = mist ? fract(float(id) * 0.6180339) + 0.001 : 0.0;
    corner_at = vec2(0.0);
    pigment = vec4(0.0);
    distance_to = distance;
    if (place.w == 0.0 || alpha <= 0.003) {
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        return;
    }
    mat3 toWorld = transpose(mat3(ViewRotation));
    vec4 middle = WorldToClip * vec4(centre, 1.0);
    // No drop covers more than a sixtieth of the screen's height, no puff of mist more than a seventh.
    vec4 top = WorldToClip * vec4(centre + toWorld * vec3(0.0, abs(place.w), 0.0), 1.0);
    float tall = middle.w > 0.0 && top.w > 0.0 ? abs(top.y / top.w - middle.y / middle.w) * 0.5 : 1.0;
    float size = abs(place.w) * min(1.0, (mist ? 1.0 / 7.0 : 1.0 / 60.0) / max(tall, 1.0e-6));
    // Far drops keep a pixel or two and grow fainter instead of flickering.
    if (!mist && tall > 0.0 && tall < 1.0 / 420.0) {
        size *= (1.0 / 420.0) / tall;
        pigment.a = 0.0;
        alpha *= sqrt(tall * 420.0);
    }

    vec3 color = to_linear(colour.rgb);
    float sun = ShadowParams.x > 0.0 ? shadow_lit(centre) : 1.0;
    vec3 local = vec3(0.0);
    ivec3 cell = ivec3(floor(centre + VolumeCamera.xyz));
    if (VolumeCamera.w > 0.0 && volume_inside(cell)) local += texelFetch(LightSampler, volume_texel(cell), 0).rgb;
    if (RayMore.w > distance && middle.w > 0.0) {
        vec2 uv = middle.xy / middle.w * 0.5 + 0.5;
        if (all(greaterThan(uv, vec2(0.0))) && all(lessThan(uv, vec2(1.0)))) {
            local += min(textureLod(RayLightSampler, uv, 0.0).rgb, vec3(3.0));
            if (RayLevels.x > 0.0) sun = textureLod(RayShadowSampler, uv, 0.0).r;
        }
    }
    if (HeldLight.w > 0.0) local += HeldLight.rgb * Display.z / (1.0 + dot(centre - Hand.xyz, centre - Hand.xyz));
    color *= 0.025 + local + MaterialParams.w * (0.28 * AmbientColor.rgb + LightColorPhase.rgb * sun);
    // A puff of fine water throws light every way, so it stays white where a solid face would be grey.
    if (mist) color *= 1.3;
    pigment = vec4(Display.x > 0.5 ? color : to_srgb(color), alpha);

    vec2 corner = vec2(v == 0 || v == 3 || v == 5 ? -1.0 : 1.0, v == 0 || v == 1 || v == 3 ? -1.0 : 1.0);
    corner_at = corner;
    gl_Position = WorldToClip * vec4(centre + toWorld * vec3(corner * size * 0.5, 0.0), 1.0);
}
