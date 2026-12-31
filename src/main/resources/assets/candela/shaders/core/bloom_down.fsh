#version 330
#extension GL_ARB_separate_shader_objects : require

#ifdef FIRST
#include <candela:lighting.glsl>
#define BLOCKS_ONLY
#include <candela:light_volume.glsl>
#include <candela:material.glsl>
#endif

layout(std140) uniform Bloom {
    vec4 Params; // threshold, knee (both after exposure), exposure, strength per level
    vec4 Sun;    // x: 1 while the light volume is current, y: beam count, w: extra gain for the sun, 0 while it is not in view
    vec4 Beams[16]; // per beam: x, z, bottom, top relative to the camera; radius
};
uniform sampler2D SourceSampler;
uniform sampler2D DepthSampler;

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

#ifdef FIRST
uniform sampler2D SurfaceSampler;
uniform sampler2D AlbedoSampler;

// Share of an emitter's own colour that goes into the glow, whatever the threshold. At 100% this gives
// roughly +15 of 255 on a night sky just beside a glowstone.
const float EMISSION = 0.5;

// A beam is thinner and longer than a lamp, so a smaller share of it glows.
const float BEAM = 0.6;

// Whether the view ray runs through the core of a beam with nothing clearly in front. The beam need not have
// written depth: the game draws it without when it sorts transparency itself.
bool in_beam(vec2 uv, float depth) {
    vec3 ray = normalize(position_at(uv, 0.5));
    float flatness = max(dot(ray.xz, ray.xz), 1e-6);
    float seen = depth > 0.0 ? length(position_at(uv, depth).xz) : 1e9;
    for (int i = 0; i < int(Sun.y); i++) {
        vec4 beam = Beams[2 * i];
        float radius = Beams[2 * i + 1].x;
        float along = dot(beam.xy, ray.xz) / flatness;
        float height = ray.y * along;
        if (along > 0.0 && height > beam.z && height < beam.w && distance(ray.xz * along, beam.xy) < radius
                && seen > length(beam.xy) - radius - 0.1) return true;
    }
    return false;
}

// 0 to 1: how much of this pixel is a light source. The strongest wins: the glow of a LabPBR material (only while
// materials are drawn), the light emitting block the pixel lies in (from the light volume, while it is current),
// or a beacon or gateway beam. Glowing entities and emitters outside the volume only pass the threshold.
float emission(vec2 uv, vec3 c) {
    // Dark texels of an emitting block, such as the stick of a torch, do not shine. Most of a night ends here.
    float lit = smoothstep(0.1, 0.45, max(c.r, max(c.g, c.b)) * Params.z);
    if (lit <= 0.0) return 0.0;
    float depth = textureLod(DepthSampler, uv, 0.0).r;
    if (Sun.y > 0.0 && in_beam(uv, depth)) return BEAM;
    if (depth <= 0.0) return 0.0;
    float glow = 0.0;
#ifndef LIGHT
    if (MaterialParams.x >= 0.0) {
        ivec2 p = ivec2(uv * vec2(textureSize(AlbedoSampler, 0)));
        Material m = material_unpack(texelFetch(SurfaceSampler, p, 0), texelFetch(AlbedoSampler, p, 0));
        if (m.present) glow = m.glow;
    }
#endif
    if (Sun.x > 0.0) {
        vec3 position = position_at(uv, depth);
        // Just behind the visible surface, inside the block it belongs to.
        ivec3 cell = ivec3(floor(position + normalize(position) * 0.02 + VolumeCamera.xyz));
        if (volume_inside(cell)) {
            vec4 block = texelFetch(BlockSampler, volume_texel(cell), 0);
            // Alpha one half marks an emitter; its colour is scaled by how much light it gives.
            if (block.a > 0.25 && block.a < 0.75)
                glow = max(glow, lit * clamp(max(block.r, max(block.g, block.b)) / 0.6, 0.0, 1.0));
        }
    }
    return glow;
}

vec3 clean(vec2 uv) {
    vec3 c = textureLod(SourceSampler, uv, 0.0).rgb;
    if (any(isnan(c)) || any(isinf(c))) return vec3(0.0);
    return clamp(c, vec3(0.0), vec3(64.0));
}

// Capped, so that traced light far above white does not flood the screen.
vec3 emitted(vec2 uv, vec3 c) {
    return min(c, vec3(2.0)) * EMISSION * emission(uv, c);
}

