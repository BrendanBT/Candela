// Keep in sync with SkyMap.java: 128x128 cells of 4 blocks, wrapped by world position, each the lowest roof nearby.
uniform sampler2D SkyMapSampler;

float sky_cell(ivec2 cell, float height) {
    float roof = texelFetch(SkyMapSampler, cell & 127, 0).r;
    return roof > 4000.0 ? 1.0 : smoothstep(roof - 5.0, roof - 1.0, height);
}

// 0 deep in a cave, 1 under the open sky or beyond what the map holds. 'p' is relative to the camera.
float sky_visibility(vec3 p) {
    float far = smoothstep(200.0, 240.0, max(abs(p.x), abs(p.z)));
    if (far >= 1.0) {
        return 1.0;
    }
    vec2 at = (p.xz + Water.zw) * 0.25 - 0.5;
    ivec2 cell = ivec2(floor(at));
    vec2 f = at - vec2(cell);
    float y = p.y + HeightParams.x;
    float near = mix(mix(sky_cell(cell, y), sky_cell(cell + ivec2(1, 0), y), f.x),
        mix(sky_cell(cell + ivec2(0, 1), y), sky_cell(cell + ivec2(1, 1), y), f.x), f.y);
    return mix(near, 1.0, far);
}

// How much of the outdoor haze a surface gets: the share of its view ray's air that is under the open sky. A surface
// without sky gets none, because even a little bright haze turns the black of a cave blue-grey.
float open_air(vec3 dir, float distance) {
    float reach = min(distance, 192.0);
    // Just short of the surface, in the air in front of it.
    float end = sky_visibility(dir * max(reach - 1.5, 0.0));
    if (end <= 0.0) {
        return 0.0;
    }
    return end * 0.25 * (sky_visibility(dir * (reach * 0.15)) + sky_visibility(dir * (reach * 0.45))
        + sky_visibility(dir * (reach * 0.75)) + end);
}
