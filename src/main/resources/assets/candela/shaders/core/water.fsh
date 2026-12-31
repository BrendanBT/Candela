#version 330
#extension GL_ARB_separate_shader_objects : require

#include <candela:lighting.glsl>
#include <candela:tone.glsl>
#include <candela:shadow_lookup.glsl>
#include <candela:surface.glsl>
#include <candela:haze.glsl>
#include <candela:drop_haze.glsl>
#include <candela:far_field.glsl>
#include <candela:local_wind.glsl>
#define LOCAL_WIND
#include <candela:waves.glsl>
#include <candela:surf.glsl>
#include <candela:surf_foam.glsl>
#include <candela:weather.glsl>
#include <candela:water_grid.glsl>

uniform sampler2D SceneSampler;      // lit, without water
uniform sampler2D WaterDepthSampler;
uniform sampler2D WaterSampler;      // rgb: tint, a: 64 water, 32 flowing, 0 to 15 share of daylight

uniform sampler2D RayMirrorSampler;
uniform sampler2D FarMaskSampler;    // r: how far the known world has faded into the horizon

layout(location = 0) in vec2 texCoord;

layout(location = 0) out vec4 fragColor;

// Light focused by the waves, on the ground below.
float caustics(vec2 p) {
    float t = WaveState.z;
    // The pattern drifts with the wind. It repeats every 128 blocks, as the drift does.
    p -= WaveState.xy * 0.25;
    vec2 warp = vec2(0.0);
    float light = 1.0;
    for (int i = 0; i < 3; i++) {
        warp += vec2(sin(p.y * wave_whole(2.21, 128.0) + warp.y * 1.3 + t * wave_whole(0.9, 3600.0) + float(i) * 1.7),
                     cos(p.x * wave_whole(2.04, 128.0) + warp.x * 1.2 - t * wave_whole(0.72, 3600.0) + float(i) * 2.3)) * 0.55;
        light *= abs(sin(p.x * wave_whole(1.53, 128.0) + p.y * wave_whole(1.02, 128.0) + warp.x * 0.9 + warp.y * 0.6 + float(i))) * 0.75 + 0.25;
    }
    return pow(1.0 - light, 3.0) * 1.6;
}

float noise(vec2 p) {
    return sin(p.x * 2.1 + sin(p.y * 1.7)) * sin(p.y * 2.3 + sin(p.x * 1.9)) * 0.5 + 0.5;
}

vec3 sky_color(vec3 dir) {
    #ifdef CANDELA_SKY
    return pow(sky_radiance(dir), vec3(1.0 / 2.2));
    #endif
    return mix(haze_color(dir), SkyColor.rgb, smoothstep(0.0, 0.45, dir.y));
}

#include <candela:water_caustics.glsl>

// Water colour of a distant column from the far field, or the plain ocean colour where it has none.
vec3 far_water_tint(vec3 position) {
    ivec2 texel = ivec2(floor(position.xz * 0.25 + FarField.xy)) & (max(int(FarField.z), 1) - 1);
    if (FarField.w > 0.5 && max(abs(position.x), abs(position.z)) < FarField.z * 2.0) {
        uint packed = uint(round(texelFetch(FarFieldSampler, texel, 0).a * 65535.0));
        if ((packed & 0x8000u) != 0u) {
            return vec3(float((packed >> 10) & 31u), float((packed >> 5) & 31u), float(packed & 31u)) / 31.0;
        }
    }
    return vec3(0.247, 0.463, 0.894);
}

// far.fsh marks the top of distant water with this alpha.
bool far_top(ivec2 pixel) {
    return int(texelFetch(SceneSampler, pixel, 0).a * 255.0 + 0.5) == 253;
}

// The haze and mist composite.fsh puts in front of land at this distance. Ultra's fog grid and the sunlit share of
// the air are not bound here, so through_air and the water's own sun visibility stand in for them.
vec3 atmosphere(vec3 color, vec3 dir, float distance, float hazeDistance, float lit) {
    hazeDistance = min(hazeDistance, 1024.0);
    airOpen = MaterialParams.w;
    color = through_air(color, dir, distance, hazeDistance, Shafts.x > 0.0 ? lit : 0.0);
    if (Weather.z > 0.0 && LocalGrid.w > 0.5) {
        float span = min(hazeDistance, Weather.z >= 3.0 ? 54.0 : 20.0);
        float tau = (mist_density(dir * (span * 0.125)) + 3.0 * mist_density(dir * (span * 0.625))) * span * 0.25;
        vec3 mist = haze_color(dir) * mix(1.0, 0.76, Weather.y);
        color = mix(color, Display.x > 0.5 ? to_linear(mist) : mist, 1.0 - exp(-tau));
    }
    return color;
}

