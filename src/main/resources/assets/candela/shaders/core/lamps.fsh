#version 330
#extension GL_ARB_separate_shader_objects : require

#include <candela:lighting.glsl>
#define BLOCKS_ONLY
#include <candela:light_volume.glsl>
#include <candela:material.glsl>
#include <candela:surface.glsl>

uniform sampler2D SurfaceSampler;
layout(location = 0) out vec4 fragColor;

// Smooth 2x2x2 trilinear voxel solidity in LightVolume coordinates so raster shadows have soft penumbras without stair-stepped teeth.
float voxel_solidity(vec3 gridPos) {
    vec3 p = gridPos - 0.5;
    ivec3 base = ivec3(floor(p));
    vec3 f = p - vec3(base);
    float sum = 0.0;
    for (int i = 0; i < 8; i++) {
        ivec3 corner = ivec3(i & 1, (i >> 1) & 1, i >> 2);
        ivec3 cell = base + corner;
        float solid = (volume_inside(cell) && texelFetch(BlockSampler, volume_texel(cell), 0).a > 0.75) ? 1.0 : 0.0;
        vec3 w = mix(1.0 - f, f, vec3(corner));
        sum += solid * w.x * w.y * w.z;
    }
    return sum;
}

// Only shadow the strongest contributors at this surface. March short spans with fewer
// samples and integrate opacity before taking the exponential.
float torch_visibility(vec3 position, vec3 flatNormal, vec3 to) {
    float away = length(to);
    if (away <= 0.75) {
        return 1.0;
    }
    vec3 dir = to / away;
    vec3 start = position + flatNormal * 0.42 + dir * 0.18;
    vec3 span = position + to - dir * 0.42 - start;
    float marchLen = length(span);
    float vis = 1.0;
    if (marchLen > 0.25) {
        int steps = min(int(ceil(marchLen * 1.5)), TorchCounts.y > 2.5 ? 16 : 10);
        vec3 stepDir = span / float(steps);
        vec3 p = start + VolumeCamera.xyz + stepDir * 0.5;
        float opacity = 0.0;
        for (int s = 0; s < steps; s++, p += stepDir) {
            if (TorchCounts.y < 1.5) {
                ivec3 cell = ivec3(floor(p));
                if (volume_inside(cell) && texelFetch(BlockSampler, volume_texel(cell), 0).a > 0.75) {
                    return 0.0;
                }
            } else {
                opacity += max(voxel_solidity(p) - 0.20, 0.0);
                if (opacity > 1.5) break;
            }
        }
        vis = exp(-opacity * (marchLen / float(steps)) * 2.8);
    }
    if (vis > 0.25 && TorchCounts.y > 1.5) {
        float contactReach = min(away - 0.50, 1.75);
        if (contactReach > 0.20) {
            int contactSteps = TorchCounts.y > 2.5 ? 6 : 4;
            for (int s = 1; s <= contactSteps; s++) {
                float distAlong = contactReach * float(s) / float(contactSteps);
                vec3 samplePos = position + flatNormal * 0.06 + dir * distAlong;
                vec4 clip = WorldToClip * vec4(samplePos, 1.0);
                if (clip.w <= 0.0) {
                    continue;
                }
                vec2 uv = clip.xy / clip.w * 0.5 + 0.5;
                if (any(lessThan(uv, vec2(0.0))) || any(greaterThan(uv, vec2(1.0)))) {
                    continue;
                }
                float sceneDepth = textureLod(DepthSampler, uv, 0.0).r;
                if (sceneDepth > 0.0) {
                    float hitDist = length(position_at(uv, sceneDepth));
                    float rayDist = length(samplePos);
                    if (hitDist < rayDist - 0.03 && rayDist - hitDist < (0.08 + 0.12 * distAlong)) {
                        vis *= 0.35;
                        break;
                    }
                }
            }
        }
    }
    return vis;
}

vec3 raster_torches(vec3 position, vec3 normal, vec3 flatNormal, float aligned) {
    int count = int(TorchCounts.x);
    if (count == 0 || dot(position, position) > 54.0 * 54.0) {
        return vec3(0.0);
    }
    vec3 inside = position - flatNormal * 0.03;
    vec3 pixelBlock = floor(inside + VolumeCamera.xyz);
    vec2 power = vec2(0.0);
    ivec2 lamps = ivec2(0);
    vec2 attenuation = vec2(0.0);
    for (int i = 0; i < count; i++) {
        vec4 lp = TorchPos[i];
        vec3 to = lp.xyz - position;
        float d2 = dot(to, to);
        if (d2 >= lp.w * lp.w) continue;
        vec4 lc = TorchColor[i];
        if (pixelBlock == floor(lp.xyz + VolumeCamera.xyz)) continue;
        float facing = aligned < 0.5 ? 0.65 : dot(to, normal) * inversesqrt(max(d2, 1e-4)) + 0.14 * lc.w;
        float fade = 1.0 - d2 / (lp.w * lp.w);
        float atten = (lp.w / 13.0) * 0.80 * fade * fade * min(facing, 1.0) / (0.65 + 0.48 * d2);
        float score = atten * dot(lc.rgb, vec3(0.35, 0.45, 0.2));
        if (score > power.x) {
            power = vec2(score, power.x);
            lamps = ivec2(i, lamps.x);
            attenuation = vec2(atten, attenuation.x);
        } else if (score > power.y) {
            power.y = score;
            lamps.y = i;
            attenuation.y = atten;
        }
    }
    vec3 direct = vec3(0.0);
    int budget = TorchCounts.y > 2.5 ? 2 : 1;
    for (int i = 0; i < budget; i++) {
        if (power[i] < 0.001) break;
        int lamp = lamps[i];
        float vis = torch_visibility(position, flatNormal, TorchPos[lamp].xyz - position);
        direct += TorchColor[lamp].rgb * attenuation[i] * vis;
    }
    return direct;
}

// One set of shadow tests per 2x2 neighbourhood. Composite rejects neighbours
// across depth edges and keeps the emitter itself at full resolution.
void main() {
    ivec2 pixel = min(ivec2(gl_FragCoord.xy) * 2, textureSize(DepthSampler, 0) - 1);
    float depth = texelFetch(DepthSampler, pixel, 0).r;
    if (depth <= 0.0) {
        fragColor = vec4(0.0);
        return;
    }
    vec3 position = pixel_position(pixel, depth);
    float solid;
    vec3 flatNormal = surface_normal(pixel, position, depth, solid);
    vec3 normal = flatNormal;
    if (MaterialParams.x >= 0.0) {
        vec4 surface = texelFetch(SurfaceSampler, pixel, 0);
        if (surface.b > 0.0) normal = octahedral_decode(surface.rg);
    }
    float aligned = smoothstep(0.93, 0.98, max(abs(flatNormal.x), max(abs(flatNormal.y), abs(flatNormal.z)))) * solid;
    fragColor = vec4(raster_torches(position, normal, flatNormal, aligned), 1.0);
}
