// The curved horizon. Drawing only: the world stays flat, and everything that draws or rebuilds a far place goes through
// here. h: x distance where the bend starts, y amount / 2R (0 = off), z the distance at which the
// land is gone (just behind the horizon line), w amount 0 to 1.

// How far land at flat distance d is drawn below its true height. Exactly 0 near the camera.
float horizon_drop(float d, vec4 h) {
    if (h.y <= 0.0 || d <= h.x) {
        return 0.0;
    }
    d = min(d, h.z * 1.22);
    float tail = max(d - h.z * 0.9, 0.0) / (h.z * 0.15);
    return (d - h.x) * (d - h.x) * h.y + 40.0 * h.w * tail * tail * tail;
}

// How far land has dissolved into the horizon's haze, so that no edge of it is ever seen.
float horizon_fade(float d, vec4 h) {
    return h.y <= 0.0 ? 0.0 : h.w * smoothstep(max(h.x, h.z * 0.55), h.z, d);
}
