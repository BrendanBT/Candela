#version 330
#extension GL_ARB_texture_gather : enable
#extension GL_ARB_separate_shader_objects : require

#include <candela:lighting.glsl>
#ifndef CANDELA_RAYS
    // Fixed values let the compiler drop everything that has to do with rays.
    #define RayLevels vec4(0.0)
    #define RayMore vec4(0.0, 0.0, 1.0, 0.0)
#endif
#include <candela:shadow_lookup.glsl>
#include <candela:light_volume.glsl>
#include <candela:material.glsl>
#include <candela:surface.glsl>
#include <candela:air.glsl>
#include <candela:tone.glsl>
#include <candela:haze.glsl>
#include <candela:drop_haze.glsl>
#include <candela:sky_vis.glsl>
#include <candela:far_field.glsl>
#include <candela:weather.glsl>
#include <candela:bounce.glsl>

uniform sampler2D BounceSampler;
uniform sampler2D LampSampler;
uniform sampler2D EntitySampler;
uniform sampler2D RayLightSampler;
uniform sampler2D RayShadowSampler;
uniform sampler2D RayMirrorSampler;
uniform sampler2D RayTintSampler;

uniform sampler2D SceneSampler;
uniform sampler2D SurfaceSampler;
uniform sampler2D AlbedoSampler;
uniform sampler2D FarMaskSampler;
// Depth of the clouds alone, 1x1 when there is none.
uniform sampler2D CloudDepthSampler;
// The game's lightmap: texel 0 is what it gives a surface with no light at all.
uniform sampler2D LightmapSampler;

layout(location = 0) in vec2 texCoord;

layout(location = 0) out vec4 fragColor;

const float SKY_DISTANCE = 1024.0;
const float CAVE_LEVEL = 55.0;
// The light volume always covers at least 24 blocks around the camera.

float dither() {
    return fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
}

// Box filter with smooth edges. The width can be any number, so shadows get softer without steps or noise.
// Detail.x 1: 3x3, 2: 5x5, 3: sharp where things touch and softer with distance, like shadows of the real sun.
float soft_shadow(sampler2D map, vec3 s, float bias, float depthPerBlock, float texelSize) {
    vec2 size = vec2(textureSize(map, 0));
    vec2 texel = s.xy * size - 0.5;
    vec2 f = fract(texel);
    ivec2 base = ivec2(floor(texel));
    ivec2 last = ivec2(size) - 1;
    float radius = Detail.x < 1.5 ? 1.0 : 2.0;
    int reach = int(radius);
    if (Detail.x > 2.5) {
        reach = 3;
        float gap = 0.0;
        float blockers = 0.0;
        for (int y = -3; y <= 4; y += 1) {
            for (int x = -3 + (y & 1); x <= 4; x += 2) {
                float above = texelFetch(map, clamp(base + ivec2(x, y), ivec2(0), last), 0).r - s.z - bias;
                gap += max(above, 0.0);
                blockers += above > 0.0 ? 1.0 : 0.0;
            }
        }
        if (blockers == 0.0) {
            return 1.0;
        }
        radius = clamp(0.4 + 0.035 * gap / blockers / depthPerBlock / texelSize, 0.6, 3.0);
    }
    float lit = 0.0;
    float weights = 0.0;
    // One gather covers four neighbouring depth comparisons. Keep the same
    // fractional edge weights as the scalar filter to avoid snapping while walking.
    #ifdef GL_ARB_texture_gather
    for (int y = -reach; y <= reach; y += 2) {
        vec2 wy = clamp(radius + 1.0 - abs(vec2(y, y + 1) - f.y), 0.0, 1.0);
        for (int x = -reach; x <= reach; x += 2) {
            vec2 wx = clamp(radius + 1.0 - abs(vec2(x, x + 1) - f.x), 0.0, 1.0);
            vec4 w = wx.xyyx * wy.yyxx;
            vec4 depths = textureGather(map, (vec2(base + ivec2(x, y)) + 1.0) / size);
            lit += dot(w, step(depths, vec4(s.z + bias)));
            weights += dot(w, vec4(1.0));
        }
    }
    #else
    for (int y = -reach; y <= reach + 1; y++) {
        float wy = clamp(radius + 1.0 - abs(float(y) - f.y), 0.0, 1.0);
        for (int x = -reach; x <= reach + 1; x++) {
            float w = wy * clamp(radius + 1.0 - abs(float(x) - f.x), 0.0, 1.0);
            lit += texelFetch(map, clamp(base + ivec2(x, y), ivec2(0), last), 0).r <= s.z + bias ? w : 0.0;
            weights += w;
        }
    }
    #endif
    return lit / weights;
}

