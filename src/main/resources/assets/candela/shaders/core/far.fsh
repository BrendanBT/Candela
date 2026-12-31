#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:fog.glsl>
#include <candela:far.glsl>

uniform sampler2D FarMaskSampler;
#ifdef GRASS
uniform sampler2D BlocksSampler;
#endif

layout(location = 0) in vec4 surfaceColor;
layout(location = 1) in vec3 relative;
layout(location = 2) in vec2 maskPosition;
layout(location = 3) in vec3 local;
layout(location = 4) in vec2 grassUv;

layout(location = 0) out vec4 fragColor;

float child_ready(int q) {
    return q == 0 ? ChildReady.x : q == 1 ? ChildReady.y : q == 2 ? ChildReady.z : ChildReady.w;
}

// Leaves each pixel to one level of detail. Around the distance where two levels meet they share the pixels, with the
// coarser one taking more and more of them, and newly built tiles cross-fade in smoothly.
bool other_level(float dither, float fadeDither) {
    int bits = floatBitsToInt(Offset.w);
    int level = bits & 7;
    float selfReady = float((bits >> 8) & 255) / 255.0;
    float parentReady = float((bits >> 16) & 255) / 255.0;
    bool hasParent = (bits & 8) != 0;
    float exact = log2(max(length(relative.xz), 1.0) / Detail.x) + 1.0;
    float shifted = exact + (dither - 0.5) * BLEND;
    // A little overlap: the two levels' faces do not lie at quite the same distance, and a pixel must not fall between.
    int coarsest = clamp(int(floor(shifted - 0.04)), int(Detail.y), int(Detail.z));
    int finest = clamp(int(floor(shifted + 0.04)), int(Detail.y), int(Detail.z));
    int wanted = coarsest > level ? coarsest : min(finest, level);
    if (wanted > level) {
        if (!hasParent) return false;
        if (selfReady < 1.0 && fadeDither >= selfReady) return true;
        return fadeDither < parentReady;
    }
    if (wanted < level) {
        ivec2 quarter = ivec2(greaterThanEqual(local.xz, vec2(TILE_CELLS * 0.5 * float(1 << level))));
        int q = quarter.x + 2 * quarter.y;
        if ((bits >> (4 + q) & 1) == 0) return false;
        if (fadeDither < child_ready(q)) return true;
        return selfReady < 1.0 && fadeDither >= selfReady;
    }
    if (hasParent && selfReady < 1.0 && fadeDither >= selfReady) {
        return fadeDither < parentReady;
    }
    if (!hasParent && selfReady < 1.0 && fadeDither >= selfReady) {
        return true;
    }
    return false;
}

float random(vec3 cell) {
    cell = fract(cell * vec3(0.1031, 0.1030, 0.0973));
    cell += dot(cell, cell.yxz + 33.33);
    return fract((cell.x + cell.y) * cell.z) - 0.5;
}

// Stands in for textures and small plants. Every size of spot fades out before it gets smaller than a pixel.
float texture_detail() {
    vec3 p = local + vec3(0.01, 0.01, 0.01);
    float pixel = max(length(fwidth(p.xz)), fwidth(p.y));
    float sum = 0.0;
    float size = 0.25;
    for (int i = 0; i < 4; i++) {
        float visible = clamp(2.0 - 2.0 * pixel / size, 0.0, 1.0);
        if (visible > 0.0) {
            sum += random(floor(p / size)) * visible;
        }
        size *= 2.0;
    }
    return 1.0 + 0.16 * sum * surfaceColor.a;
}

void main() {
    float dither = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
    float fadeDither = fract(dither + 0.6180339887);

    #ifdef GRASS
    vec4 texel = textureLod(BlocksSampler, grassUv, 0.0);
    if (texel.a < 0.5) {
        discard;
    }
    #endif

    #ifdef BLENDED
    if (other_level(dither, fadeDither)) {
        discard;
    }
    #endif

    #ifdef NEAR
    int size = int(MaskOrigin.z);
    vec4 chunk = texelFetch(FarMaskSampler, ivec2(floor(maskPosition)) & (size - 1), 0);
    float real = chunk.g;
    // Where real terrain has arrived the distant version dithers away. Offset, so it does not line up with the levels.
    if (chunk.b > fract(dither + 0.3819660113) * 0.998 + 0.001) {
        discard;
    }
    #endif

    #ifdef GRASS
    vec3 albedo = surfaceColor.rgb * texel.rgb * GrassParams.x;
    #else
    float detail = texture_detail();
    #ifdef NEAR
    // Under the outermost real chunks this only shows through gaps and through real water, where it acts as the bed.
    if (real > 0.25 && surfaceColor.a == 0.0) {
        detail *= 0.45;
    }
    #endif
    vec3 albedo = surfaceColor.rgb * detail;
    #endif

    // Test aid (ChunkMask.tint): distant pixels inside the real chunks.
    vec2 away = floor(maskPosition) - floor(MaskOrigin.xy);
    if (GrassParams.y > 0.0 && dot(away, away) <= GrassParams.y * GrassParams.y) {
        fragColor = vec4(1.0, 0.0, 1.0, 1.0);
        return;
    }

    float alpha = 1.0;
    #ifndef GRASS
    // Only the tops of fluids carry alpha 0. Blue ones are water (not lava): mark them for core/water.fsh.
    if (surfaceColor.a == 0.0 && surfaceColor.b > surfaceColor.r * 0.5) alpha = 253.0 / 255.0;
    #endif

    fragColor = apply_fog(vec4(albedo, alpha), length(relative), fog_cylindrical_distance(relative),
        FogEnvironmentalStart, FogEnvironmentalEnd, FogRenderDistanceStart, FogRenderDistanceEnd, FogColor);
}
