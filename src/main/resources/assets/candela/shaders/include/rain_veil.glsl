// Far rain is not drawn drop by drop: soft curtains stand in rings round the eye, under the clouds that rain.
// They hang from just above to well below the eye, and take the depth test like anything else.
const int VEIL_RINGS = 3;
const int VEIL_SIDES = 32;
const float VEIL_RADIUS[3] = float[](24.0, 37.0, 54.0);
const float VEIL_LOW = -20.0;
const float VEIL_HIGH = 26.0;

// A corner of veil quad number: corner.x runs round the ring, corner.y up it.
vec3 veil_place(int number, vec2 corner) {
    float radius = VEIL_RADIUS[number / VEIL_SIDES];
    float turn = (float(number % VEIL_SIDES) + 0.5 + 0.5 * corner.x) * 6.2831853 / float(VEIL_SIDES);
    return vec3(cos(turn) * radius, mix(VEIL_LOW, VEIL_HIGH, 0.5 + 0.5 * corner.y), sin(turn) * radius);
}

float veil_hash(vec2 p) {
    vec3 q = fract(p.xyx * 0.1031);
    q += dot(q, q.yzx + 33.33);
    return fract((q.x + q.y) * q.z);
}

float veil_noise(vec2 p, float period) {
    vec2 i = floor(p), f = p - i;
    f *= f * (3.0 - 2.0 * f);
    vec4 h = vec4(veil_hash(vec2(mod(i.x, period), i.y)), veil_hash(vec2(mod(i.x + 1.0, period), i.y)),
        veil_hash(vec2(mod(i.x, period), i.y + 1.0)), veil_hash(vec2(mod(i.x + 1.0, period), i.y + 1.0)));
    return mix(mix(h.x, h.y, f.x), mix(h.z, h.w, f.x), f.y);
}

// Uneven, upright bands that sink slowly; 0 to 1. Fades out at the top and the bottom.
float veil_shape(vec3 p, float seconds) {
    float round_ring = atan(p.z, p.x) / 6.2831853 + 0.5;
    float wide = veil_noise(vec2(round_ring * 24.0, (p.y + seconds * 6.0) / 24.0), 24.0);
    float fine = veil_noise(vec2(round_ring * 96.0, (p.y + seconds * 7.5) / 9.0), 96.0);
    return smoothstep(0.2, 0.8, 0.7 * wide + 0.3 * fine) * smoothstep(VEIL_LOW, VEIL_LOW + 8.0, p.y)
        * (1.0 - smoothstep(VEIL_HIGH - 14.0, VEIL_HIGH, p.y));
}