float entity_shadow(vec3 position) {
    if (EntityParams.x <= 0.0) {
        return 1.0;
    }
    vec3 s = (EntityMatrix * vec4(position, 1.0)).xyz;
    if (any(lessThan(s.xy, vec2(0.01))) || any(greaterThan(s.xy, vec2(0.99)))) {
        return 1.0;
    }
    return soft_shadow(EntitySampler, s, 0.03 * EntityParams.z, EntityParams.z, EntityParams.y);
}

float sun_shadow(vec3 position) {
    return soft_shadow(ShadowSampler, (ShadowMatrix * vec4(position, 1.0)).xyz, 0.03 * ShadowParams.z, ShadowParams.z, ShadowParams.y);
}

// What rays found for this pixel. Traced at half size, the nearest traced pixels on the same surface are mixed.
struct Traced {
    float known;        // 0 beyond the reach of rays
    vec3 light;
    float open;
    float sun;
    vec4 mirror;
    vec3 tint;          // colour of the surfaces around, around zero
};

Traced traced_at(float distance) {
    Traced found = Traced(0.0, vec3(0.0), 1.0, 1.0, vec4(0.0), vec3(0.0));
    if (RayMore.w <= 0.0) {
        return found;
    }
    found.known = 1.0 - smoothstep(0.7, 0.92, distance / RayMore.w);
    if (found.known <= 0.0) {
        return found;
    }
    int scale = int(RayMore.z);
    vec2 at = (gl_FragCoord.xy - 0.5 - float(scale / 2)) / float(scale);
    ivec2 base = ivec2(floor(at));
    vec2 f = at - vec2(base);
    ivec2 last = textureSize(RayLightSampler, 0) - 1;
    vec4 light = vec4(0.0);
    float sun = 0.0;
    float weights = 0.0;
    for (int i = 0; i < (scale == 1 ? 1 : 4); i++) {
        ivec2 corner = ivec2(i & 1, i >> 1);
        ivec2 p = clamp(base + corner, ivec2(0), last);
        vec4 shadow = texelFetch(RayShadowSampler, p, 0);
        vec2 w = mix(1.0 - f, f, vec2(corner));
        float weight = scale == 1 ? 1.0 : (w.x * w.y + 0.01) * (1e-4 + exp(-abs(shadow.z - distance) / (0.02 + 0.01 * distance)));
        light += texelFetch(RayLightSampler, p, 0) * weight;
        found.mirror += texelFetch(RayMirrorSampler, p, 0) * weight;
        found.tint += texelFetch(RayTintSampler, p, 0).rgb * weight;
        sun += shadow.x * weight;
        weights += weight;
    }
    found.light = light.rgb / weights;
    found.open = light.a / weights;
    found.sun = sun / weights;
    found.tint /= weights;
    found.mirror /= weights;
    found.mirror.rgb /= max(found.mirror.a, 0.01);
    return found;
}

// Hue-preserving exponential tone map into display sRGB.
vec3 tonemap_srgb(vec3 c) {
    c = max(c, vec3(0.0));
    float peak = max(max(c.r, max(c.g, c.b)), 1e-4);
    return to_srgb(c * (1.0 - exp(-peak)) / peak);
}

// Highlight of a light on a rough surface (GGX).
vec3 highlight(vec3 normal, vec3 toEye, vec3 toLight, float roughness, vec3 f0) {
    vec3 middle = normalize(toEye + toLight);
    float nl = max(dot(normal, toLight), 0.0);
    float nv = max(dot(normal, toEye), 0.001);
    float nh = max(dot(normal, middle), 0.0);
    float a2 = roughness * roughness;
    float d = nh * nh * (a2 - 1.0) + 1.0;
    float spread = a2 / (3.14159265 * d * d);
    float k = roughness * 0.5;
    float hidden = 0.25 / ((nl * (1.0 - k) + k) * (nv * (1.0 - k) + k));
    vec3 fresnel = f0 + (1.0 - f0) * pow(1.0 - max(dot(toEye, middle), 0.0), 5.0);
    return min(spread * hidden * nl, 8.0) * fresnel;
}

