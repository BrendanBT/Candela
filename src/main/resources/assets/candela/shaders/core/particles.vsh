#version 330
#extension GL_ARB_separate_shader_objects : require
#include <candela:lighting.glsl>
#include <candela:sparks.glsl>
#include <candela:local_wind.glsl>

layout(location = 0) out vec2 corner;
layout(location = 1) out vec4 pigment;
layout(location = 2) out vec3 centre;
layout(location = 3) flat out int kind;
layout(location = 4) out vec3 flame;

vec3 random3(float n) {
    vec3 p = fract(vec3(n + 1.0) * vec3(0.1031, 0.11369, 0.13787));
    p += dot(p, p.yzx + 19.19);
    return fract((p.xxy + p.yzz) * p.zyx);
}

// The local wind at a camera relative position.
LocalWindSample wind_at(vec3 centre) {
    return local_wind(vec3(Water.z, HeightParams.x, Water.w) + centre);
}

// How far the air has carried a mote in its life of two seconds; fade ends at 0 when it starts over. The wind is taken
// where the mote was born, so it changes only slowly.
vec3 wind_carry(vec3 centre, float seed, float time, out float fade) {
    float phase = fract(time * 0.5 + seed);
    LocalWindSample wind = wind_at(centre);
    fade = LocalWindGlobal.w < 0.5 ? 1.0 : smoothstep(0.0, 0.25, min(phase, 1.0 - phase));
    return vec3(wind.velocity.x, 0.0, wind.velocity.y) * ((phase - 0.5) * 2.0);
}

void main() {
    flame = vec3(0.0);
    int id = gl_VertexIndex / 6;
    int v = gl_VertexIndex % 6;
    corner = vec2(v == 0 || v == 3 || v == 5 ? -1.0 : 1.0, v == 0 || v == 1 || v == 3 ? -1.0 : 1.0);
    float time = Weather.w;
    vec3 camera = vec3(Water.z, HeightParams.x, Water.w);
    vec3 r = random3(float(id));
    float quality = Particles.x;
    float radius = 4.0 + 2.5 * quality;
    float extent = quality < 2.5 ? 16.0 : 32.0;
    vec2 size = vec2(0.009 + 0.011 * r.x);
    if (Submerged.w > 0.0 && id >= int(Population.x)) {
        kind = 6;
        int stream = id - int(Population.x + Population.w);
        vec3 seed = random3(float(id - int(Population.x)) + 113.0);
        float rise = 0.25 + floor(seed.x * 4.0) * 0.125;
        centre = mod(seed * extent + vec3(0.0, time * rise, 0.0) - camera + extent * 0.5, extent) - extent * 0.5;
        if (stream >= 0) {
            vec4 jet = BubbleSources[stream / int(max(1.0, BubbleSources[0].w))];
            centre.xz = jet.xy + (seed.xz - 0.5) * 0.7;
            centre.y = mod(seed.y * 12.0 + time * jet.z * (rise + 1.5) - camera.y + 6.0, 12.0) - 6.0;
        }
        centre.xz += 0.065 * sin(seed.zx * 24.0 + time * vec2(2.3, 1.8));
        float pop = smoothstep(0.0, 0.16, Submerged.w - centre.y);
        size = vec2((0.012 + 0.03 * r.z) * (1.3 - 0.3 * pop));
        pigment = vec4(0.72, 0.94, 1.0, 0.82 * pop);
    } else if (id < int(Population.x)) {
        kind = 0;
        vec3 drift = vec3(0.25, 0.0625, 0.125) * time;
        drift += sin(time * vec3(0.75, 1.25, 0.5) + r.yzx * 6.28) * 0.21;
        centre = mod(r * extent + drift - camera + extent * 0.5, extent) - extent * 0.5;

        pigment = vec4(1.0, 0.92, 0.78, 0.32 * (0.65 + 0.35 * sin(r.z * 42.0 + time)));
        if (Submerged.w <= 0.0) {
            float fade;
            centre += wind_carry(centre, r.y, time, fade);
            pigment.a *= fade;
        }
        if (Submerged.w > 0.0) {
            kind = 7;
            centre.y = mod(centre.y - time * 0.09375 + extent * 0.5, extent) - extent * 0.5;
            pigment.rgb = mix(vec3(0.51, 0.82, 0.93), vec3(0.96, 0.88, 0.63), r.z);
            pigment.a *= 1.3 * smoothstep(0.0, 0.3, Submerged.w - centre.y);
            size *= 0.72;
        }
    } else {
        int slot = id - int(Population.x + Population.y);
        int source = slot / int(Particles.w);
        int spark = slot % int(Particles.w);
        vec4 mote = ember(source, spark);
        centre = mote.xyz;
        // Sparks and smoke lean away with the wind, more the higher they have risen.
        float risen = clamp(centre.y - TorchPos[source].y, 0.0, 3.0);
        vec2 lean = wind_at(centre).velocity * 0.07 * risen * risen;
        centre.xz += lean * min(1.0, 2.0 / max(length(lean), 0.001));
        kind = 4;
        pigment = vec4(TorchColor[source].rgb * 1.65, mote.a * 0.87);
        if (quality >= 3.0 && spark % 5 == 4) {
            kind = 5;
            centre.xz += 0.09 * sin(centre.y * 6.0 + time + r.xz * 6.28);
            size *= 8.0;
            pigment = vec4(vec3(0.38), mote.a * 0.14);
            // Smoke takes its own torch's light, with the same falloff as lamps.fsh, or it stacks to black.
            vec3 to = TorchPos[source].xyz - centre;
            float d2 = dot(to, to);
            float fade = max(1.0 - d2 / (TorchPos[source].w * TorchPos[source].w), 0.0);
            flame = TorchColor[source].rgb * ((TorchPos[source].w / 13.0) * 0.52 * fade * fade / (0.65 + 0.48 * d2));
        }
    }
    float distance = length(centre);
    radius = kind == 4 || kind == 5 ? 20.0 : min(radius, extent * 0.5);
    pigment.a *= smoothstep(0.2, 0.85, distance) * (1.0 - smoothstep(radius * 0.65, radius, distance));
    if (pigment.a < 0.002) {
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        return;
    }
    vec3 billboard = transpose(mat3(ViewRotation)) * vec3(corner * size, 0.0);
    gl_Position = WorldToClip * vec4(centre + billboard, 1.0);
}
