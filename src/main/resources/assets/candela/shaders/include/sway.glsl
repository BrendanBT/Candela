// Plant and leaf sway. ShaderPatch adds the include before main and the call before the projection, after all the
// declarations of the terrain shader, so this may use them.
// An offset depends only on the world position, the class and the weight, never on the block or the quad, so
// neighbouring leaf blocks and the halves of tall plants stay joined.
layout(std140) uniform Sway {
    vec4 SwayTime;           // time, previous time (seconds, wraps hourly), on, debug
    vec4 SwayWind;           // direction x and z, strength, gust
    vec4 SwayLastWind;       // the same a frame ago
    vec4 SwayDrift;          // wind travel modulo 1024 blocks: now, a frame ago
    ivec4 SwayCameraCell;    // camera block
    vec4 SwayCameraFraction; // camera position within it
    vec4 SwayWater;          // push on water plants, east and south
};

uniform sampler2D SwayAtlas;

#include <candela:local_wind.glsl>

// Whole cycles per 1024 blocks, and per hour, so that neither wrap shows.
const float SWAY_WAVE = 6.28318530718 / 1024.0;
const float SWAY_BEAT = 6.28318530718 / 3600.0;

// Class (0 is still) and weight of a vertex whose sprite holds uv.
vec2 candela_sway_lookup(vec2 uv, bool top) {
    ivec2 size = textureSize(SwayAtlas, 0);
    vec4 cell = texelFetch(SwayAtlas, clamp(ivec2(uv * vec2(size)), ivec2(0), size - 1), 0);
    return vec2(floor(cell.r * 255.0 + 0.5), top ? cell.b : cell.g);
}

// Class, weight and sky light of this vertex.
vec3 candela_sway_vertex() {
    // Halfway to the opposite corner of the quad is its centre.
    int corner = gl_VertexIndex & 3;
    int other = gl_VertexIndex - corner + ((corner + 2) & 3);
    VertexData own = decodeVertex(TerrainVertexBuffer, BufferStartOffsets, gl_VertexIndex);
    vec2 opposite = decodeVertex(TerrainVertexBuffer, BufferStartOffsets, other).UV0;
    return vec3(candela_sway_lookup((own.UV0 + opposite) * 0.5, own.UV0.y < opposite.y), own.UV2.y);
}

// Offset in blocks at one moment. world is the position modulo 1024 blocks; call it for this frame or the last.
vec3 candela_sway_at(vec3 world, int type, float weight, float time, vec4 wind, vec2 drift) {
    // Gusts are a fixed pattern carried along by the wind, 14 to 24 blocks across.
    vec2 p = (world.xz - drift) * SWAY_WAVE;
    float wave = (sin(dot(p, vec2(37.0, 23.0))) + sin(dot(p, vec2(-19.0, 53.0))) + sin(dot(p, vec2(61.0, -41.0)))) / 3.0;
    vec3 q = world * SWAY_WAVE;
    float swing = sin(time * (SWAY_BEAT * 1224.0) + dot(q.xz, vec2(83.0, 61.0)));

    // Leaves, plant, crop, hanging, vine, water: blocks of lean at weight 1 in a normal breeze.
    const float REACH[6] = float[6](0.045, 0.09, 0.07, 0.11, 0.04, 0.45);
    float reach = REACH[clamp(type, 1, 6) - 1];
    // The caller has already worked out what water plants feel.
    float strength = wind.z;
    // Stems bend: less than in proportion lower down.
    float bend = type == 2 || type == 3 ? weight * weight : weight;
    // A steady breeze hardly changes its lean, so stems also rock, and water plants go to and fro with the surge.
    // Leaves only flutter: a leaf block must not open gaps.
    float rock = type == 6 ? 0.9 : type == 1 ? 0.2 : 0.45;
    float lean = 0.6 + wind.w * wave + rock * swing;
    vec3 offset = vec3(wind.x, 0.0, wind.y) * (lean * reach * strength * bend);
    if (type == 1) {
        offset += 0.01 * strength * (1.0 + wind.w) * vec3(
            sin(time * (SWAY_BEAT * 3301.0) + dot(q, vec3(331.0, 173.0, 257.0))),
            sin(time * (SWAY_BEAT * 2903.0) + dot(q, vec3(-197.0, 283.0, 149.0))),
            sin(time * (SWAY_BEAT * 3671.0) + dot(q, vec3(229.0, -311.0, 191.0))));
    }
    return offset;
}

// How far a plant bends in a wind, 1 at 4.5 blocks a second: stiffer the further it is bent. SwayUniforms has the same.
float sway_bend(float speed) {
    float u = speed / 4.5;
    return 1.5 * u / (0.5 + u);
}

// The wind of this place in the form candela_sway_at takes. Water plants are moved by the water, not the air: more on
// open water, never calmed by the water above them.
// The debug marks show the air at the plant instead, see dev.candela.debug.WindMarks.
vec4 candela_sway_wind(vec4 wind, int type, LocalWindSample local) {
    if (type == 6) return vec4(SwayWater.xy, mix(0.7, 1.5, local.fetch), wind.w);
    if (LocalWindGlobal.w < 0.5) return wind;
    float speed = length(local.mean);
    float global = length(LocalWindGlobal.xy);
    // Eddies keep plants stirring in the lee of a wall, hill or wood. Only still air, as under a roof, leaves them be.
    float stirred = smoothstep(0.005, 0.04, speed / max(global, 0.5));
    vec2 dir = speed > 0.01 ? local.mean / speed : wind.xy;
    return vec4(dir, wind.z * sway_bend(speed) / max(sway_bend(global), 0.001), max(wind.w, local.gust) * stirred);
}

// Offset of a camera relative position.
vec3 candela_sway(vec3 position) {
    if (SwayTime.z <= 0.0) return vec3(0.0);
    vec3 vertex = candela_sway_vertex();
    if (vertex.x < 0.5) return vec3(0.0);
    int type = int(vertex.x);
    if (SwayTime.w > 0.0) return vec3((0.1 + 0.04 * vertex.x) * (0.5 + vertex.y), 0.0, 0.0);
    // No wind underground: still below sky light 1, full from 4 up, so outdoor neighbours agree.
    float open_sky = type == 6 ? 1.0 : clamp((vertex.z * 255.0 / 16.0 - 1.0) / 3.0, 0.0, 1.0);
    float near = 1.0 - smoothstep(48.0, 64.0, length(position));
    if (open_sky * near <= 0.0) return vec3(0.0);
    vec3 world = vec3(SwayCameraCell.xyz & 1023) + SwayCameraFraction.xyz + position;
    LocalWindSample local = local_wind(vec3(world.x, float(SwayCameraCell.y) + SwayCameraFraction.y + position.y, world.z));
    return candela_sway_at(world, type, vertex.y, SwayTime.x, candela_sway_wind(SwayWind, type, local),
        LocalWindGlobal.w < 0.5 ? SwayDrift.xy : LocalWindDrift.xy) * (open_sky * near);
}