// Coloured bounce light of the ray traced option: the colour of what is around tints the light a surface already has,
// which stays equally bright.
// What is colourful itself keeps its own colour; else walls of different colours muddy each other.
vec3 bounce_tinted(vec3 color, vec3 own, vec3 tint) {
    const float STRENGTH = 1.1;
    float peak = max(own.r, max(own.g, own.b));
    tint *= 1.0 - 0.8 * smoothstep(0.35, 0.75, (peak - min(own.r, min(own.g, own.b))) / max(peak, 1e-3));
    const vec3 luma = vec3(0.2126, 0.7152, 0.0722);
    vec3 tinted = color * max(1.0 + STRENGTH * tint, vec3(0.25));
    return min(tinted * (dot(color, luma) / max(dot(tinted, luma), 1e-5)), vec3(1.0));
}

// The scene already includes Minecraft's lightmap, with the player's brightness
// setting and block-light falloff. Keep its luminance while adding coloured light.
vec3 match_block_light(vec3 lit, vec3 base, float share) {
    const vec3 luma = vec3(0.2126, 0.7152, 0.0722);
    float target = dot(base, luma);
    float actual = dot(lit, luma);
    // Keep small variations from local shadows and bounce while avoiding a
    // second full light contribution, even when many lamps overlap.
    // In bright pools the lightmap already contains the entire diffuse term.
    float allowance = 0.025 * (1.0 - smoothstep(0.08, 0.32, target));
    float bounded = clamp(actual, target - allowance, target + allowance);
    vec3 corrected = actual > 1e-4 ? lit * (bounded / actual) : base;
    return mix(lit, corrected, share);
}