// Follows the mirrored ray over the picture until it goes behind something.
vec4 mirror_scene(vec3 start, vec3 dir, float distance) {
    int steps = Water.y > 2.5 ? 40 : 20;
    float t = 0.15 + distance * 0.01;
    float grow = Water.y > 2.5 ? 1.13 : 1.28;
    float stride = 0.2 + distance * 0.012;
    float before = 0.0;
    for (int i = 0; i < steps; i++) {
        vec3 p = start + dir * t;
        vec4 clip = WorldToClip * vec4(horizon_bend(p), 1.0);
        vec2 uv = clip.xy / clip.w * 0.5 + 0.5;
        if (clip.w <= 0.0 || any(lessThan(uv, vec2(0.0))) || any(greaterThan(uv, vec2(1.0)))) {
            return vec4(0.0);
        }
        ivec2 pixel = ivec2(uv * vec2(textureSize(DepthSampler, 0)));
        float depth = texelFetch(DepthSampler, pixel, 0).r;
        float behind = depth > 0.0 ? length(p) - length(pixel_position(pixel, depth)) : -1.0;
        if (behind > 0.0) {
            if (behind > stride * 2.0 + 0.6) {
                before = t;
                t += stride;
                stride *= t > 64.0 ? (Water.y > 2.5 ? 1.19 : 1.38) : grow;
                continue;
            }
            float low = before;
            float high = t;
            for (int k = 0; k < 5; k++) {
                float middle = 0.5 * (low + high);
                clip = WorldToClip * vec4(horizon_bend(start + dir * middle), 1.0);
                uv = clip.xy / clip.w * 0.5 + 0.5;
                pixel = ivec2(uv * vec2(textureSize(DepthSampler, 0)));
                depth = texelFetch(DepthSampler, pixel, 0).r;
                if (depth > 0.0 && length(start + dir * middle) > length(pixel_position(pixel, depth))) {
                    high = middle;
                } else {
                    low = middle;
                }
            }
            vec2 edge = min(uv, 1.0 - uv);
            // Under water a far hit is lost in the scattered light, the same as finding nothing: no line between them.
            float kept = Submerged.w > 0.0 ? 1.0 - smoothstep(4.0, 16.0, high) : 1.0;
            return vec4(texelFetch(SceneSampler, pixel, 0).rgb, smoothstep(0.0, 0.08, min(edge.x, edge.y)) * kept);
        }
        before = t;
        t += stride;
        stride *= t > 64.0 ? (Water.y > 2.5 ? 1.19 : 1.38) : grow;
    }
    return vec4(0.0);
}

vec3 water_reflection(vec3 position, vec3 flatNormal, vec3 mirror, float distance, vec3 reflected, bool farWater, vec2 screen) {
    float covered = 0.0;
    vec3 open = reflected;
    // Distant land in the mirror is seen through a lot of air: veil it towards the sky, so it is never black.
    float veil = Submerged.w > 0.0 ? 0.0 : 0.65 * smoothstep(32.0, 128.0, distance);
    // Rays are not traced from the top of distant water.
    if (RayMore.x > 0.0 && !farWater) {
        // Rays also find what is off screen or hidden.
        vec4 found = textureLod(RayMirrorSampler, screen, 0.0);
        vec3 radiance = found.rgb / max(found.a, 0.01);
        if (Display.x > 0.5 && RayMore.y <= 0.0) radiance = to_linear(radiance);
        if (Display.x < 0.5 && RayMore.y > 0.0) radiance = to_srgb(radiance);
        reflected = mix(reflected, radiance, found.a);
        covered = found.a;
    } else if (Water.y > 1.5) {
        vec4 hit = mirror_scene(position + flatNormal * 0.05, mirror, distance);
        reflected = mix(reflected, mix(hit.rgb, open, veil), hit.a);
        covered = hit.a;
    }
    // The far height field assumes a ray from above the land; from under water it reports false hits.
    if (covered < 0.99 && Submerged.w <= 0.0) {
        vec4 farHit = far_reflection(position, mirror, max(distance * 0.5, 48.0), Display.x > 0.5);
        reflected = mix(reflected, mix(farHit.rgb, open, veil), farHit.a * (1.0 - covered));
    }
    return reflected;
}

