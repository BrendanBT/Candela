#ifndef CANDELA_SURF_GLSL
#define CANDELA_SURF_GLSL
// The open sea, the surf and the shore. Shared by the moving surface, the water's shading and the spray, so that they
// agree. Methods: the simulated sea as a sum of sharpened sines, listed by render/water/SeaWaves.java, which sums them
// the same way; growth of the surf over a shallow bed by Green's law and breaking at 0.78 of the depth; its crests
// along lines of equal distance to the shore.
// Pipelines that include this add Surf.add to their layout and bind it.
layout(std140) uniform Surf {
    mat4 SurfClip;    // camera relative position to clip space
    vec4 SurfGrid;    // the shore field's corner relative to the camera (x, z), its side, on
    vec4 SurfEye;     // camera x and z modulo 4096, camera height, wave clock in seconds
    vec4 SurfSea;     // where the wind blows (x, z), sea state 0 to 2, water quality
    vec4 SurfSky;     // rain strength, daylight, seconds, unused
    vec4 SurfBoats[4]; // two camera relative places each
    vec4 SeaSize;     // whole height of the wind's sea and of the swell in blocks, unused, the highest crest
    vec4 SeaMore;     // unused
    vec4 SeaCount;    // where the waves of the wind, the swell and the third system end in the list, unused
    vec4 SeaWave[40]; // radians a block along x and z, phase at the camera, height
};

// r: water's block height or -2048, g: depth, b: blocks to the waterline (negative on land), a: openness, 0 = no waves.
uniform sampler2D ShoreMap;
// How far the open sea stands in for the surf, 0 to 1, eased.
uniform sampler2D ShoreJoin;

const float SURF_NONE = -2048.0;
const float SURF_TURN = 6.28318531;
// A source block's surface above its block height.
const float SURF_FILL = 0.888889;

struct Shore {
    float surface; // camera relative height of the water, or -10000
    float depth;
    float dist;
    float open;
    float join; // 0 the surf alone, 1 the open sea alone
    float sea;  // share of the open sea's height
};

ivec2 surf_inside(ivec2 cell) {
    return clamp(cell, ivec2(0), ivec2(int(SurfGrid.z) - 1));
}

vec4 surf_cell(ivec2 cell) {
    return texelFetch(ShoreMap, surf_inside(cell), 0);
}

float surf_join(ivec2 cell) {
    return texelFetch(ShoreJoin, surf_inside(cell), 0).r;
}

// The field at a camera relative x and z. Height and depth come from the column itself, the rest is smooth.
Shore shore_at(vec2 position) {
    vec2 local = position - SurfGrid.xy;
    if (SurfGrid.w < 0.5 || any(lessThan(local, vec2(1.0))) || any(greaterThan(local, vec2(SurfGrid.z - 1.0)))) {
        return Shore(-10000.0, 16.0, 32.0, 0.0, 0.0, 0.0);
    }
    vec4 own = surf_cell(ivec2(floor(local)));
    vec2 q = local - 0.5;
    ivec2 cell = ivec2(floor(q));
    vec2 f = q - floor(q);
    vec4 a = surf_cell(cell), b = surf_cell(cell + ivec2(1, 0)), c = surf_cell(cell + ivec2(0, 1)), d = surf_cell(cell + ivec2(1));
    vec3 smoothed = mix(mix(a.gba, b.gba, f.x), mix(c.gba, d.gba, f.x), f.y);
    float surface = own.r <= SURF_NONE ? -10000.0 : own.r + SURF_FILL - SurfEye.z;
    float join = mix(mix(surf_join(cell), surf_join(cell + ivec2(1, 0)), f.x),
        mix(surf_join(cell + ivec2(0, 1)), surf_join(cell + ivec2(1)), f.x), f.y);
    return Shore(surface, smoothed.x, smoothed.y, smoothed.z, join, join * smoothstep(0.02, 0.25, smoothed.z));
}

float surf_whole(float frequency, float span) {
    return max(round(frequency * span / SURF_TURN), 1.0) * SURF_TURN / span;
}

// Strength in blocks of the surf that rolls in, before the caps near players: nothing on a pond, 0.9 in a storm at sea.
float surf_swell(float open) {
    float sea = SurfSea.z * mix(0.08, 1.0, open);
    return sea <= 1.0 ? 0.4 * pow(max(sea, 0.0), 1.5) : mix(0.4, 0.9, min(sea - 1.0, 1.0));
}

// Phase of the surf: falls towards the shore as time passes, and the crests crowd together and slow near it.
float surf_phase(vec2 world, float dist) {
    float uneven = sin(world.x * surf_whole(0.21, 4096.0) + sin(world.y * surf_whole(0.13, 4096.0)) * 2.0)
        + sin(world.y * surf_whole(0.17, 4096.0));
    float d = max(dist, 0.0);
    return 0.5 * d + 2.6 * sqrt(d) + 0.7 * uneven + surf_whole(1.5, 3600.0) * SurfEye.w;
}

struct SurfWave {
    float height;   // above the flat water, blocks
    float breaking; // 0 to 1
    float since;    // share of a period since the last crest passed
    float share;    // of the surf here, the rest is the open sea
};

