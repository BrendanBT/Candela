#version 330
#extension GL_ARB_separate_shader_objects : require
#include <candela:lighting.glsl>
#include <candela:shadow_lookup.glsl>
#include <candela:tone.glsl>
#include <candela:light_volume.glsl>
#include <candela:falls_edge.glsl>

// One quad for each faked puff of mist; its place follows from the time alone. See particle/FauxPuffs.java.
struct Source {
    vec4 place; // xyz: middle of the foot from the camera, w: index of its first puff
    vec4 box;   // half width, rise, half depth, open sides
    vec4 puff;  // count, radius, density, life in seconds
    vec4 air;   // wind x and z, seed, 1 for spray: clusters of thrown drops, seen from afar
};

layout(std140) uniform FauxPuffs {
    vec4 Head; // seconds, sources
    Source Sources[48];
};

layout(location = 0) out vec2 at;          // blocks from the puff's middle, across its face
layout(location = 1) flat out vec4 shape;  // radius, density, seed, age in seconds
layout(location = 2) flat out vec3 tone;
layout(location = 3) out float distance_to;

const float FLAT = 0.55;

float hash(float n) {
    return fract(sin(n) * 43758.5453);
}

void main() {
    int id = gl_VertexIndex / 6;
    int v = gl_VertexIndex % 6;
    int n = 0;
    while (n + 1 < int(Head.y) && int(Sources[n + 1].place.w) <= id) n++;
    Source s = Sources[n];
    float k = float(id - int(s.place.w));
    float seed = s.air.z + k * 17.31;
    float life = s.puff.w * (0.75 + 0.5 * hash(seed + 0.1));
    float turn = Head.x / life + (k + hash(seed + 0.2) * 0.7) / max(s.puff.x, 1.0);
    float phase = fract(turn);
    seed += floor(turn) * 3.77;
    vec2 away, along;
    float out_half, offset;
    edge_pick(s.box.xz, uint(s.box.w), fract(k * 0.618034 + 0.2 * hash(seed + 0.3)), fract(Head.x * 0.11 + s.air.z * 0.37), away, along, out_half, offset);
    float radius = s.puff.y * (0.55 + 0.75 * phase) * (0.8 + 0.4 * hash(seed + 0.4));
    vec3 centre = s.place.xyz;
    centre.xz += along * (offset + (hash(seed + 0.5) - 0.5) * 0.8)
        + away * (out_half + 0.4 + phase * (1.5 + 4.5 * hash(seed + 0.6))) + s.air.xy * phase * life * 0.6;
    // A low veil: it lies on the water and only some of it rises.
    float high = hash(seed + 0.7);
    centre.y += 0.3 + radius * 0.4 + phase * s.box.y * 2.0 * high * high;
    float distance = length(centre);
    // Thinner as it spreads; none right before the eye, where it would cover the view and cost the most.
    float density = s.puff.z * smoothstep(0.0, 0.18, phase) * (1.0 - smoothstep(0.45, 1.0, phase))
        * smoothstep(3.0, 6.0, distance);
    // Never wide on the screen: that hides the view and costs the most.
    radius = min(radius, distance * 0.22);
    bool spray = s.air.w > 0.5;
    if (spray) {
        // Thrown up and out, and down again; it comes in as the real drops thin out.
        radius = s.puff.y * (0.6 + 0.4 * hash(seed + 0.4));
        centre = s.place.xyz;
        centre.xz += along * offset + away * (out_half + 0.1 + phase * (0.1 + 0.6 * hash(seed + 0.6))) + s.air.xy * phase * life * 0.3;
        centre.y += 0.25 + 4.0 * phase * (1.0 - phase) * s.box.y * high * high;
        distance = length(centre);
        density = s.puff.z * smoothstep(0.0, 0.15, phase) * (1.0 - smoothstep(0.7, 1.0, phase)) * smoothstep(16.0, 40.0, distance);
    }
    shape = vec4(radius, spray ? -density : density, hash(seed + 0.8) * 61.0, phase * life);

    ivec3 cell = ivec3(floor(centre + VolumeCamera.xyz));
    vec3 local = vec3(0.0);
    if (VolumeCamera.w > 0.0 && volume_inside(cell)) local += texelFetch(LightSampler, volume_texel(cell), 0).rgb;
    float sun = ShadowParams.x > 0.0 ? shadow_lit(centre) : 1.0;
    if (HeldLight.w > 0.0) local += HeldLight.rgb * Display.z / (1.0 + dot(centre - Hand.xyz, centre - Hand.xyz));
    vec3 color = to_linear(vec3(0.86, 0.9, 0.95)) * (0.025 + local + MaterialParams.w * (0.28 * AmbientColor.rgb + LightColorPhase.rgb * sun)) * 1.3;
    tone = Display.x > 0.5 ? color : to_srgb(color);

    // The quad faces the camera's place, not its view, so turning the head moves no speck.
    vec3 toward = centre / max(distance, 0.001);
    vec3 right = normalize(cross(toward, vec3(0.0, 1.0, 0.0)) + vec3(1.0e-4, 0.0, 0.0));
    vec3 up = cross(right, toward);
    vec2 corner = vec2(v == 0 || v == 3 || v == 5 ? -1.0 : 1.0, v == 0 || v == 1 || v == 3 ? -1.0 : 1.0);
    at = corner * vec2(radius, radius * (spray ? 0.8 : FLAT));
    vec3 point = centre + right * at.x + up * at.y;
    distance_to = length(point);
    gl_Position = density > 0.004 ? WorldToClip * vec4(point, 1.0) : vec4(2.0, 2.0, 2.0, 1.0);
}
