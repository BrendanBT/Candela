#version 330
#extension GL_ARB_separate_shader_objects : require
#include <candela:surf.glsl>

// Spray thrown from breaking surf and, in a strong wind, from the crests of the open sea.

layout(location = 0) out vec2 corner;
layout(location = 1) out vec3 centre;
layout(location = 2) flat out float strength;

float hash(float n) {
    return fract(sin(n * 12.9898) * 43758.5453);
}

void main() {
    int id = gl_VertexIndex / 6;
    const vec2 corners[6] = vec2[6](vec2(-1), vec2(1, -1), vec2(1), vec2(-1), vec2(1), vec2(-1, 1));
    corner = corners[gl_VertexIndex % 6];
    centre = vec3(0.0);
    strength = 0.0;
    gl_Position = vec4(0.0, 0.0, -1.0, 1.0);
    float seed = float(id);
    float t = SurfSky.z * 1.1 + hash(seed);
    float age = fract(t);
    float life = mod(floor(t), 128.0);
    // A place in the world that stays put while the drop lives.
    vec2 home = vec2(hash(seed + life * 17.0 + 0.3), hash(seed + life * 31.0 + 0.7)) * 64.0;
    vec2 position = mod(home - SurfEye.xy + 32.0, 64.0) - 32.0;
    Shore shore = shore_at(position);
    if (shore.open <= 0.001 || shore.surface < -9000.0 || shore.dist < 0.6) return;
    SurfWave wave = surf_wave(position, shore);
    float surf = wave.breaking * step(0.75, 1.0 - wave.since);
    SeaWaveNow sea = sea_wave(position);
    float blown = smoothstep(0.8, 1.5, SurfSea.z * shore.open) * step(0.75, sea.crest) * smoothstep(0.2, 0.6, sea.whole);
    float power = max(surf, blown);
    if (power < 0.05) return;
    vec2 drift = SurfSea.xy * age * SurfSea.z * 1.8;
    float rise = age * (1.0 - age) * (1.2 + 2.0 * hash(seed + 5.0)) * (0.3 + 0.5 * power);
    centre = vec3(position.x + drift.x, shore.surface + surf_height(position, shore) + rise, position.y + drift.y);
    float size = (0.025 + 0.05 * hash(seed + 9.0)) * (1.0 + age);
    vec3 right = normalize(cross(centre, vec3(0.0, 1.0, 0.0)));
    vec3 up = normalize(cross(right, centre));
    strength = power * (1.0 - age) * smoothstep(1.0, 4.0, length(centre));
    gl_Position = SurfClip * vec4(centre + (right * corner.x + up * corner.y) * size, 1.0);
}