vec3 absorption(vec3 tint) {
    return -log(clamp(tint, 0.04, 0.97)) * 0.10 + 0.03;
}

// The water-to-air interface has a critical angle. Outside Snell's window
// the viewer sees the submerged world reflected back down from the waves.
vec3 underwater(ivec2 pixel, float depth, float waterDepth, bool surface) {
    vec3 dir = normalize(position_at(texCoord, 0.5));
    vec3 p = position_at(texCoord, max(surface ? waterDepth : depth, 1e-6));
    float distance = min(length(p), 96.0);
    vec3 tint = Submerged.rgb / max(0.01, max(Submerged.r, max(Submerged.g, Submerged.b)));
    vec3 swallow = absorption(tint);
    float sunUp = max(LightDirDensity.y, 0.0);
    float openness = MaterialParams.w;
    vec3 sun = LightColorPhase.rgb * sunUp * openness;
    float down = max(Submerged.w - p.y, 0.0);
    vec3 deep = tint * (0.035 + 0.28 * openness * SkyColor.rgb + 0.17 * sun) * exp(-0.038 * Submerged.w);
    if (Display.x > 0.5) deep = to_linear(deep);
    vec3 color = texelFetch(SceneSampler, pixel, 0).rgb;
    if (surface) {
        vec3 flatNormal = normalize(cross(dFdx(p), dFdy(p)));
        if (any(isnan(flatNormal)) || abs(dot(flatNormal, dir)) < 0.001)
            flatNormal = vec3(0.0, -1.0, 0.0);
        if (dot(flatNormal, dir) > 0.0) flatNormal = -flatNormal;
        vec3 normal = water_normal(p, flatNormal, distance);
        float cosine = clamp(-dot(dir, normal), 0.0, 1.0);
        float discriminant = 1.0 - 1.333 * 1.333 * (1.0 - cosine * cosine);
        vec3 bent = refract(dir, normal, 1.333);
        vec3 mirror = water_mirror(dir, normal, flatNormal.y);
        // A mirrored ray that finds nothing sees only water, exactly as the background beside the surface does.
        vec3 reflected = water_reflection(p, flatNormal, mirror, distance, deep, false, texCoord);
        if (discriminant > 0.0) {
            // Near objects just past the interface have very little parallax. Bound the
            // displacement before sampling to avoid double images along the screen edge.
            float path = depth > 0.0 ? max(0.0, length(position_at(texCoord, depth)) - distance) : 24.0;
            vec4 projected = WorldToClip * vec4(p + bent * min(24.0, path), 1.0);
            vec2 uv = projected.xy / max(projected.w, 1e-4) * 0.5 + 0.5;
            vec2 delta = uv - texCoord;
            vec2 margin = max(min(texCoord, 1.0 - texCoord), vec2(0.001));
            delta /= 1.0 + length(delta / margin) + length(delta) * 3.0;
            uv = texCoord + delta;
            float sceneDepth = textureLod(DepthSampler, uv, 0.0).r;
            float surfaceDepth = textureLod(WaterDepthSampler, uv, 0.0).r;
            // A displaced sky ray may land on the hull of a nearby boat. Reject that
            // foreground sample when it has too little path above water for this bend.
            float valid = sceneDepth < surfaceDepth ? 1.0 : 0.0;
            if (sceneDepth > 0.0 && valid > 0.0) {
                float gap = length(position_at(uv, sceneDepth)) - length(position_at(uv, surfaceDepth));
                valid *= smoothstep(0.0, min(2.0, path * 0.5) + 0.01, gap);
            }
            // The game's sky is drowned in water fog, so draw what the bent ray would see in the air.
            float toLight = max(dot(bent, LightDirDensity.xyz), 0.0);
            float body = 4.0 * pow(toLight, 800.0);
            // The sun is square, as vanilla draws it: it turns around Z. 0.09 matches the size vanilla's looks from here.
            // The moon (the only bluish light) stays as it was.
            if (LightColorPhase.r >= LightColorPhase.b) {
                vec2 across = vec2(bent.z, dot(bent.xy, vec2(LightDirDensity.y, -LightDirDensity.x))) / max(toLight, 0.1);
                float edge = max(abs(across.x), abs(across.y));
                float soft = clamp(fwidth(edge), 0.001, 0.03);
                body = step(0.5, toLight) * (4.0 * (1.0 - smoothstep(0.09 - soft, 0.09 + soft, edge))
                    + 0.3 * exp(-18.0 * max(edge - 0.09, 0.0)));
            }
            vec3 sky = sky_color(bent) + LightColorPhase.rgb * step(0.0, LightDirDensity.y)
                * (body + 0.15 * pow(toLight, 24.0));
            if (Display.x > 0.5) sky = to_linear(sky);
            vec3 seen = sceneDepth > 0.0 ? textureLod(SceneSampler, uv, 0.0).rgb : sky;
            vec3 outside = mix(depth > 0.0 ? color : sky, seen, valid);
            float fresnel = 0.0204 + 0.9796 * pow(1.0 - sqrt(discriminant), 5.0);
            color = mix(reflected, outside, (1.0 - fresnel) * smoothstep(0.0, 0.05, discriminant));
        } else color = reflected;
    } else if (depth > 0.0 && Water.y > 1.5) {
        color *= 1.0 + water_caustics(pixel, position_at(texCoord, depth), Submerged.w);
    } else if (depth > 0.0 && down < 28.0) {
        // Project the same moving caustics used when looking through the water from above.
        vec2 at = p.xz + Water.zw + LightDirDensity.xz * down / max(sunUp, 0.3);
        float lit = ShadowParams.x > distance ? shadow_lit(p + vec3(0.0, 0.12, 0.0)) : 1.0;
        lit = min(lit, far_sun(p, ShadowParams.x));
        color *= 1.0 + caustics(at) * lit * sun * exp(-0.12 * down) * wave_calm(distance);
    } else if (depth <= 0.0) {
        // Nothing there but water. The game's fog colour here would leave a line where the surface ends.
        color = deep;
    }
    // Where the known world ends, the composite pass put the fog colour: bright blue under water.
    if (!surface && depth > 0.0 && FarMask.w > 0.0)
        color = mix(color, deep, texture(FarMaskSampler, (p.xz / 16.0 + FarMask.xy) / FarMask.z).r);
    // The game's own water fog is off (FogRendererMixin), so all of the fading is here. It has to be complete, or
    // the far walls and ground end in an edge against the open water.
    vec3 transmission = exp(-swallow * distance * 0.6) * (1.0 - smoothstep(16.0, 56.0, distance));
    return mix(deep, color, transmission);
}

