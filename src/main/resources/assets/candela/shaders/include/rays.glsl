// Sends rays into the world. Positions are relative to the camera.
layout(set = 0, binding = 2) uniform accelerationStructureEXT World;

struct Column {
    uvec2 corners;
    uvec2 looks;
    uint solid;             // quads before the see-through ones
    uint unused1;
    uint unused2;
    uint unused3;
};
layout(std430, set = 0, binding = 3) readonly buffer Columns {
    Column columns[];
};
struct Lamp {
    vec4 place;             // xyz: inside the grid, w: size
    vec4 light;             // rgb: colour, w: reach
};
layout(std430, set = 0, binding = 4) readonly buffer Lamps {
    Lamp lamps[];
};
layout(std430, set = 0, binding = 5) readonly buffer Cells {
    uint cells[];           // for each cell: how many lamps, then up to 31 of them
};

layout(buffer_reference, std430, buffer_reference_align = 8) readonly buffer Corners {
    uvec2 at[];
};
layout(buffer_reference, std430, buffer_reference_align = 16) readonly buffer Looks {
    uvec4 at[];
};

uniform sampler2D AtlasSampler;

const float PI = 3.14159265;
const int CELL_LAMPS = 31;

uint seed;

float random() {
    seed = seed * 747796405u + 2891336453u;
    uint word = ((seed >> ((seed >> 28u) + 4u)) ^ seed) * 277803737u;
    return float((word >> 22u) ^ word) * (1.0 / 4294967296.0);
}

uint scramble(uint n) {
    n = (n ^ 61u) ^ (n >> 16u);
    n *= 9u;
    n ^= n >> 4u;
    n *= 0x27d4eb2du;
    return n ^ (n >> 15u);
}

void random_start(ivec2 pixel) {
    seed = scramble(uint(pixel.x) * 1973u + uint(pixel.y) * 9277u + uint(CameraStep.w) * 26699u + 1u);
}

// Every pixel starts somewhere else and then covers its possibilities evenly from frame to frame. There is no pattern between
// pixels that smoothing could turn into stripes.
vec2 even_noise(ivec2 pixel, int channel) {
    uint a = scramble(uint(pixel.x) * 1973u + uint(pixel.y) * 9277u * 7u + uint(channel) * 26699u + 1u);
    uint b = scramble(a + 0x9e3779b9u);
    return fract(vec2(a >> 8u, b >> 8u) / 16777216.0 + mod(CameraStep.w, 1024.0) * vec2(0.7548776662, 0.5698402910));
}

mat3 around(vec3 n) {
    vec3 side = abs(n.y) < 0.9 ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0);
    vec3 x = normalize(cross(side, n));
    return mat3(x, cross(n, x), n);
}

vec3 cosine_direction(vec3 n, vec2 u) {
    float r = sqrt(u.x);
    float a = 2.0 * PI * u.y;
    return normalize(around(n) * vec3(r * cos(a), r * sin(a), sqrt(max(1.0 - u.x, 0.0))));
}

vec3 cone_direction(vec3 axis, float size, vec2 u) {
    float r = sqrt(u.x) * size;
    float a = 2.0 * PI * u.y;
    return normalize(axis + around(axis) * vec3(r * cos(a), r * sin(a), 0.0));
}

struct Hit {
    float t;                // negative: nothing
    vec3 normal;
    vec3 albedo;
    float glow;             // light level, 0 to 1
};

uvec4 look_at(int column, int part, int primitive, out int quad) {
    quad = primitive >> 1;
    if (part == 1 || columns[column].solid == 0u) {
        quad += int(columns[column].solid);
    }
    return Looks(columns[column].looks).at[quad];
}

vec2 look_uv(uvec4 look, int primitive, vec2 bary) {
    vec2 uv0 = unpackUnorm2x16(look.x);
    vec2 along = unpackUnorm2x16(look.y) - uv0;
    vec2 up = unpackUnorm2x16(look.z) - uv0;
    // The two triangles of a quad are corners 0 1 2 and 2 3 0.
    vec2 st = (primitive & 1) == 0 ? vec2(bary.x + bary.y, bary.y) : vec2(1.0 - bary.x - bary.y, 1.0 - bary.y);
    return uv0 + along * st.x + up * st.y;
}

bool is_there(int column, int part, int primitive, vec2 bary) {
    int quad;
    uvec4 look = look_at(column, part, primitive, quad);
    return textureLod(AtlasSampler, look_uv(look, primitive, bary), 0.0).a > 0.5;
}

