const vec3 OPEN_LAND_BOUNCE = vec3(0.17, 0.26, 0.08); // sunlight coming back from grass

// Smooth lookup that skips solid blocks, so light does not leak through walls.
// Beyond the volume it becomes a typical value for open land. The change follows the camera rather than the volume,
// which moves in steps of 16 blocks, so nothing jumps when it does.
vec3 bounce_light(vec3 position, vec3 normal, float daylight) {
    vec3 beyond = LightColorPhase.rgb * daylight * bounce_tint(OPEN_LAND_BOUNCE);
    // The camera is at least this far from every side.
    float reach = VolumeOrigin.w * 0.5 - 9.0;
    float known = 1.0 - smoothstep(reach * 0.5, reach, length(position));
    if (known <= 0.0) {
        return beyond;
    }
    vec3 p = position + VolumeCamera.xyz + normal * 0.5 - 0.5;
    ivec3 base = ivec3(floor(p));
    vec3 f = p - vec3(base);
    vec3 total = vec3(0.0);
    float weight = 0.0;
    for (int i = 0; i < 8; i++) {
        ivec3 corner = ivec3(i & 1, i >> 1 & 1, i >> 2);
        ivec3 block = base + corner;
        if (!volume_inside(block)) {
            continue;
        }
        ivec2 texel = volume_texel(block);
        if (texelFetch(BlockSampler, texel, 0).a > 0.75) {
            continue;
        }
        vec3 w = mix(1.0 - f, f, vec3(corner));
        float amount = w.x * w.y * w.z;
        total += texelFetch(LightSampler, texel, 0).rgb * amount;
        weight += amount;
    }
    return mix(beyond, weight > 0.001 ? total / weight : vec3(0.0), known);
}