vec3 light_surface(vec3 color, vec3 position, float distance, float depth, float occlusion, vec3 nearbyBounce, vec3 rasterDirect) {
    float reliefShadow = 0.0;
    Material material = Material(false, false, vec3(0.0), 0.0, 0.0, color, 1.0, 0.0);
    #ifdef CANDELA_PBR
    if (MaterialParams.x >= 0.0) {
        ivec2 p = ivec2(gl_FragCoord.xy);
        Material found = material_unpack(texelFetch(SurfaceSampler, p, 0), texelFetch(AlbedoSampler, p, 0));
        if (found.present) {
            material = found;
            if (EntityParams.w > 0.0) {
                // Preserve the game's lightmap, tints and vertex shade while moving the base colour.
                vec4 original = texelFetch(BounceSampler, p, 0);
                if (original.a > 0.0) {
                    vec3 shade = clamp(color / max(original.rgb, vec3(0.045)), 0.0, 1.5);
                    color = clamp(color + (material.albedo - original.rgb) * shade, 0.0, 1.0);
                    reliefShadow = max(0.0, (original.a * 255.0 - 1.0) / 254.0);
                }
            }
        }
    }
    #endif

    // Plants and entities are not axis aligned; shading them by facing looks noisy.
    vec3 normal;
    vec3 flatNormal;
    float aligned;
    if (material.present) {
        normal = material.normal;
        flatNormal = material.slanted ? normal : nearest_axis(normal);
        aligned = material.slanted ? 0.0 : 1.0;
    } else {
        float solid;
        normal = flatNormal = surface_normal(ivec2(gl_FragCoord.xy), position, depth, solid);
        // Walls of far away land are only a pixel or two wide, too small to tell their direction.
        aligned = smoothstep(0.93, 0.98, max(abs(normal.x), max(abs(normal.y), abs(normal.z)))) * (1.0 - smoothstep(300.0, 700.0, distance)) * solid;
        far_terrain_surface(position, solid, flatNormal, aligned, occlusion);
        normal = flatNormal;
    }
    float facing = dot(flatNormal, LightDirDensity.xyz);

    vec3 vanilla = color;
    Traced traced = traced_at(distance);
    float sunlit = 0.0;
    float inRange = 1.0 - smoothstep(0.8, 1.0, distance / max(ShadowParams.x, 0.001));
    // Only the daylight part of a surface's light can be shadowed, so torches stay bright in the shade.
    float strength = ShadowParams.w * material.daylight;
    if (ShadowParams.x <= 0.0) strength *= traced.known;
    // Caves have no sun to lose.
    float skyVisible = sky_visibility(position + flatNormal);
    strength *= skyVisible;
    // Clouds: how much of the sun's own light this surface has, and what the sky passes on to it.
    float cloudCover = CloudShadeLight.x * material.daylight * skyVisible;
    float cloudSun = 1.0;
    float cloudSky = 1.0;
    if (cloudCover > 0.0) {
        cloudSun = clamp((cloud_share(position) - 0.4) / 0.58, 0.0, 1.0);
        cloudSky = mix(0.5, 0.62, smoothstep(0.45, 0.95, cloud_around(position)));
    }
    vec3 clearMul = vec3(1.0);
    if (strength > 0.0) {
        // Step off the surface so it does not shadow itself. Plants and animals step towards the sun instead, far enough
        // not to be covered by their own thin parts.
        vec3 away = mix(LightDirDensity.xyz * 0.35 + vec3(0.0, 0.1, 0.0), flatNormal * ShadowParams.y * 1.5, aligned);
        // Beyond the shadow map nothing casts shadows, but sides facing away from the sun stay dark. Otherwise a ring of
        // changing brightness would follow the camera.
        float lit = 1.0;
        if (RayLevels.x > 0.0) {
            lit = traced.sun;
        } else if (inRange > 0.0) {
            lit = mix(1.0, sun_shadow(position + away), inRange);
        }
        lit = min(lit, far_sun_land(position, RayLevels.x > 0.0 ? RayMore.w : ShadowParams.x));
        // Everything that moves is missing from the rays' world.
        lit = min(lit, entity_shadow(position + away)) * (1.0 - reliefShadow);
        float direct = mix(1.0, smoothstep(0.0, 0.2, facing), aligned);
        sunlit = lit * direct * strength;
        // Sides facing away from the sun are already darkened by the game, so go easier on them.
        float shade = 1.0 - mix(0.6, lit, direct);
        clearMul = 1.0 - strength * shade * vec3(1.0, 0.94, 0.82);
        if (material.present) {
            // Bumps lean towards or away from the sun.
            float lean = clamp(dot(normal, LightDirDensity.xyz) / max(facing, 0.25), 0.0, 1.6);
            color *= mix(1.0, lean, sunlit * aligned);
        }
    }
    if (cloudCover > 0.0) {
        color *= mix(clearMul, mix(vec3(cloudSky), clearMul, cloudSun), cloudCover);
        sunlit *= mix(1.0, cloudSun, cloudCover);
    } else {
        color *= clearMul;
    }
    if (material.present) {
        // In the shade, bumps are lit by the sky above.
        color *= 1.0 + aligned * (0.35 * (normal.y - flatNormal.y) + 0.35 * (dot(normal, flatNormal) - 1.0));
    }

    // Corners get less light from the sky and from other surfaces, but just as much direct sun. Plants are too thin for this.
    occlusion = mix(1.0, occlusion, AirParams.y * mix(0.3, 1.0, aligned) * (1.0 - 0.6 * min(sunlit * 1.6, 1.0)));
    if (RayLevels.y > 0.0) {
        float open = mix(1.0, traced.open, 0.85 * mix(0.4, 1.0, aligned) * (1.0 - 0.6 * min(sunlit * 1.6, 1.0)));
        occlusion = mix(occlusion, open, traced.known);
    }
    bool lamps = TorchCounts.y > 0.0 || RayLevels.w > 0.0;
    float blockShare = lamps ? 1.0 - (material.present ? material.daylight : MaterialParams.w) : 0.0;
    // The game's lightmap has no contribution from moving emitters.
    if (HeldLight.w > 0.0 && RayLevels.w > 0.0)
        blockShare *= smoothstep(0.0, HeldLight.w, length(position - Hand.xyz));
    color *= occlusion;

    float byRays = RayLevels.z > 0.0 || RayLevels.w > 0.0 ? traced.known : 0.0;
    if (VolumeCamera.w > 0.0 || byRays > 0.0 || TorchCounts.x > 0.0) {
        vec3 volumeGi = VolumeCamera.w <= 0.0 ? vec3(0.0) : MaterialParams.x >= 0.0 ? bounce_light(position, normal, material.daylight) : nearbyBounce;
        vec3 rayGi = RayLevels.z > 0.0 ? traced.light * traced.known : vec3(0.0);
        // Compress indirect energy after temporal integration. Keep dark occluded corners dark.
        if (RayMore.y <= 0.0) rayGi *= 1.35 / (0.85 + dot(rayGi, vec3(0.2126, 0.7152, 0.0722)));
        float inSun = min(sunlit * 1.6, 0.92);
        float ground = max(flatNormal.y, 0.0) * aligned;
        vec3 volTint = volumeGi - min(volumeGi.r, min(volumeGi.g, volumeGi.b));
        vec3 rayTint = rayGi - min(rayGi.r, min(rayGi.g, rayGi.b));
        vec3 light = (volumeGi * (1.0 - inSun) * mix(1.0, 0.45, ground) + volTint * inSun * mix(0.8, 0.15, ground)) * occlusion;
        light += rayGi * (1.0 - inSun) * mix(1.0, 0.55, ground) + rayTint * inSun * mix(0.85, 0.20, ground);
        if (RayLevels.z <= 0.0 && RayLevels.w > 0.0) {
            light += traced.light * traced.known * (1.0 - 0.6 * inSun);
        }
        light += rasterDirect;
        // Adding on top of what is not yet white keeps already bright surfaces from washing out.
        float peak = max(color.r, max(color.g, color.b));
        vec3 diffuse = material.present ? material.albedo : color / (peak + 0.35);
        vec3 added = diffuse * light * (RayLevels.z > 0.0 ? 1.15 : 0.9);
        vec3 lit = color + (1.0 - color) * (1.0 - exp(-added));
        // Transfer bounce chromaticity on bright surfaces where (1 - color) has little additive headroom, preserving Rec.709 luminance.
        vec3 chroma = added - min(added.r, min(added.g, added.b));
        float bleed = peak * (1.0 - exp(-max(chroma.r, max(chroma.g, chroma.b)) * 1.1));
        if (bleed > 1e-4) {
            const vec3 rec709 = vec3(0.2126, 0.7152, 0.0722);
            float litLuma = dot(lit, rec709);
            vec3 shifted = lit * (1.0 + chroma * 1.25);
            float shiftedLuma = dot(shifted, rec709);
            if (shiftedLuma > 1e-4) {
                lit = mix(lit, min(shifted * (litLuma / shiftedLuma), vec3(1.0)), min(bleed * 0.75, 0.75));
            }
        }
        color = match_block_light(lit, color, blockShare);
        // In direct sun only the share of light that is not the sun's takes the tint.
        if (RayLevels.z > 0.0 && RayMore.y <= 0.0)
            color = bounce_tinted(color, material.present ? material.albedo : color, traced.tint * (traced.known * AirParams.z * (1.0 - 0.7 * inSun)));
    }
    if (TorchCounts.x > 0.0) {
        ivec3 cell = ivec3(floor(position + VolumeCamera.xyz - flatNormal * 0.03));
        if (volume_inside(cell)) {
            vec4 block = texelFetch(BlockSampler, volume_texel(cell), 0);
            if (block.a > 0.25 && block.a < 0.75) {
                vec3 glow = max(material.present ? material.albedo : color, vec3(0.25)) * block.rgb * 0.55;
                color += (1.0 - color) * (1.0 - exp(-glow));
            }
        }
    }

    float gloss = specular_weight(material);
    if (gloss > 0.0) {
        float roughness = max((1.0 - material.smoothness) * (1.0 - material.smoothness), 0.02);
        // LabPBR: 230 and up are metals, which tint their reflections and have almost no colour of their own.
        bool metal = is_metal(material);
        vec3 f0 = metal ? material.albedo : vec3(material.reflectance);
        vec3 toEye = -position / distance;
        vec3 mirror = reflect(-toEye, normal);
        vec3 fresnel = f0 + (max(vec3(1.0 - roughness), f0) - f0) * pow(1.0 - max(dot(normal, toEye), 0.0), 5.0);

        #ifdef CANDELA_SKY
        vec3 sky = pow(sky_radiance(mirror), vec3(1.0 / 2.2));
        #else
        vec3 sky = mix(haze_color(mirror), SkyColor.rgb, smoothstep(0.0, 0.5, mirror.y));
        #endif
        vec3 around = sky * mix(0.35, 1.0, smoothstep(-0.3, 0.1, mirror.y)) * material.daylight;
        if (VolumeCamera.w > 0.0) {
            // Light along the mirror direction. Points inside a block fall back to the one before, so
            // reflections fade out near corners instead of being cut off.
            vec3 first = bounce_light(position, normal, material.daylight);
            vec3 second = bounce_light(position + mirror, vec3(0.0), material.daylight);
            second = second == vec3(0.0) ? first : second;
            vec3 third = bounce_light(position + mirror * 2.0, vec3(0.0), material.daylight);
            third = third == vec3(0.0) ? second : third;
            around += (first + second + third) * 0.25;
        }
        around = mix(around, traced.mirror.rgb, RayMore.x > 0.0 ? traced.mirror.a * traced.known : 0.0);
        if (RayMore.x <= 0.0) {
            vec4 farMirror = far_reflection(position, mirror, 48.0, false);
            around = mix(around, farMirror.rgb, farMirror.a);
        }
        if (metal) {
            color *= mix(1.0, 0.5, gloss);
        }
        vec3 reflected = around * fresnel * (1.0 - 0.75 * roughness)
            + highlight(normal, toEye, LightDirDensity.xyz, roughness, f0) * LightColorPhase.rgb * sunlit * 1.5;
        if (Display.x > 0.5) color = to_srgb(to_linear(color) + to_linear(reflected) * gloss);
        else color += (1.0 - color) * (1.0 - exp(-reflected * gloss));
    }
    if (RayMore.y > 0.0 && material.present && traced.known > 0.0) {
        // Path tracing: linear HDR transport with proper sRGB encoding via compress() so shadows never crush.
        vec3 albedoLin = to_linear(material.albedo);
        vec3 sunColorLin = to_linear(LightColorPhase.rgb);
        float sunDot = material.slanted ? 0.85 : max(dot(normal, LightDirDensity.xyz), 0.0);
        vec3 sun = sunColorLin * sunDot * traced.sun * entity_shadow(position + flatNormal * 0.05) * cloud_shade(position) * 2.85 * (1.0 - reliefShadow);
        float dayLum = dot(to_linear(AmbientColor.rgb), vec3(0.2126, 0.7152, 0.0722));
        float exposure = mix(1.30, 0.86, clamp(dayLum * 4.0, 0.0, 1.0)) * mix(1.05, 1.0, MaterialParams.w);
        vec3 diffuseLight = traced.light * (material.slanted ? 1.4 : 1.0) + sun + 0.008;
        vec3 all = albedoLin * diffuseLight;
        if (gloss > 0.0) {
            float roughness = max((1.0 - material.smoothness) * (1.0 - material.smoothness), 0.02);
            bool metal = is_metal(material);
            vec3 f0 = metal ? albedoLin : vec3(material.reflectance);
            vec3 toEye = -position / distance;
            vec3 fresnel = f0 + (max(vec3(1.0 - roughness), f0) - f0) * pow(1.0 - max(dot(normal, toEye), 0.0), 5.0);
            if (metal) {
                all *= mix(1.0, 0.2, gloss);
            }
            all += gloss * (traced.mirror.rgb * traced.mirror.a * fresnel * (1.0 - 0.75 * roughness)
                + highlight(normal, toEye, LightDirDensity.xyz, roughness, f0) * sunColorLin * traced.sun * cloud_shade(position) * 2.85);
        }
        vec3 seen = Display.x > 0.5 ? to_srgb(all * exposure) : tonemap_srgb(all * exposure);
        // Never darker than the game's own unlit surface.
        vec3 floorLight = min(material.albedo * texelFetch(LightmapSampler, ivec2(0), 0).rgb, vanilla);
        color = mix(color, max(seen, floorLight), traced.known);
    }
    // Raster fallback only where a primary ray did not already sample the hand.
    float fallback = RayLevels.w > 0.0 ? 1.0 - traced.known : 1.0;
    vec3 toHand = Hand.xyz - position;
    float d2 = dot(toHand, toHand);
    if (fallback > 0.0 && d2 < HeldLight.w * HeldLight.w) {
        float fade = 1.0 - d2 / (HeldLight.w * HeldLight.w);
        float facing = max(dot(normal, toHand) * inversesqrt(d2 + 0.001), 0.0);
        float power = Display.z * fallback * fade * fade * (0.35 + 0.65 * facing) / (1.1 + 0.105 * d2);
        vec3 tint = material.present ? material.albedo : color / (max(color.r, max(color.g, color.b)) + 0.025);
        color += max(1.0 - color, 0.0) * (1.0 - exp(-tint * HeldLight.rgb * power));
    }
    if (material.glow > 0.0 && lamps) {
        color = mix(color, Display.x > 0.5 ? material.albedo * 1.43 : RayMore.y > 0.0 ? tonemap_srgb(to_linear(material.albedo) * 2.2) : 1.0 - exp(-material.albedo * 1.6), material.glow);
    }
    #ifdef CANDELA_SKY
    // Under the path tracer the sky's light arrives by its rays.
    if (RayMore.y <= 0.0) color *= sky_tint(normal, material.daylight);
    #endif
    return color;
}