SurfWave surf_wave(vec2 position, Shore shore) {
    // Out of open water while the join still rises there.
    float weight = (1.0 - shore.join) * (1.0 - smoothstep(18.0, 20.0, shore.dist));
    if (shore.surface < -9000.0 || shore.open <= 0.001 || weight <= 0.0) return SurfWave(0.0, 0.0, 1.0, 0.0);
    vec2 world = position + SurfEye.xy;
    float open = shore.open;
    // Surf rolls in from the open sea even when the air here is still.
    float incoming = max(surf_swell(open), 0.2 * smoothstep(0.2, 0.6, open));
    float depth = max(shore.depth, 0.4);
    incoming *= clamp(pow(5.0 / depth, 0.25), 1.0, 1.45);
    float limit = 0.39 * depth;
    // Every swell that reaches a shallow bed ends in surf: the deeper share of it is stylised.
    float breaking = smoothstep(0.15, 0.6, incoming / limit) * smoothstep(0.05, 0.16, incoming);
    incoming = min(incoming, limit);
    float phase = surf_phase(world, shore.dist);
    float crest = pow(0.5 + 0.5 * sin(phase), 3.0);
    // Flat at the waterline and in narrow water.
    float height = weight * incoming * crest * smoothstep(0.8, 4.0, shore.dist);
    return SurfWave(height, breaking * weight, fract((phase - 1.570796) / SURF_TURN), weight);
}

// Share of the wind's sea and of the swell that stand at a camera relative x and z, and the third system's height.
vec3 sea_share(vec2 p) {
    return vec3(1.0, 1.0, 0.0);
}

// The sum of the listed waves: height about the middle, and its slope along x and z.
vec3 sea_sum(vec2 p, vec3 share) {
    vec3 sum = vec3(0.0);
    ivec3 end = ivec3(SeaCount.xyz);
    for (int i = 0; i < end.z; i++) {
        vec4 wave = SeaWave[i];
        float phase = dot(wave.xy, p) + wave.z;
        float s = sin(phase), c = cos(phase);
        float a = wave.w * (i < end.x ? share.x : i < end.y ? share.y : share.z);
        // The second harmonic, -0.15 cos of twice the phase, sharpens the crests.
        sum += a * vec3(s - 0.15 * (1.0 - 2.0 * s * s), wave.xy * (c + 0.6 * s * c));
    }
    return sum;
}

struct SeaWaveNow {
    float height; // above the flat water, blocks
    vec2 slope;
    float whole;  // height of the sea here, trough to crest
    float crest;  // height as a share of it
};

// The open sea at the place being shaded, set by surf_normal of core/water.fsh.
SeaWaveNow sea_now;

// The open sea at a camera relative x and z, never below the flat water, which would hide it.
SeaWaveNow sea_wave(vec2 p) {
    vec3 share = sea_share(p);
    float whole = length(vec3(SeaSize.xy * share.xy, share.z));
    vec3 sum = sea_sum(p, share);
    float height = 0.5 * whole + sum.x;
    if (height < 0.0) return SeaWaveNow(0.0, vec2(0.0), whole, 0.0);
    return SeaWaveNow(height, sum.yz, whole, height / max(whole, 0.05));
}

// Holds the open sea down near the eye and boats, softly: they do not ride the waves. As SeaSurface.limit and soft.
void sea_near(vec2 p, Shore shore, inout SeaWaveNow wave) {
    float far = length(p);
    float limit = max(0.0, -shore.surface - 0.15) + 0.5 * max(0.0, far - 2.0);
    vec2 away = far > 2.0 ? p / far : vec2(0.0);
    for (int i = 0; i < 8; i++) {
        vec2 off = p - (i % 2 == 0 ? SurfBoats[i / 2].xy : SurfBoats[i / 2].zw);
        far = length(off);
        float low = 0.15 + 0.5 * max(0.0, far - 1.5);
        if (low < limit) {
            limit = low;
            away = far > 1.5 ? off / far : vec2(0.0);
        }
    }
    if (limit <= 0.0) {
        wave.height = 0.0;
        wave.slope = vec2(0.0);
        return;
    }
    float x = wave.height / limit;
    if (x <= 0.7) return;
    float bend = exp((0.7 - x) / 0.3);
    float f = 0.7 + 0.3 * (1.0 - bend);
    wave.height = limit * f;
    wave.slope = bend * wave.slope + (f - x * bend) * 0.5 * away;
}

// The height the surface is drawn at. The surf is capped by 0.15 within 8 blocks of the player and boats.
float surf_height(vec2 position, Shore shore) {
    float height = 0.0;
    SurfWave surf = surf_wave(position, shore);
    if (surf.share > 0.0) {
        float nearest = length(position);
        for (int i = 0; i < 4; i++) {
            nearest = min(nearest, min(length(position - SurfBoats[i].xy), length(position - SurfBoats[i].zw)));
        }
        height = min(surf.height, mix(0.15, 0.9, smoothstep(8.0, 20.0, nearest)) * surf.share);
    }
    if (shore.sea > 0.0) {
        SeaWaveNow wave = sea_wave(position);
        sea_near(position, shore, wave);
        height += shore.sea * wave.height;
    }
    return height * (1.0 - smoothstep(52.0, 62.0, max(abs(position.x), abs(position.y))));
}
#endif
