// Where rain may be: the cover map and the path a drop took to get where it is.

layout(std140) uniform Rain {
    vec4 RainEye;       // camera x and z modulo the cover map, y in the world, w: tier (1 = low)
    vec4 RainBox;       // x: width of the drop box, yz: camera in it less the wind's shift, w: height
    vec4 RainPhase;     // how far the four rain speeds have fallen, modulo the height
    vec4 SnowPhase;     // the same for three snow speeds, w: camera y modulo the height
    vec4 RainWind;      // xy: blocks per second, z: rain level, w: seconds
    vec4 RainCounts;    // x: drops, y: splash points, zw: screen size
    vec4 RainSplash;    // xy: camera in the splash box, z: highest roof, w: splash box width
    vec4 RainGust;      // x: gust strength in blocks per second, yz: camera in the sheets, carried by the wind, w: steepest lean
    vec4 RainCloud;     // xy: rain's wind less the cloud's, z: cloud base from the camera, w: rain only under cloud
    vec4 RainTest;      // xy: test column from the camera, z: on
    vec4 RainLook;      // x: streak length in blocks, y: streak width in pixels, z: peak opacity, w: splash size
    vec4 RainForce;     // x: share of the usual fall speed, y: wind tilt, z: depth of the sheets, w: veil opacity
    vec4 SnowWind;      // the snow's own: xy blocks per second, z: gust strength, w: how far the wind has carried its gusts
    vec4 SnowBox;       // xy: camera in the drop box less the snow's shift, z: how far the wind has carried the rain's gusts, w: 1 = rain blows in under roofs
};

uniform sampler2D CoverSampler;
uniform sampler2D MaskSampler;

// How hard it rains from the cloud a drop at this place left. The drop has lagged behind it since.
float cloud_rain(vec3 p, float fall) {
    if (RainCloud.w < 0.5) return 1.0;
    float below = RainCloud.z - p.y;
    if (below <= 0.0) return 0.0;
    vec2 lag = RainCloud.xy * below / fall;
    lag *= min(1.0, 32.0 / max(length(lag), 0.001));
    float amount = texelFetch(MaskSampler, ivec2(floor((p.xz - lag + RainEye.xz) * 0.5)) & 63, 0).r;
    return amount * smoothstep(0.0, 4.0, below);
}

// The column under a camera-relative position: r is its top in the world, g is 1 rain, -1 snow, 0 neither, a the space under its roof.
vec4 cover_at(vec2 p) {
    return texelFetch(CoverSampler, ivec2(floor(p + RainEye.xz)) & 127, 0);
}

// The air under a thin roof in this column: x its ceiling, y its floor. No such space: the ceiling is below the floor.
vec2 rain_space(vec4 c) {
    if (c.a < 1.0 || SnowBox.w < 0.5) return vec2(-4096.0, 4096.0);
    float high = floor(c.a / 4096.0);
    return vec2(high - 2048.0, c.a - high * 4096.0 - 2048.0);
}

// Walks upwind along the drop's own path, column by column: a wall in the way leaves a dry shadow behind it.
// A drop needs open air all the way, under roofs too; a flake goes round things and only needs a way out to the sky.
bool rain_reaches(vec3 p, float fall, vec2 wind, bool snow, bool under) {
    vec2 dir = -wind;
    if (dot(dir, dir) < 0.0025) return !under;
    vec2 at = p.xz + RainEye.xz;
    ivec2 cell = ivec2(floor(at));
    ivec2 way = ivec2(dir.x < 0.0 ? -1 : 1, dir.y < 0.0 ? -1 : 1);
    vec2 delta = 1.0 / max(abs(dir), vec2(1e-5));
    vec2 next = mix(fract(at), 1.0 - fract(at), greaterThanEqual(dir, vec2(0.0))) * delta;
    float start = RainEye.y + p.y;
    bool free = snow && SnowBox.w > 0.5;
    bool roofed = under;
    if (under) {
        if (start + fall * min(next.x, next.y) > rain_space(cover_at(p.xz)).x) return false;
    } else if (free) {
        return true;
    }
    for (int i = 0; i < 24; i++) {
        float t;
        if (next.x < next.y) {
            t = next.x;
            next.x += delta.x;
            cell.x += way.x;
        } else {
            t = next.y;
            next.y += delta.y;
            cell.y += way.y;
        }
        float height = start + fall * t;
        if (height > RainSplash.z) return true;
        vec4 c = texelFetch(CoverSampler, cell & 127, 0);
        if (c.r < 4095.0 && c.r > height) {
            vec2 space = rain_space(c);
            if (height < space.y || start + fall * min(next.x, next.y) > space.x) return false;
            roofed = true;
        } else {
            roofed = false;
            if (free) return true;
        }
    }
    return !roofed;
}