// Picks the half resolution neighbours that lie on the same surface as this pixel.
vec4 air_at(float depth, out vec3 bounce, out vec3 direct) {
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    ivec2 last = textureSize(AirSampler, 0) - 1;
    float distance = depth > 0.0 ? length(pixel_position(pixel, depth)) : 100000.0;
    vec2 f = vec2(pixel & 1) * 0.5;
    vec4 sum = vec4(0.0);
    bounce = vec3(0.0);
    direct = vec3(0.0);
    float weights = 0.0;
    for (int i = 0; i < 4; i++) {
        ivec2 corner = ivec2(i & 1, i >> 1);
        ivec2 p = min((pixel >> 1) + corner, last);
        ivec2 full = full_pixel(p);
        float otherDepth = texelFetch(DepthSampler, full, 0).r;
        float other = otherDepth > 0.0 ? length(pixel_position(full, otherDepth)) : 100000.0;
        vec2 w = mix(1.0 - f, f, vec2(corner));
        float weight = w.x * w.y * (same_surface(distance, other) + 1e-3);
        if (TorchCounts.x > 0.0 && depth > 0.0) direct += texelFetch(LampSampler, p, 0).rgb * weight;
        if (AirParams.w > 0.0 || AirParams.y > 0.0) sum += texelFetch(AirSampler, p, 0) * weight;
        if (MaterialParams.x < 0.0 && VolumeCamera.w > 0.0) bounce += texelFetch(BounceSampler, p, 0).rgb * weight;
        weights += weight;
    }
    bounce /= weights;
    direct /= max(weights, 0.05);
    return sum / weights;
}

