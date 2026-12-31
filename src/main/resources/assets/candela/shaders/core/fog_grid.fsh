#version 330
#extension GL_ARB_separate_shader_objects : require

#include <candela:lighting.glsl>
#include <candela:shadow_lookup.glsl>
#include <candela:air_shadow.glsl>
#include <candela:air_weight.glsl>
#define LIGHT_ONLY
#include <candela:light_volume.glsl>
#include <candela:fog_grid.glsl>
#include <candela:weather.glsl>
#include <candela:sky_vis.glsl>

layout(std140) uniform FogHistory {
    mat4 PreviousClip;
    vec4 CameraDelta; // xyz: current minus previous camera, w: history weight
};
uniform sampler2D PreviousFog;
layout(location = 0) out vec4 fragColor;

// Periodic world-space noise. The camera's wrapped XZ position and the one-hour clock both repeat exactly.
float hash_cell(vec3 p) {
    p = mod(p, 128.0);
    p = fract(p * vec3(0.1031, 0.1030, 0.0973));
    p += dot(p, p.yxz + 33.33);
    return fract((p.x + p.y) * p.z);
}

float mist(vec3 p) {
    vec3 b = floor(p);
    vec3 f = fract(p);
    f *= f * (3.0 - 2.0 * f);
    vec4 a = vec4(hash_cell(b), hash_cell(b + vec3(1,0,0)), hash_cell(b + vec3(0,1,0)), hash_cell(b + vec3(1,1,0)));
    b.z += 1.0;
    vec4 c = vec4(hash_cell(b), hash_cell(b + vec3(1,0,0)), hash_cell(b + vec3(0,1,0)), hash_cell(b + vec3(1,1,0)));
    vec4 v = mix(a, c, f.z);
    return mix(mix(v.x, v.y, f.x), mix(v.z, v.w, f.x), f.y);
}

vec3 nearby_light(vec3 p, float t) {
    vec3 light = vec3(0.0);
    float reach = VolumeOrigin.w * 0.5 - 9.0;
    if (VolumeCamera.w > 0.0 && t < reach) {
        ivec3 voxel = ivec3(floor(p + VolumeCamera.xyz));
        if (volume_inside(voxel)) {
            // The propagation grid already accounts for blocked light and coloured surfaces.
            light = texelFetch(LightSampler, volume_texel(voxel), 0).rgb;
            light *= 2.0 * (1.0 - smoothstep(reach * 0.6, reach, t));
        }
    }
    if (HeldLight.w > t) {
        float falloff = max(0.0, 1.0 - length(p - Hand.xyz) / HeldLight.w);
        light += HeldLight.rgb * falloff * falloff * Display.z * 0.65;
    }
    return light;
}

void main() {
    ivec2 size = textureSize(PreviousFog, 0) / 8;
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    ivec2 tile = pixel / size;
    int slice = tile.x + 8 * tile.y;
    vec2 uv = (vec2(pixel % size) + 0.5) / vec2(size);
    vec3 dir = normalize(position_at(uv, 0.5));
    // Keep the scattering sample and the point reprojected into history together.
    float t = fog_distance(float(slice) + 0.5);
    vec3 p = dir * t;
    vec3 world = p + vec3(Water.z, HeightParams.x, Water.w);
    vec3 drift = vec3(2048.0, 0.0, 1024.0) * (Water.x / 3600.0);
    vec3 cloud = (world - drift) * vec3(0.0625, 0.16, 0.125);
    float variation = 0.44 + 0.85 * mist(cloud) + 0.30 * mist(cloud * 4.0);
    float height = exp(-clamp((world.y - HeightParams.y) / HeightParams.z, 0.0, 20.0));
    float extinction = LightDirDensity.w * height * variation * sky_visibility(p);
    if (Weather.z > 0.0 && LocalGrid.w > 0.5 && t < (Weather.z >= 3.0 ? 68.0 : 24.0)) extinction += mist_density(p) * variation;
    float forward = min(0.35 * 0.64 / pow(max(1.36 - 1.2 * dot(dir, LightDirDensity.xyz), 0.16), 1.5), 2.0);
    float sun = 0.0;
    if (Shafts.x > 0.0 && Shafts.w < 0.5 && ShadowParams.x > 0.0 && t < Shafts.z) {
        sun = air_sun(p, t, Shafts.x >= 2.0);
        if (Shafts.x > 3.5) sun = 0.5 * (sun + air_sun(p + dir * 0.28, t, true));
        sun *= Shafts.y * (1.0 - smoothstep(Shafts.z * 0.85, Shafts.z, t));
    }
    float intensity = mix(11.0, 2.0, smoothstep(18.0, 50.0, t));
    vec3 scattering = LightColorPhase.rgb * (forward * sun * intensity * air_weight(t) * extinction);
    // Local lights can illuminate dust even where there is no skylight.
    float dust = AirParams.x * 0.0025 * variation;
    scattering += nearby_light(p, t) * max(extinction, dust);
    vec4 cell = vec4(scattering, extinction);

    // Newly visible cells have no history.
    if (CameraDelta.w > 0.0) {
        vec3 old = p + CameraDelta.xyz;
        vec4 clip = PreviousClip * vec4(old, 1.0);
        vec2 last = clip.xy / max(clip.w, 1e-5) * 0.5 + 0.5;
        float layer = sqrt(length(old) / FOG_RANGE) * float(FOG_SLICES) - 0.5;
        if (clip.w > 0.0 && all(greaterThanEqual(last, vec2(0.0))) && all(lessThanEqual(last, vec2(1.0))) && layer >= 0.0 && layer <= 63.0) {
            int z = int(layer);
            vec4 previous = mix(fog_cell(PreviousFog, last, z), fog_cell(PreviousFog, last, min(z + 1, 63)), fract(layer));
            float match = 1.0 - smoothstep(0.3, 0.8, abs(previous.a - extinction) / max(extinction, 1e-6));
            // Limit trails when a doorway or a moving caster changes the sun visibility.
            float change = length(previous.rgb - cell.rgb) / max(length(previous.rgb) + length(cell.rgb), 0.0001);
            cell = mix(cell, previous, CameraDelta.w * match * (1.0 - 0.85 * smoothstep(0.35, 0.95, change)));
        }
    }
    fragColor = cell;
}
