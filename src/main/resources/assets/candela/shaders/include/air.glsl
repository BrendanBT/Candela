// Half resolution. R holds AO. G holds sun visibility on Low through High. GBA stores RGB scattering on Ultra.
uniform sampler2D AirSampler;

// Half resolution pixel p stands for full resolution pixel 2p.
ivec2 full_pixel(ivec2 p) {
    return min(p * 2, textureSize(DepthSampler, 0) - 1);
}

// 1 on the same surface, 0 across an edge.
float same_surface(float distance, float other) {
    return max(1.0 - abs(distance - other) / (0.3 + 0.06 * min(distance, other)), 0.0);
}
