#ifndef CANDELA_LIGHT_VOLUME_GLSL
#define CANDELA_LIGHT_VOLUME_GLSL
// Keep in sync with LightVolume.java. VolumeOrigin.w is the size: 64 or 128 blocks, in sections of 16x16x16, each one 64x64 tile.
int volume_section_bits() {
    return VolumeOrigin.w > 64.0 ? 3 : 2;
}

int volume_row_bits() {
    return VolumeOrigin.w > 64.0 ? 5 : 3;
}

#ifndef LIGHT_ONLY
uniform sampler2D BlockSampler;
#endif
#ifndef BLOCKS_ONLY
uniform sampler2D LightSampler;
#endif

ivec2 volume_texel(ivec3 local) {
    int bits = volume_section_bits();
    int row = volume_row_bits();
    ivec3 p = (local + ivec3(VolumeOrigin.xyz)) & (int(VolumeOrigin.w) - 1);
    ivec3 section = p >> 4;
    ivec3 inner = p & 15;
    int slot = section.x | section.y << bits | section.z << (2 * bits);
    return ivec2(slot & ((1 << row) - 1), slot >> row) * 64 + ivec2(inner.x + (inner.z & 3) * 16, inner.y + (inner.z >> 2) * 16);
}

ivec3 volume_position(ivec2 texel) {
    ivec2 tile = texel >> 6;
    ivec2 inner = texel & 63;
    int bits = volume_section_bits();
    int mask = (1 << bits) - 1;
    int slot = tile.x | tile.y << volume_row_bits();
    ivec3 p = ivec3(slot & mask, slot >> bits & mask, slot >> (2 * bits)) * 16
        + ivec3(inner.x & 15, inner.y & 15, (inner.x >> 4) + (inner.y >> 4) * 4);
    return (p - ivec3(VolumeOrigin.xyz)) & (int(VolumeOrigin.w) - 1);
}

bool volume_inside(ivec3 p) {
    return all(greaterThanEqual(p, ivec3(0))) && all(lessThan(p, ivec3(VolumeOrigin.w)));
}

// Minecraft's map colours are dull. AirParams.z is the bounce colour setting: 0 is grey, 1 a bit richer than real, 2 vivid.
vec3 bounce_tint(vec3 color) {
    return clamp(mix(vec3(dot(color, vec3(0.3, 0.5, 0.2))), color, AirParams.z * 1.4), 0.0, 1.0);
}
#endif
