// The start of every particle element's vertex shader: include this first, then the element's own includes, define
// speck(), and include particle_main.glsl last. See dev.candela.particle.base.ParticleElement for the rules.
#ifndef CANDELA_PARTICLE_BASE_GLSL
#define CANDELA_PARTICLE_BASE_GLSL
#include <candela:lighting.glsl>
#include <candela:tone.glsl>
#include <candela:local_wind.glsl>

layout(std140) uniform ElementView {
    vec4 View;  // x: seconds, starts again once an hour, y: half the projection's height scale, z: window height, w: drawn height
    vec4 Eye;   // camera place, x and z modulo 4096
    vec4 Plain; // block and sky light at the camera, 0 to 1
};

layout(std140) uniform ElementHead {
    vec4 Head;    // x: blocks a texel, y: alpha of see-through specks, z: reach in blocks, w: quality 1 to 4
    ivec4 Counts; // x: specks
};

#include <candela:particle_light.glsl>

struct Speck {
    vec3 at;     // the middle, blocks from the camera
    ivec4 rect;  // x, y, width and height in texels of the sheet
    ivec2 size;  // texels drawn from sheets 1 and 2; (0, 0) = as many as rect has. Sheet 0 always draws those of rect
    vec3 tint;   // sRGB
    int sheet;   // 0: the element's own, 1: the game's particles, 2: blocks
    float roll;  // radians, for sheet 1 only
    bool veil;   // drawn with the element's one flat alpha
    bool shown;
};

// Specks are gone at this distance, before they jump to the other side of their box.
float Edge = 512.0;

// 0 to 1, the same for the same speck and k. k from 100 on belongs to the base.
float rnd(int i, int k) {
    uint h = (uint(i) + 1u) * 2654435769u + uint(k) * 1640531527u;
    h ^= h >> 15;
    h *= 2654435769u;
    h ^= h >> 15;
    h *= 2654435769u;
    h ^= h >> 16;
    return float(h >> 8) / 16777216.0;
}

// Age 0 to 1 and number of the round, for a life in seconds. Does not jump when the clock starts again.
vec2 cycle(float life, float offset) {
    float rounds = max(1.0, round(3600.0 / life));
    float x = View.x * rounds / 3600.0 + offset;
    return vec2(fract(x), mod(floor(x), rounds));
}

// A place fixed in the world, in a box around the camera: seed 0 to 1, path in blocks wrapped to the box, box a power
// of two from 8 to 256 and at least twice the reach.
vec3 around(vec3 seed, vec3 path, float box) {
    Edge = min(Edge, 0.5 * box);
    return mod(seed * box + path - Eye.xyz, box) - 0.5 * box;
}
#endif