// Keeps what is above the threshold, with a soft start, and gives what emits light. NaN and infinity become black.
vec3 bright(vec2 uv, out vec3 own) {
    own = vec3(0.0);
    vec3 c = clean(uv);
    // The game's sun is no brighter than a white wall, so it is lifted where it stands in open sky.
    if (Sun.w > 0.0 && dot(c, vec3(0.2126, 0.7152, 0.0722)) > 0.7) {
        // Only the sun's own square (as core/water.fsh draws it): a circle would round its corners off.
        vec3 dir = normalize(position_at(uv, 0.5));
        float toLight = dot(dir, LightDirDensity.xyz);
        vec2 across = vec2(dir.z, dot(dir.xy, vec2(LightDirDensity.y, -LightDirDensity.x))) / max(toLight, 0.1);
        if (toLight > 0.5 && max(abs(across.x), abs(across.y)) < 0.078 && textureLod(DepthSampler, uv, 0.0).r <= 0.0) {
            c *= 1.0 + Sun.w;
        }
    }
    float peak = max(c.r, max(c.g, c.b));
    float level = peak * Params.z;
    float soft = clamp(level - Params.x + Params.y, 0.0, 2.0 * Params.y);
    soft = soft * soft / (4.0 * Params.y);
    vec3 above = c * (max(soft, level - Params.x) / max(level, 1e-4));
#ifdef LIGHT
    // Without the light volume lamps only have the threshold, so strong colours get more of it. White stays as it is.
    if (Sun.x <= 0.0) above *= 1.0 + 2.0 * (peak - min(c.r, min(c.g, c.b))) / max(peak, 1e-4);
#endif
#ifndef INNER
    own = emitted(uv, c);
#endif
    return above;
}

// A tap with both parts: what is above the threshold and what emits, the stronger.
vec3 lit_tap(vec2 uv) {
    vec3 own;
    vec3 above = bright(uv, own);
    return max(above, own);
}
#else
vec3 lit_tap(vec2 uv) {
    return textureLod(SourceSampler, uv, 0.0).rgb;
}
#endif

// Average of four taps. The first level also turns down single very bright pixels, which would flicker with jitter and noise.
vec4 group(vec3 a, vec3 b, vec3 c, vec3 d, float share) {
    vec3 sum = (a + b + c + d) * 0.25;
#ifdef FIRST
    share /= 1.0 + dot(sum, vec3(0.2126, 0.7152, 0.0722)) * Params.z;
#endif
    return vec4(sum, 1.0) * share;
}

// Down to a half: thirteen taps in five overlapping boxes. Straight to a quarter or an eighth: the four or sixteen
// taps that cover each source pixel of a target pixel once. Every tap is itself the mean of four source pixels.
void main() {
    vec2 t = 1.0 / vec2(textureSize(SourceSampler, 0));
#ifdef LIGHT
    vec3 sum = vec3(0.0);
    for (int y = -3; y <= 3; y += 2) {
        for (int x = -3; x <= 3; x += 2) sum += lit_tap(texCoord + t * vec2(x, y));
    }
    vec4 total = vec4(sum / 16.0, 1.0);
#elif defined(FOUR)
    vec4 total = group(lit_tap(texCoord + t * vec2(-1, -1)), lit_tap(texCoord + t * vec2(1, -1)),
        lit_tap(texCoord + t * vec2(-1, 1)), lit_tap(texCoord + t * vec2(1, 1)), 1.0);
#else
    vec3 a = lit_tap(texCoord + t * vec2(-2, -2)), b = lit_tap(texCoord + t * vec2(0, -2)), c = lit_tap(texCoord + t * vec2(2, -2));
    vec3 d = lit_tap(texCoord + t * vec2(-2, 0)), e = lit_tap(texCoord), f = lit_tap(texCoord + t * vec2(2, 0));
    vec3 g = lit_tap(texCoord + t * vec2(-2, 2)), h = lit_tap(texCoord + t * vec2(0, 2)), i = lit_tap(texCoord + t * vec2(2, 2));
#if defined(FIRST) && defined(INNER)
    vec2 uj = texCoord + t * vec2(-1, -1), uk = texCoord + t * vec2(1, -1), ul = texCoord + t * vec2(-1, 1), um = texCoord + t * vec2(1, 1);
    vec3 oj, ok, ol, om;
    vec3 j = bright(uj, oj), k = bright(uk, ok), l = bright(ul, ol), m = bright(um, om);
    // Emitters are read from these four taps only, which cover every source pixel of this one once.
    oj = emitted(uj, clean(uj));
    ok = emitted(uk, clean(uk));
    ol = emitted(ul, clean(ul));
    om = emitted(um, clean(um));
#else
    vec3 j = lit_tap(texCoord + t * vec2(-1, -1)), k = lit_tap(texCoord + t * vec2(1, -1));
    vec3 l = lit_tap(texCoord + t * vec2(-1, 1)), m = lit_tap(texCoord + t * vec2(1, 1));
#endif
    vec4 total = group(j, k, l, m, 0.5) + group(a, b, d, e, 0.125) + group(b, c, e, f, 0.125)
        + group(d, e, g, h, 0.125) + group(e, f, h, i, 0.125);
#endif
    vec3 result = total.rgb / total.a;
#if defined(FIRST) && defined(INNER)
    // Added after the weighted average: it would count the four emitting taps as a firefly and turn them down.
    result = max(result, (oj + ok + ol + om) * 0.25);
#endif
    fragColor = vec4(result, 1.0);
}