void main() {
    vec4 scene = texelFetch(SceneSampler, ivec2(gl_FragCoord.xy), 0);
    float depth = texelFetch(DepthSampler, ivec2(gl_FragCoord.xy), 0).r;
    // Clouds light themselves. Where one is in front, treat the pixel as sky: no AO, shadows or bounce on it.
    bool cloud = false;
    if (textureSize(CloudDepthSampler, 0).x > 1) {
        float cloudDepth = texelFetch(CloudDepthSampler, ivec2(gl_FragCoord.xy), 0).r;
        cloud = cloudDepth > 0.0 && depth <= cloudDepth * 1.001;
        if (cloud) depth = 0.0;
    }
    vec3 dir = normalize(position_at(texCoord, 0.5));
    vec3 color = scene.rgb;
    skyRay = depth <= 0.0;
    vec3 horizon = haze_color(dir);
    vec3 bounce = vec3(0.0);
    vec3 direct = vec3(0.0);
    vec4 air = vec4(1.0, 0.0, 0.0, 0.0);
    if (TorchCounts.x > 0.0 || AirParams.w > 0.0 || AirParams.y > 0.0 || (VolumeCamera.w > 0.0 && MaterialParams.x < 0.0)) {
        air = air_at(depth, bounce, direct);
        if (AirParams.y <= 0.0) air.r = 1.0;
    }
    float distance = SKY_DISTANCE;
    float hazeDistance = SKY_DISTANCE;
    float sunk = 0.0;
    if (depth > 0.0) {
        vec3 position = position_at(texCoord, depth);
        distance = length(position);
        float ground = length(position.xz);
        sunk = horizon_drop(ground, Horizon) / distance;
        // The game already fades far terrain into the horizon. Treat it as sky by the same
        // amount, or the two get different haze and the hidden terrain edge shows up again.
        float cylindrical = max(length(position.xz), abs(position.y));
        float veil = 0.0;
        float faded = clamp((cylindrical - VanillaFog.x) / max(VanillaFog.y - VanillaFog.x, 0.001), 0.0, 1.0);
        if (FarMask.w > 0.0) {
            // With distant land on, the game fades nothing. Fade where the known world ends instead.
            faded = texture(FarMaskSampler, (position.xz / 16.0 + FarMask.xy) / FarMask.z).r;
            // Land and trees go sooner than the sea: on a shore as pale as the sky they would stand alone as dots.
            faded = max(faded, drop_gone(length(position.xz)));
            veil = drop_veil(position);
            color = mix(color, horizon, faded);
        }
        float lost = 1.0 - (1.0 - faded) * (1.0 - veil);
        hazeDistance = mix(min(distance, SKY_DISTANCE), SKY_DISTANCE, lost);
        // Dissolved land takes the haze of the sky behind it.
        sunk *= 1.0 - lost;
        // Terrain that has faded into the horizon must stay invisible.
        color = mix(light_surface(color, position, distance, depth, air.r, bounce, direct), color, faded);
        #ifdef CANDELA_SKY
        // The game faded this land to its own fog colour; it has to end in the colour of the new sky.
        if (FarMask.w <= 0.0) color = mix(color, horizon, faded);
        #endif
        color = mix(color, horizon, veil);
    } else if (!cloud && FarMask.w > 0.0 && HeightParams.w > 0.0 && dir.y < 0.0 && HeightParams.x > CAVE_LEVEL) {
        // The game does not draw the bottom of deep caves far away and relies on its fog to hide that. Without the fog the
        // sky would show through the ground.
        float down = (HeightParams.x - CAVE_LEVEL) / -dir.y;
        ivec2 chunk = ivec2(floor(dir.xz * down / 16.0 + FarMask.xy)) & (int(FarMask.z) - 1);
        float real = texelFetch(FarMaskSampler, chunk, 0).g;
        if (down < SKY_DISTANCE && (real > 0.95 || abs(real - 0.5) < 0.05)) {
            color = AmbientColor.rgb * 0.08;
            distance = down;
            hazeDistance = down;
        }
    }

    if (cloud && Horizon.y > 0.0) {
        // Far clouds below eye level stand in the same haze.
        // A cloud keeps the haze of its true height, so the curve takes none of its colour.
        vec3 position = position_at(texCoord, texelFetch(CloudDepthSampler, ivec2(gl_FragCoord.xy), 0).r);
        sunk = horizon_drop(length(position.xz), vec4(Horizon.xyz, 0.0)) / length(position);
        if (dir.y < 0.0) color = mix(color, horizon, drop_veil(position) * smoothstep(0.0, 0.03, -dir.y));
    }
    // Land the curve has lowered takes the haze of its true height.
    vec3 hazeDir = vec3(dir.x, dir.y + sunk, dir.z);
    // Sky pixels keep the open sky's haze, wherever they are seen from.
    airOpen = depth > 0.0 ? open_air(dir, hazeDistance) : 1.0;
    if (Display.x > 0.5) color = to_linear(color);
    color = AirParams.w > 3.5 ? through_grid(color, hazeDir, hazeDistance, air.gba)
        : through_air(color, hazeDir, distance, hazeDistance, air.g);
    // Rays through breaks in the clouds, far off (the fog grid has them in its own light).
    if (AirParams.w < 3.5 && air.a > 0.0) color += max(1.0 - color, 0.0) * LightColorPhase.rgb * air.a * 0.6;
    if (Weather.z > 0.0 && LocalGrid.w > 0.5) {
        float tau = air.b;
        if (AirParams.w > 3.5) {
            float span = min(hazeDistance, Weather.z >= 3.0 ? 54.0 : 20.0);
            // Quadratic sample spacing preserves the local layer around the camera.
            tau = (mist_density(dir * (span * 0.125)) + 3.0 * mist_density(dir * (span * 0.625))) * span * 0.25;
        }
        tau *= airOpen;
        vec3 mist = horizon * mix(1.0, 0.76, Weather.y);
        color = mix(color, Display.x > 0.5 ? to_linear(mist) : mist, 1.0 - exp(-tau));
    }
    // From height the horizon lies well below eye level, but the game's sky loses the sun just under it. The disc goes on
    // from there, the same square, until the land at the bent line takes it.
    if (depth <= 0.0 && !cloud && SkyHaze.w >= 0.0 && dir.y < 0.06) {
        vec3 sun = vec3(-sin(SkyHaze.w), cos(SkyHaze.w), 0.0);
        float along = dot(dir, sun);
        if (along > 0.9) {
            float out_ = max(abs(dir.z), abs(dot(dir, vec3(-sun.y, sun.x, 0.0)))) / along;
            vec3 disc = mix(vec3(1.0, 0.99, 0.94), vec3(1.0, 0.94, 0.55), smoothstep(0.056, 0.068, out_));
            if (Display.x > 0.5) disc = to_linear(disc);
            float shown = (1.0 - smoothstep(0.076, 0.080, out_)) * (1.0 - smoothstep(0.0, 0.06, dir.y)) * (1.0 - Weather.y);
            color = mix(color, max(color, disc), shown);
        }
    }
    // The target is 8-bit: dither when not feeding an upscaler/Ray Reconstruction so temporal denoisers stay clean.
    float ditherNoise = Display.x < 0.5 && TorchCounts.w < 0.5 ? (dither() - 0.5) / 255.0 : 0.0;
    fragColor = vec4(color + ditherNoise, scene.a);
}
