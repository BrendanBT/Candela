#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:fog.glsl>
#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>

layout(std140) uniform CloudLayer {
    vec4 CloudColor;   // only the alpha is used; the colours are made here
    vec4 CloudOffset;  // xyz: the mesh relative to the camera. w: times the game's cloud range.
    vec4 CloudLean;    // xy: blocks downwind per block of height
    vec4 CloudDeck;    // x: blocks above the low deck. y: horizontal reach, 0 for the low deck. zw: the mesh's world place, wrapped.
    vec4 CloudSun;     // xyz: towards the sun, y below zero after sunset. w: moon fullness.
    vec4 CloudWeather; // x: rain. y: thunder. z: edge glow. w: own shadow.
    vec4 CloudSky;     // rgb: the game's sky colour
    vec4 CloudHorizon; // curved horizon, see horizon.glsl
};

#include <candela:horizon.glsl>

layout(location = 0) in vec3 Position;
// r: face (low 3 bits), opacity (3), cover above (2). g: height in the cloud. b: thickness, density.
// a: how steeply cloud rises towards east and towards west.
layout(location = 1) in vec4 Color;

layout(location = 0) out float vertexDistance;
layout(location = 1) out vec4 vertexColor;

// The direct sun by its height as seen from the cloud: violet, orange, gold, warm cream.
vec3 sunlight(float lift) {
    vec3 c = mix(vec3(0.60, 0.22, 0.42), vec3(1.15, 0.50, 0.18), smoothstep(-0.07, 0.04, lift));
    c = mix(c, vec3(1.15, 0.80, 0.40), smoothstep(0.04, 0.20, lift));
    return mix(c, vec3(1.0, 0.89, 0.67), smoothstep(0.20, 0.50, lift));
}