// Distance to something in the way, or -1. Not always the nearest.
float blocked(vec3 from, vec3 dir, float far) {
    rayQueryEXT ray;
    rayQueryInitializeEXT(ray, World, gl_RayFlagsTerminateOnFirstHitEXT, 0xFF, from, 0.0, dir, far);
    while (rayQueryProceedEXT(ray)) {
        if (is_there(rayQueryGetIntersectionInstanceCustomIndexEXT(ray, false), rayQueryGetIntersectionGeometryIndexEXT(ray, false),
                rayQueryGetIntersectionPrimitiveIndexEXT(ray, false), rayQueryGetIntersectionBarycentricsEXT(ray, false))) {
            rayQueryConfirmIntersectionEXT(ray);
        }
    }
    return rayQueryGetIntersectionTypeEXT(ray, true) == gl_RayQueryCommittedIntersectionNoneEXT ? -1.0 : rayQueryGetIntersectionTEXT(ray, true);
}

// Shadow ray toward a lamp: ignores emissive geometry right at the destination so candles/torches do not self-occlude.
float lamp_blocked(vec3 from, vec3 dir, float far) {
    rayQueryEXT ray;
    rayQueryInitializeEXT(ray, World, gl_RayFlagsTerminateOnFirstHitEXT, 0xFF, from, 0.0, dir, far);
    while (rayQueryProceedEXT(ray)) {
        int column = rayQueryGetIntersectionInstanceCustomIndexEXT(ray, false);
        int part = rayQueryGetIntersectionGeometryIndexEXT(ray, false);
        int primitive = rayQueryGetIntersectionPrimitiveIndexEXT(ray, false);
        int quad;
        uvec4 look = look_at(column, part, primitive, quad);
        if (((look.w >> 24) & 15u) > 0u && rayQueryGetIntersectionTEXT(ray, false) > far - 0.85) {
            continue;
        }
        if (textureLod(AtlasSampler, look_uv(look, primitive, rayQueryGetIntersectionBarycentricsEXT(ray, false)), 0.0).a > 0.5) {
            rayQueryConfirmIntersectionEXT(ray);
        }
    }
    return rayQueryGetIntersectionTypeEXT(ray, true) == gl_RayQueryCommittedIntersectionNoneEXT ? -1.0 : rayQueryGetIntersectionTEXT(ray, true);
}

vec3 corner_at(int column, int index) {
    uvec2 p = Corners(columns[column].corners).at[index];
    return vec3(ivec3(int(p.x << 16) >> 16, int(p.x) >> 16, int(p.y << 16) >> 16));
}

Hit trace(vec3 from, vec3 dir, float far) {
    rayQueryEXT ray;
    rayQueryInitializeEXT(ray, World, gl_RayFlagsNoneEXT, 0xFF, from, 0.0, dir, far);
    while (rayQueryProceedEXT(ray)) {
        if (is_there(rayQueryGetIntersectionInstanceCustomIndexEXT(ray, false), rayQueryGetIntersectionGeometryIndexEXT(ray, false),
                rayQueryGetIntersectionPrimitiveIndexEXT(ray, false), rayQueryGetIntersectionBarycentricsEXT(ray, false))) {
            rayQueryConfirmIntersectionEXT(ray);
        }
    }
    Hit hit = Hit(-1.0, vec3(0.0), vec3(0.0), 0.0);
    if (rayQueryGetIntersectionTypeEXT(ray, true) == gl_RayQueryCommittedIntersectionNoneEXT) {
        return hit;
    }
    int column = rayQueryGetIntersectionInstanceCustomIndexEXT(ray, true);
    int primitive = rayQueryGetIntersectionPrimitiveIndexEXT(ray, true);
    int quad;
    uvec4 look = look_at(column, rayQueryGetIntersectionGeometryIndexEXT(ray, true), primitive, quad);
    hit.t = rayQueryGetIntersectionTEXT(ray, true);
    vec3 a = corner_at(column, quad * 4);
    vec3 normal = normalize(cross(corner_at(column, quad * 4 + 1) - a, corner_at(column, quad * 4 + 3) - a));
    hit.normal = dot(normal, dir) > 0.0 ? -normal : normal;
    vec3 tint = unpackUnorm4x8(look.w).bgr;
    uint flags = look.w >> 24;
    hit.glow = float(flags & 15u) / 15.0;
    hit.albedo = tint;
    if ((flags & 16u) == 0u) {
        float level = clamp(log2(max(hit.t, 1.0)) - 2.0, 0.0, 4.0);
        hit.albedo *= textureLod(AtlasSampler, look_uv(look, primitive, rayQueryGetIntersectionBarycentricsEXT(ray, true)), level).rgb;
    }
    return hit;
}

