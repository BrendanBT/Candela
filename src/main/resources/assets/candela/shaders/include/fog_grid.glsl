// Quadratic spacing puts small cells near the player. Clamp filtering to the current slice.
const float FOG_RANGE = 96.0;
const int FOG_SLICES = 64;

float fog_distance(float slice) {
    float f = slice / float(FOG_SLICES);
    return FOG_RANGE * f * f;
}

vec4 fog_cell(sampler2D grid, vec2 uv, int slice) {
    vec2 halfTexel = 4.0 / vec2(textureSize(grid, 0));
    vec2 tile = vec2(slice & 7, slice >> 3);
    return textureLod(grid, (tile + clamp(uv, halfTexel, 1.0 - halfTexel)) / 8.0, 0.0);
}