void main() {
    ivec4 data = ivec4(Color * 255.0 + 0.5);
#ifdef CLOUD_BLOCKS
    // SpanBlocks' vertices: a packed cell, a step, and when the face is seen. CloudLean: x world height of the deck,
    // z eye in cloud, w how far through the keyframe.
    int across = int(Position.x), when = int(Position.z);
    vec3 local = vec3(float(across % 1024) * 12.0, Position.y * 4.0 - 64.0 - CloudLean.x, float(across / 1024) * 12.0);
    vec3 pos = local + CloudOffset.xyz;
    float t = CloudLean.w;
    float from = float(when & 255) / 255.0;
    int until = when >> 8 & 255;
    float to = until == 255 ? 2.0 : float(until) / 255.0;
    float seen = 1.0;
    if ((when & 65536) != 0) seen = clamp((t - from) / 0.3, 0.0, 1.0);
    if ((when & 131072) != 0) seen *= clamp((to - t) / 0.3, 0.0, 1.0);
    bool hidden = t < from || t >= to;
#else
    vec3 local = Position;
    vec3 pos = Position + CloudOffset.xyz;
    pos.xz += CloudLean.xy * clamp(local.y, -16.0, 96.0);
#endif
    // Curved horizon: the same drop as the land.
    gl_Position = ProjMat * ModelViewMat * vec4(pos.x, pos.y - horizon_drop(length(pos.xz), CloudHorizon), pos.z, 1.0);
    // Height must not fog the upper decks away.
    vertexDistance = (CloudDeck.x > 0.0 ? length(pos.xz) : fog_spherical_distance(pos)) / CloudOffset.w;

    int face = data.r & 7;
    float height = Color.g;
    float thick = float(data.b >> 4) / 15.0;
    float wet = float(data.b & 15) / 15.0;
    int opacity = data.r >> 3 & 7;
    float above = float(data.r >> 6) / 3.0;
    bool upper = CloudDeck.x > 0.0;
    vec3 normal = face == 0 ? vec3(0.0, -1.0, 0.0) : face == 2 ? vec3(0.0, 0.0, -1.0) : face == 3 ? vec3(0.0, 0.0, 1.0)
        : face == 4 ? vec3(-1.0, 0.0, 0.0) : face == 5 ? vec3(1.0, 0.0, 0.0) : vec3(0.0, 1.0, 0.0);
    bool side = face > 1 && face < 6;
    float up = face == 0 ? 0.0 : side ? smoothstep(0.0, 0.9, height) : 1.0;

    vec3 view = normalize(pos);
    vec3 sun = CloudSun.xyz;
    // High cloud sees the sun longer: bases go dark first, tops are lit last.
    float lift = sun.y + clamp(local.y, 0.0, 80.0) * 0.0025 + CloudDeck.x * 0.0006;
    float day = smoothstep(-0.18, 0.25, lift);
    float low = 1.0 - smoothstep(0.08, 0.45, abs(sun.y));
    float dusk = low * smoothstep(-0.28, -0.04, lift);
    // 1 on the sun's side of the sky, 0 opposite.
    float toward = smoothstep(-0.8, 0.8, normalize(view.xz + vec2(1e-5)).x * (sun.x >= 0.0 ? 1.0 : -1.0));

    // Sky light: blue-grey by day, warm towards a low sun and violet away from it, deep blue at night.
    vec3 ambient = mix(vec3(0.050, 0.065, 0.120), mix(vec3(0.54, 0.62, 0.78), vec3(0.43, 0.49, 0.62), up), day);
    vec3 evening = mix(vec3(0.32, 0.29, 0.56), vec3(0.62, 0.36, 0.30), toward) * (0.75 + 0.35 * up);
    ambient = mix(ambient, evening * (0.35 + 0.65 * day), dusk * 0.9);
    ambient = mix(ambient, CloudSky.rgb, 0.12 * day);
    // Less sky reaches deep inside and under thick or moist cloud.
    ambient *= 1.0 - (1.0 - up) * thick * 0.55 - wet * (0.16 - 0.10 * up);

    // A high sun: sunlit faces clean warm white, shade soft blue-grey, all brighter than the sky.
    float noon = smoothstep(0.22, 0.55, sun.y) * (1.0 - CloudWeather.x);

    // How far above the cloud in the way the light stands.
    vec3 toLight = sun.y > -0.14 ? normalize(vec3(sun.x, max(sun.y, 0.02), 0.0)) : -sun;
    float blocker = float(toLight.x >= 0.0 ? data.a >> 4 : data.a & 15) / 15.0 * 1.5708;
    float elevation = asin(clamp(toLight.y, 0.0, 1.0));
    float lit = mix(1.0, smoothstep(blocker - 0.22, blocker + 0.08, elevation), CloudWeather.w);
    float facing = face == 6 ? 0.8 : max((dot(normal, toLight) + 0.3) / 1.3, 0.0);
    // The feet of side faces stay near the underside's colour, so steps in a closed layer show no bright lines at noon.
    if (side) facing *= mix(0.3 + 0.7 * low, 1.0, up);
    // A little light comes down through thin cloud.
    if (face == 0) facing += 0.22 * (1.0 - thick);

    vec3 direct = sunlight(lift) * smoothstep(-0.16, -0.02, lift);
    direct = mix(direct, direct * vec3(0.90, 0.70, 1.15) + vec3(0.10, 0.02, 0.10) * smoothstep(-0.12, 0.0, lift), dusk * (1.0 - toward));
    // By day each face lies between a grey-blue shade and warm white. Sides edge on to the sun count as lit, those turned away do not.
    float key = facing;
    if (side) key = max(key, 0.6 * up * smoothstep(-0.35, -0.02, dot(normal, toLight)));
    if (face == 6) key = CloudDeck.x > 150.0 ? 0.7 : 0.15;
    // Thin cloud is lit through: its underside is nearly as bright as its top, thick bases stay grey.
    if (face == 0) key = max(key, 0.75 * (1.0 - thick) * (1.0 - wet));
    key = smoothstep(0.0, 0.75, key * lit) * (1.0 - 0.45 * above);
    vec3 shade = mix(vec3(0.63, 0.69, 0.83), vec3(0.62, 0.69, 0.84), up) * (1.0 - 0.24 * thick - 0.08 * wet - 0.08 * above);
    vec3 moon = vec3(0.16, 0.21, 0.33) * CloudSun.w * smoothstep(0.0, 0.2, -sun.y);
    float moonFacing = max((dot(normal, -sun) + 0.3) / 1.3, 0.0);

    direct = mix(direct, vec3(1.0, 0.93, 0.80), noon * 0.8);
    direct *= 1.0 - 0.45 * above;
    ambient *= 1.0 - 0.14 * above;

    vec3 color = ambient + direct * facing * lit * 0.64 + moon * (0.25 + 0.75 * moonFacing) * (1.0 - 0.5 * thick);

    color = mix(color, mix(shade, vec3(1.0, 0.965, 0.90), key), noon);
    // Cloud seen with the sun behind the viewer is brighter than cloud on the sun's side of the sky.
    // On the sun's side it falls into blue-grey, which gives the sky depth.
    float sunward = dot(normalize(view.xz + vec2(1e-5)), sun.xz);
    color *= 1.0 - noon * (sunward > 0.0 ? sunward * vec3(0.32, 0.27, 0.17) : sunward * vec3(0.09));

    // Under a high sun all but the thick cloud is flooded with light.
    color *= 1.0 + 0.11 * noon * smoothstep(0.75, 0.95, sun.y) * (1.0 - 0.7 * thick);

    // The sun or moon behind: bright rims and a glow through thin parts.
    float thin = (1.0 - 0.85 * thick) * (1.0 - 0.6 * wet);
    // Round the sun itself, however high it stands, so cloud brightens as it drifts near.
    float behindSun = pow(max(dot(view, normalize(vec3(sun.x, max(sun.y, 0.0), 0.0))), 0.0), 6.0);
    float behindMoon = pow(max(dot(view, -sun), 0.0), 10.0);
    color += (direct * behindSun + moon * behindMoon * 1.5) * thin * thin * (0.35 + 0.65 * lit) * 0.75 * CloudWeather.z;

    // Rain turns everything to one slate, sides like the base so that steps draw no bright lines.
    float bright = 0.12 + 0.88 * day;
    float topLight = face == 1 ? 1.0 : 0.0;
    vec3 slate = vec3(0.40, 0.45, 0.56) * (1.0 - 0.16 * thick - 0.20 * wet) * (0.82 + 0.36 * topLight) * bright;
    color = mix(color, slate + direct * topLight * lit * 0.06, CloudWeather.x * (upper ? 0.75 : 0.97));
    // A storm is dark slate with only a hint of green or violet, changing over hundreds of blocks.
    float hue = sin(pos.x * 0.0045 + 1.3) * sin(pos.z * 0.0037);
    vec3 storm = vec3(0.205, 0.228, 0.285) + hue * vec3(-0.008, 0.012, -0.006);
    storm *= (1.0 + 0.9 * topLight) * (1.04 - 0.10 * thick) * bright;
    color = mix(color, storm, CloudWeather.y * (upper ? 0.6 : 0.96));

    // Moist groups lean blue, dry ones cream; each cell differs a little.
    color *= mix(vec3(1.015, 1.0, 0.975), vec3(0.94, 0.975, 1.035), wet);
    
    // Groups hundreds of blocks across differ a little in warmth and brightness, and the middle deck is cooler.
    vec2 place = (local.xz + CloudDeck.zw) * (6.2831853 / 4096.0);
    float warm = sin(place.x * 7.0 + 1.0) * sin(place.y * 5.0 + 2.0);
    float pale = sin(place.x * 11.0 + place.y * 9.0);
    color *= 1.0 + noon * (warm * vec3(0.035, 0.005, -0.035) + pale * 0.035);
    if (CloudDeck.x > 0.0 && CloudDeck.x < 150.0) color *= mix(vec3(1.0), vec3(0.965, 0.985, 1.015), noon);

    // Roll off the top instead of clipping to flat white, keeping the hue.
    float peak = max(color.r, max(color.g, color.b));
    float knee = 0.8 + 0.16 * noon;
    if (peak > knee) {
        color *= (knee + (0.995 - knee) * (1.0 - exp(-(peak - knee) / 0.3))) / peak;
    }
    const float ALPHA[8] = float[8](0.22, 0.46, 0.60, 0.55, 0.7, 0.85, 1.0, 1.0);
    float alpha = CloudColor.a * ALPHA[opacity];
    // The upper decks fade out towards their own edge.
    if (CloudDeck.y > 0.0) alpha *= 1.0 - smoothstep(0.65, 1.0, length(pos.xz) / CloudDeck.y);
#ifdef CLOUD_BLOCKS
    alpha *= seen * (1.0 - smoothstep(0.15, 0.75, CloudLean.z));
    if (hidden) gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
#endif
    vertexColor = vec4(color, alpha);
}
