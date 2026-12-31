// A place along the open sides of a box (bits +x, -x, +z, -z), the same chance for every block of edge.
// t is 0 to 1; clumps gather and part as phase moves. Returns the side's direction out, the line along it,
// half the box out to that side and the place along the side in blocks from its middle.
void edge_pick(vec2 half_box, uint open, float t, float phase, out vec2 away, out vec2 along, out float out_half, out float offset) {
    float sides[4] = float[4](half_box.y * 2.0, half_box.y * 2.0, half_box.x * 2.0, half_box.x * 2.0);
    float total = 0.0;
    for (int k = 0; k < 4; k++) total += (open >> k & 1u) != 0u ? sides[k] : 0.0;
    float waves = max(1.0, floor(total / 3.0));
    // The slope of the two waves together stays under 1, so no stretch is ever emptied or folded.
    t = fract(t + 0.3 * sin(6.28318530718 * (waves * t + phase)) / (6.28318530718 * waves)
        + 0.2 * sin(6.28318530718 * ((2.0 * waves + 1.0) * t - phase * 1.7)) / (6.28318530718 * (2.0 * waves + 1.0)));
    float s = t * total;
    int side = 0;
    for (int k = 0; k < 4; k++) {
        if ((open >> k & 1u) == 0u) continue;
        side = k;
        if (s < sides[k]) break;
        s -= sides[k];
    }
    away = side == 0 ? vec2(1, 0) : side == 1 ? vec2(-1, 0) : side == 2 ? vec2(0, 1) : vec2(0, -1);
    along = vec2(-away.y, away.x);
    out_half = side < 2 ? half_box.x : half_box.y;
    offset = min(s, sides[side]) - sides[side] * 0.5;
}
