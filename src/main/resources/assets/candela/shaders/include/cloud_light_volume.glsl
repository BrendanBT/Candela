// The light volume: what share of the sun or moon reaches a place, and the cloud there. CloudLightVolume.java makes it.
// Define CLOUD_LIGHT_DECLARED to declare the block and samplers yourself (a compute shader with its own bindings).
#ifndef CLOUD_LIGHT_DECLARED
layout(std140) uniform CloudLightVolume {
    vec4 CloudLightOld;     // xy: camera on the old window, blocks. z: camera above the lowest box. w: share of the new.
    vec4 CloudLightNew;     // the same for the new window
    vec4 CloudLightShape;   // one over cell, one over level height, levels, tiles across
    vec4 CloudLightAtlas;   // boxes a side, one over texture width and height, how far the volume has come in, 0 to 1
    vec4 CloudLightDir;     // xyz: towards the direct light. w: 1 for the moon.
    vec4 CloudLightWeather; // rain, thunder, moon fullness, drama
    vec4 CloudLightSky;     // rgb: the game's sky colour. w: cell size.
    vec4 CloudLightFlash0;  // xyz: relative to the camera. w: strength.
    vec4 CloudLightFlash1;
};
uniform sampler2D CloudLightOldSampler; // r: share of direct light. g: density. b: share of sky from above.
uniform sampler2D CloudLightNewSampler;
#endif

vec3 cl_level(sampler2D volume, vec2 box, float level) {
    vec2 tile = vec2(mod(level, CloudLightShape.w), floor(level / CloudLightShape.w));
    return textureLod(volume, (tile * CloudLightAtlas.x + box) * CloudLightAtlas.yz, 0.0).rgb;
}

vec3 cl_keyframe(sampler2D volume, vec2 at, float height) {
    float h = height * CloudLightShape.y - 0.5;
    if (h >= CloudLightShape.z - 0.5) return vec3(1.0, 0.0, 1.0);
    h = clamp(h, 0.0, CloudLightShape.z - 1.0);
    vec2 box = clamp(at * CloudLightShape.x, vec2(0.5), vec2(CloudLightAtlas.x - 0.5));
    float level = floor(h);
    return mix(cl_level(volume, box, level), cl_level(volume, box, min(level + 1.0, CloudLightShape.z - 1.0)), h - level);
}

// p: a world position relative to the camera, world axes. x: share of direct light, y: density, z: share of sky.
vec3 cloud_light(vec3 p) {
    if (CloudLightAtlas.w <= 0.0) return vec3(1.0, 0.0, 1.0);
    vec3 older = cl_keyframe(CloudLightOldSampler, CloudLightOld.xy + p.xz, CloudLightOld.z + p.y);
    vec3 newer = cl_keyframe(CloudLightNewSampler, CloudLightNew.xy + p.xz, CloudLightNew.z + p.y);
    return mix(vec3(1.0, 0.0, 1.0), mix(older, newer, CloudLightOld.w), CloudLightAtlas.w);
}
