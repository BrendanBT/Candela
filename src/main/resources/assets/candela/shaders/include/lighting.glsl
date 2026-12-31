#ifndef CANDELA_LIGHTING_GLSL
#define CANDELA_LIGHTING_GLSL
layout(std140) uniform Lighting {
    mat4 ViewRotation;
    mat4 ShadowMatrix;      // camera-relative position to shadow uv and depth
    mat4 ClipToWorld;       // clip space to camera-relative position
    vec4 LightDirDensity;   // xyz: towards sun or moon, w: haze density at base height
    vec4 LightColorPhase;   // rgb: light colour, w: forward scattering strength
    vec4 AmbientColor;
    vec4 HeightParams;      // x: camera y, y: haze base height, z: haze falloff height, w: 1 under an open sky dimension
    vec4 VanillaFog;        // x: start, y: end of the game's render distance fade, zw: sub-pixel jitter in pixels
    vec4 ShadowParams;      // x: range (0 = no terrain map), y: texel size in blocks, z: depth per block, w: strength
    vec4 VolumeCamera;      // xyz: camera inside the light volume, w: 1 when GI is on
    vec4 VolumeOrigin;      // xyz: volume origin wrapped to the texture, w: blocks along each side
    vec4 HeldLight;         // rgb: colour, w: reach in blocks
    vec4 MaterialParams;    // x: material mip levels, -1 = no material capture, yz: screen size, w: 0 underground, 1 under the sky
    vec4 SkyColor;
    vec4 AirParams;         // x: haze strength, y: AO, z: bounce colour, w: volumetric tier (0..4)
    vec4 Sunrise;           // rgb: colour the haze takes on towards the sun, w: how much, negative if the sun is in the west
    mat4 EntityMatrix;      // camera-relative position to entity shadow uv and depth
    vec4 EntityParams;      // x: range, 0 = none, y: texel size in blocks, z: depth per block, w: parallax quality
    vec4 Detail;            // x: shadow filter (1 to 3), y: AO samples, z: AO radius in blocks, w: PT_LIGHTS level (0 to 3)
    mat4 WorldToClip;       // the way back: camera-relative position to clip space
    vec4 Water;             // x: seconds, y: quality, 0 = off, zw: camera x and z, wrapped
    vec4 RayLevels;         // quality of ray traced x: shadows, y: AO, z: bounce light, w: lamps. 0 = off
    vec4 RayMore;           // x: reflections, y: path tracing, z: full size pixels per traced pixel, w: reach in blocks
    vec4 FarMask;           // xy: camera in mask pixels, z: mask size, w: 1 while distant land is drawn
    vec4 TorchCounts;       // x: emitter count (0..16), y: raster TORCH_LIGHTS level (0..3), z: LabPBR enabled, w: 1 while upscaler is active
    vec4 TorchPos[16];      // xyz: camera-relative flame position, w: reach in blocks
    vec4 TorchColor[16];    // rgb: emitter colour, w: emitter size (>0.8 = full block)
    vec4 Display;           // HDR, exposure, hand power, hand light changed
    vec4 Hand;              // camera-relative light and radius
    vec4 Shafts;            // quality, intensity, distance, hardware visibility
    vec4 Submerged;         // biome water tint and eye depth, zero in air
    vec4 Particles;         // quality, light response, spark sources, sparks per source
    vec4 Population;        // counts of dust, precipitation, embers, ambient bubbles
    vec4 BubbleSources[8];   // relative xz, direction, active
    vec4 Weather;           // rain, thunder, weather quality, game seconds
    vec4 LocalGrid;         // camera within patch, sea level, valid
    vec4 RegionGrid;        // xy: camera within 128-block weather patch, z: ground mist by the clock
    vec4 Climate[320];      // surface height, precipitation type, water, storm coverage
    vec4 FarField;          // xy: camera in field texels, z: field size, w: 1 while FarField is ready
    vec4 WaveWind;          // xy: where the wind blows, z: sea state 0 to 2, w: gustiness
    vec4 WaveState;         // xy: gust travel wrapped to 512, z: wave clock in seconds, w: 1 when WaveShelter is filled
    ivec4 WaveShelter[128]; // 32x32 cells of 4 blocks, 16 bits each: top of the column + 2048, open water around
    vec4 Adapt;             // x: how much the eyes lift dark colours, 1 = not at all, y: up to about which brightness
    vec4 SkyHaze;           // rgb: AmbientColor for sky pixels; under the ground the sky keeps the surface colour. w: the sun's angle
                            // while the curved horizon lies well below eye level, else -1
    vec4 Sight;             // x, y: distances blindness or darkness fade to black between (y 0 = neither), z: the pulse of darkness, below 0 when path traced, w: brightness
    vec4 Horizon;           // curved horizon, see horizon.glsl
};

// Set by a pass for the pixels where the sky is seen.
bool skyRay = false;

// 0 near the ground, 1 high above the sea.
float height_share() {
    return smoothstep(40.0, 220.0, HeightParams.x - HeightParams.y);
}

#ifdef CANDELA_SKY
#include <candela:sky_light.glsl>
#endif

// The game tints all its fog by whether the player looks at the sunrise. Doing it per direction instead keeps the colour of
// everything the same while turning.
vec3 haze_color(vec3 dir) {
    #ifdef CANDELA_SKY
    // The sky behind, so full haze can never show a seam; below level, the horizon.
    return pow(sky_radiance(vec3(dir.x, max(dir.y, 0.0), dir.z)), vec3(1.0 / 2.2));
    #endif
    // Smooth around the whole compass, so the sky never splits into two halves.
    float toSun = smoothstep(-0.4, 1.0, dir.x * sign(Sunrise.w));
    // The game's sunset lies at eye level: seen from height, the sky well below it keeps the plain colour.
    toSun *= 1.0 - height_share() * smoothstep(0.08, 0.2, -dir.y);
    return mix(skyRay ? SkyHaze.rgb : AmbientColor.rgb, Sunrise.rgb, toSun * abs(Sunrise.w));
}

#include <candela:horizon.glsl>

// Where a flat place is drawn, and the way back.
vec3 horizon_bend(vec3 p) {
    return vec3(p.x, p.y - horizon_drop(length(p.xz), Horizon), p.z);
}

// Reversed depth: 1 is the near plane, 0 is the sky.
vec3 position_at(vec2 uv, float depth) {
    #ifndef RENDERPEARL_DEPTH_IS_ZERO_TO_ONE
    depth = depth * 2.0 - 1.0;
    #endif
    vec4 world = ClipToWorld * vec4(uv * 2.0 - 1.0, depth, 1.0);
    vec3 p = world.xyz / world.w;
    // Back to the flat world, where light, haze and water are worked out.
    p.y += horizon_drop(length(p.xz), Horizon);
    return p;
}
#endif
