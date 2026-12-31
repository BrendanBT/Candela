#ifndef CANDELA_LOCAL_WIND_GLSL
#define CANDELA_LOCAL_WIND_GLSL
// The local wind around the camera. Pipelines that include this add LocalWindGpu to their layout and bind it.
// The sums match dev.candela.weather.local.WindQuery: change both together.
layout(std140) uniform LocalWind {
    vec4 LocalWindGlobal; // velocity x and z in blocks per second, gustiness, on
    vec4 LocalWindCentre; // camera x and z, modulo 1024
    vec4 LocalWindDrift;  // gust travel x and z, modulo 1024
};

// 64 by 64 cells of 2 blocks, wrapped by world cell. Page 0: velocity, solid top, leaf top. Page 1: gust, open water.
uniform sampler2D LocalWindMap;

struct LocalWindSample {
    vec2 velocity; // blocks per second, gust of the moment included
    float gust;
    vec2 mean;     // the velocity without the gust of the moment
    float fetch;   // open water: 0 on a pond, 1 on the sea
};

vec4 local_wind_cell(ivec2 cell, float height) {
    ivec2 at = cell & 63;
    vec4 wind = texelFetch(LocalWindMap, at, 0);
    vec2 more = texelFetch(LocalWindMap, at + ivec2(0, 64), 0).xy;
    float open_air = 1.0 - smoothstep(1.2, 2.8, wind.z - height);
    if (wind.w > wind.z + 0.5) open_air *= 1.0 - 0.5 * smoothstep(0.5, 2.0, wind.w - height);
    return vec4(wind.xy * open_air, more);
}

// place: x and z are world blocks modulo 1024 (or any multiple of 128 away from that), y is the world height.
LocalWindSample local_wind(vec3 place) {
    if (LocalWindGlobal.w < 0.5) return LocalWindSample(vec2(0.0), 0.0, vec2(0.0), 1.0);
    vec2 q = place.xz * 0.5 - 0.5;
    ivec2 cell = ivec2(floor(q));
    vec2 f = q - floor(q);
    vec4 value = mix(
        mix(local_wind_cell(cell, place.y), local_wind_cell(cell + ivec2(1, 0), place.y), f.x),
        mix(local_wind_cell(cell + ivec2(0, 1), place.y), local_wind_cell(cell + ivec2(1), place.y), f.x), f.y);
    vec2 away = abs(mod(place.xz - LocalWindCentre.xy + 512.0, 1024.0) - 512.0);
    float far = smoothstep(44.0, 60.0, max(away.x, away.y));
    value = mix(value, vec4(LocalWindGlobal.xy, LocalWindGlobal.z, 1.0), far);
    vec2 p = (place.xz - LocalWindDrift.xy) * (6.28318530718 / 1024.0);
    float wave = (sin(dot(p, vec2(37.0, 23.0))) + sin(dot(p, vec2(-19.0, 53.0))) + sin(dot(p, vec2(61.0, -41.0)))) / 3.0;
    return LocalWindSample(value.xy * max(0.3, 1.0 + value.z * wave), value.z, value.xy, value.w);
}
#endif