// Adds the slope of the open sea, the surf and the rain's rings to the rippled normal. Sets sea_now.
vec3 surf_normal(vec3 normal, vec2 position, Shore shore, float distance) {
    const float e = 0.3;
    sea_now = sea_wave(position);
    SeaWaveNow wave = sea_now;
    // Only the raised surface is held down near the eye.
    if (SurfSea.w > 2.5) sea_near(position, shore, wave);
    Shore east = shore_at(position + vec2(e, 0.0)), south = shore_at(position + vec2(0.0, e));
    vec2 slope = shore.sea * wave.slope + wave.height * vec2(east.sea - shore.sea, south.sea - shore.sea) / e;
    if (min(shore.join, min(east.join, south.join)) < 0.999) {
        float here = surf_wave(position, shore).height;
        slope += vec2(surf_wave(position + vec2(e, 0.0), east).height - here,
            surf_wave(position + vec2(0.0, e), south).height - here) / e;
    }
    slope *= wave_calm(distance * 0.3);
    slope += surf_ripples(position + SurfEye.xy) * (1.0 - smoothstep(8.0, 28.0, distance));
    return normalize(normal + vec3(-slope.x, 0.0, -slope.y));
}

#include <candela:water_block.glsl>

void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    float waterDepth = texelFetch(WaterDepthSampler, pixel, 0).r;
    float depth = texelFetch(DepthSampler, pixel, 0).r;
    vec4 data = texelFetch(WaterSampler, pixel, 0);
    int bits = int(data.a * 255.0 + 0.5);
    if (Submerged.w > 0.0) {
        fragColor = vec4(underwater(pixel, depth, waterDepth, waterDepth > depth && bits >= 64),
            texelFetch(SceneSampler, pixel, 0).a);
        return;
    }
    bool farWater = false;
    if (waterDepth <= depth || bits < 64) {
        // far.fsh marks the top of distant water with this alpha. Shade it like open water, or the two do not meet.
        farWater = depth > 0.0 && far_top(pixel);
        if (!farWater) {
            if (Display.x < 0.5) discard;
            fragColor = texelFetch(SceneSampler, pixel, 0);
            return;
        }
        data.rgb = far_water_tint(pixel_position(pixel, depth));
        bits = 64 | 15;
        waterDepth = depth;
        depth = 0.0; // nothing is visible below it
    } else if (depth > 0.0 && far_top(pixel)) {
        depth = 0.0; // distant water under the outermost real water is not its bed: no foam or shallow tint from it
    }
    vec3 position = pixel_position(pixel, waterDepth);
    float distance = length(position);
    vec3 dir = position / distance;
    float daylight = float(bits & 15) / 15.0;

    // The surface itself is flat or slanted, never bumpy, so its direction follows from the depth around it.
    vec3 dx = dFdx(position);
    vec3 dy = dFdy(position);
    vec3 flatNormal = normalize(cross(dx, dy));
    flatNormal = dot(flatNormal, dir) > 0.0 ? -flatNormal : flatNormal;
    if (any(isnan(flatNormal)) || dot(flatNormal, -dir) < 0.001) {
        flatNormal = vec3(0.0, 1.0, 0.0);
    }
    if (farWater) flatNormal = vec3(0.0, 1.0, 0.0);
    // Medium and up: the blocky water. Low keeps what follows.
    if (Water.y > 1.5 && !farWater) {
        fragColor = block_water(pixel, position, flatNormal, farWater, waterDepth, depth, data);
        return;
    }
    float level = max(flatNormal.y, 0.0);
    vec2 world = position.xz + Water.zw;
    float height = position.y + HeightParams.x;

    float calm = wave_calm(distance);
    vec3 normal = water_normal(position, flatNormal, distance);

    // What lies below, shifted by the waves. Shift less in shallow water, and never pick something in front of the surface.
    float straight = depth > 0.0 ? length(pixel_position(pixel, depth)) - distance : 200.0;
    vec2 size = vec2(textureSize(DepthSampler, 0));
    vec2 shift = (normal.xz - flatNormal.xz) * clamp(straight * 0.25, 0.0, 1.0) * 0.2 / (1.0 + distance * 0.08);
    ivec2 bent = clamp(ivec2(gl_FragCoord.xy + shift * size.y), ivec2(0), ivec2(size) - 1);
    float bentDepth = texelFetch(DepthSampler, bent, 0).r;
    if (bentDepth >= texelFetch(WaterDepthSampler, bent, 0).r) {
        bent = pixel;
        bentDepth = depth;
    }
    if (bentDepth > 0.0 && far_top(bent)) bentDepth = 0.0;
    vec3 bed = pixel_position(bent, max(bentDepth, 1e-6));
    float thickness = bentDepth > 0.0 ? max(length(bed) - distance, 0.0) : 200.0;
    vec3 below = texelFetch(SceneSampler, bent, 0).rgb;

    float sunHere = ShadowParams.x > 0.0 && distance < ShadowParams.x ? shadow_lit(position + vec3(0.0, 0.1, 0.0)) : 1.0;
    sunHere = min(sunHere, far_sun(position, ShadowParams.x));
    float sunUp = clamp(LightDirDensity.y * 3.0, 0.0, 1.0) * daylight;
    if (bentDepth > 0.0 && thickness < 24.0) {
        float lit = ShadowParams.x > 0.0 && length(bed) < ShadowParams.x ? shadow_lit(bed + vec3(0.0, 0.1, 0.0)) : sunHere;
        lit = min(lit, far_sun(bed, ShadowParams.x));
        float down = max(height - bed.y - HeightParams.x, 0.0);
        // Follow the sun's ray from the bed up to the surface.
        vec2 at = bed.xz + Water.zw + LightDirDensity.xz / max(LightDirDensity.y, 0.3) * down;
        float focus = caustics(at) * smoothstep(0.05, 0.8, down) * exp(-0.12 * down);
        below *= 1.0 + focus * lit * sunUp * LightColorPhase.rgb * calm;
    }

    // Water swallows red first and blue last. The biome's tint decides how strongly.
    vec3 tint = clamp(data.rgb / max(max(data.r, max(data.g, data.b)), 0.01), 0.04, 0.97);
    vec3 swallow = absorption(tint);
    vec3 through = exp(-swallow * thickness);
    vec3 light = AmbientColor.rgb * 0.55 * daylight + LightColorPhase.rgb * sunUp * 0.35 * sunHere;
    vec3 deep = mix(tint, tint * tint, 0.4) * (0.02 + 0.42 * light);
    if (Display.x > 0.5) deep = to_linear(deep);
    // Distant water has no bed. In the outermost real chunks, fade the near water's bed out so there is no step.
    if (!farWater && FarMask.w > 0.0) {
        float real = texture(FarMaskSampler, (position.xz / 16.0 + FarMask.xy) / FarMask.z).g;
        through *= smoothstep(0.52, 0.78, real);
    }
    vec3 color = below * through + deep * (1.0 - through);

    vec3 mirror = water_mirror(dir, normal, level);
    float fresnel = 0.02 + 0.98 * pow(1.0 - clamp(dot(-dir, normal), 0.0, 1.0), 5.0);
    vec3 reflected = sky_color(mirror) * max(daylight, 0.02);
    if (Display.x > 0.5) reflected = to_linear(reflected);
    reflected = water_reflection(position, flatNormal, mirror, distance, reflected, farWater, texCoord);
    color = mix(color, reflected, min(fresnel, 0.92) * mix(0.35, 1.0, level));

    // Sun on the waves.
    vec3 middle = normalize(LightDirDensity.xyz - dir);
    float roughness = 0.0025 + 0.02 * (1.0 - calm);
    float nh = max(dot(normal, middle), 0.0);
    float spread = nh * nh * (roughness - 1.0) + 1.0;
    float glitter = min(roughness / (3.14159 * spread * spread), 60.0) * (0.02 + 0.98 * pow(1.0 - max(dot(-dir, middle), 0.0), 5.0));
    if (Display.x > 0.5) color += glitter * to_linear(LightColorPhase.rgb) * sunHere * daylight;
    else color += (1.0 - min(color, 1.0)) * (1.0 - exp(-glitter * 0.9 * LightColorPhase.rgb * sunHere * daylight));

    // Foam along the shore and in falling water.
    float shallow = depth > 0.0 ? position.y - pixel_position(pixel, depth).y : 100.0;
    float foam = level * smoothstep(0.4, 0.0, shallow + 0.25 * noise(world * 2.5 + Water.x * 0.35)) * 0.45;
    if ((bits & 32) != 0 && level < 0.9) {
        float along = dot(world, vec2(-flatNormal.z, flatNormal.x));
        foam = max(foam, smoothstep(0.45, 0.95, noise(vec2(along * 5.0, height * 1.3 + Water.x * 5.0))) * 0.55 * (1.0 - level));
    }
    foam = max(foam, level * wave_caps(position, normal) * 0.7);
    vec3 white = vec3(0.85) * (light + 0.05) * 1.3;
    color = mix(color, Display.x > 0.5 ? to_linear(white) : white, foam * calm);

    float hazeDistance = distance;
    vec3 hazeDir = dir;
    if (farWater && FarMask.w > 0.0) {
        // Fade out where the known world ends, as the composite pass does for distant land.
        float faded = max(texture(FarMaskSampler, (position.xz / 16.0 + FarMask.xy) / FarMask.z).r, drop_gone(length(position.xz)));
        faded = 1.0 - (1.0 - faded) * (1.0 - drop_veil(position));
        color = mix(color, Display.x > 0.5 ? to_linear(haze_color(dir)) : haze_color(dir), faded);
        hazeDistance = mix(distance, 1024.0, faded);
        float drop = horizon_drop(length(position.xz), Horizon) / distance;
        hazeDir.y -= faded * drop;
    }
    color = atmosphere(color, hazeDir, distance, hazeDistance, sunHere);
    // Thin water fades out instead of ending in a hard line.
    color = mix(texelFetch(SceneSampler, pixel, 0).rgb, color, smoothstep(0.0, 0.06, straight));
    fragColor = vec4(color, farWater ? 1.0 : texelFetch(SceneSampler, pixel, 0).a);
}