// Trace visibility only after picking the contributors. The sampled colour already includes attenuation.
vec3 visible_lamp(vec3 position, vec3 p, vec4 place, vec3 light, vec2 u) {
    vec3 to = place.xyz - p;
    float away = length(to);
    float reach = away - (place.w > 0.8 ? 0.88 : 0.06);
    if (reach <= 0.0) {
        return light;
    }
    vec3 dir = cone_direction(to / away, min(0.16 * place.w / away, 0.18), u);
    return lamp_blocked(position, dir, reach) < 0.0 ? light : vec3(0.0);
}

// One pass over the cell, including the emitting surface itself. Keep the strongest lamp stable
// on primary surfaces and importance-sample the remaining energy with one visibility ray.
// Secondary bounces and Low sample the whole distribution with a single ray.
vec3 sample_lamps(vec3 position, vec3 normal, bool thin, vec2 u, bool linearColor, bool primary, vec3 surface) {
    vec3 p = position - LampGrid.xyz;
    ivec3 cell = ivec3(floor(p / 8.0));
    bool valid = LampGrid.w > 0.5 && all(greaterThanEqual(cell, ivec3(0))) && all(lessThan(cell, ivec3(16)));
    bool hand = RayLevels.w > 0.0 && HeldLight.w > 0.0 && length(position - Hand.xyz) < HeldLight.w;
    if (!valid && !hand) return vec3(0.0);
    uint first = uint(cell.x + 16 * (cell.y + 16 * cell.z)) * uint(CELL_LAMPS + 1);
    uint count = valid ? cells[first] : 0u;
    vec3 inside = surface - LampGrid.xyz;
    vec3 sum = vec3(0.0);
    float strongest = 0.0;
    vec4 mainPlace = vec4(0.0);
    vec3 mainLight = vec3(0.0);
    float total = 0.0;
    vec4 sampledPlace = vec4(0.0);
    vec3 sampledHue = vec3(0.0);
    uint limit = primary ? count : min(count, 8u);
    // The moving emitter joins the same importance distribution, including at secondary hits.
    for (uint i = 0u; i < limit + (hand ? 1u : 0u); i++) {
        bool held = i == limit;
        Lamp lamp;
        if (held) lamp = Lamp(vec4(Hand.xyz - LampGrid.xyz, Hand.w), HeldLight);
        else lamp = lamps[cells[first + 1u + i]];
        vec4 place = lamp.place;
        vec3 to = place.xyz - p;
        float d2 = dot(to, to);
        float range = lamp.light.w;
        if (d2 >= range * range) {
            continue;
        }
        vec3 color = linearColor ? pow(lamp.light.rgb, vec3(2.2)) : lamp.light.rgb;
        if (held) color *= Display.z;
        if (!held && primary && floor(inside) == floor(place.xyz)) {
            vec2 offset = abs(inside.xz - place.xz);
            if (place.w > 0.8 || max(offset.x, offset.y) < max(place.w, 0.34)) {
                float glow = place.w > 0.8 ? 0.55 : mix(0.22, 0.65, max(1.0 - length(inside - place.xyz) * 1.4, 0.0));
                sum += color * glow * (linearColor ? 0.85 : 0.70);
            }
            continue;
        }
        float facing = thin ? 0.65 : (dot(to, normal) + 0.14 * place.w) * inversesqrt(d2 + 1e-4);
        if (facing <= 0.0) {
            continue;
        }
        float fade = 1.0 - d2 / (range * range);
        vec3 light = color * (range / 13.0) * 0.80 * fade * fade * min(facing, 1.0) / (0.65 + 0.48 * d2);
        float power = dot(light, vec3(0.35, 0.45, 0.2));
        if (primary && RayLevels.w > 1.5 && power > strongest) {
            // The previous winner is now a candidate for the remaining sample.
            vec4 previousPlace = mainPlace;
            vec3 previousLight = mainLight;
            float previousPower = strongest;
            mainPlace = place;
            mainLight = light;
            strongest = power;
            place = previousPlace;
            light = previousLight;
            power = previousPower;
        }
        if (power > 0.0) {
            total += power;
            if (random() * total < power) {
                sampledPlace = place;
                sampledHue = light / power;
            }
        }
    }
    if (strongest > 0.0) {
        vec3 direct = visible_lamp(position, p, mainPlace, mainLight, u);
        if (RayLevels.w > 2.5) {
            direct = 0.5 * (direct + visible_lamp(position, p, mainPlace, mainLight, 1.0 - u));
        }
        sum += direct;
    }
    if (total > 0.0) {
        sum += visible_lamp(position, p, sampledPlace, sampledHue * total, u);
    }
    return sum;
}

vec3 lamp_light(vec3 position, vec3 normal, bool thin, vec2 u, bool linearColor) {
    return sample_lamps(position, normal, thin, u, linearColor, false, vec3(0.0));
}
