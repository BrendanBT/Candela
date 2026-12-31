// Slopes of a sum of travelling waves, driven by the wind. Each wave is pushed along by the ones before, which gives
// sharp crests. Directions and lengths never change with the wind, only heights do, so turning wind cannot make the
// pattern jump. Positions repeat every 4096 blocks and the wave clock every hour: every frequency is rounded to fit.

// The nearest frequency with a whole number of waves in span.
float wave_whole(float frequency, float span) {
    return round(frequency * span / 6.28318531) * 6.28318531 / span;
}

float wave_hash(vec2 cell) {
    uvec2 q = uvec2(ivec2(cell));
    uint h = (q.x * 1597334673u ^ q.y * 3812015801u) * 2246822519u;
    return float(h >> 8) / 16777216.0;
}

// Smooth noise that repeats every period cells.
float wave_noise(vec2 p, float period) {
    vec2 i = floor(p);
    vec2 f = p - i;
    f = f * f * (3.0 - 2.0 * f);
    return mix(mix(wave_hash(mod(i, period)), wave_hash(mod(i + vec2(1.0, 0.0), period)), f.x),
               mix(wave_hash(mod(i + vec2(0.0, 1.0), period)), wave_hash(mod(i + 1.0, period)), f.x), f.y);
}

// One cell of WaveShelter. x: does the wind reach water at this height, y: how much open water lies around.
vec2 wave_cell(ivec2 cell, float height) {
    int slot = (cell.x & 31) + (cell.y & 31) * 32;
    int bits = (WaveShelter[slot >> 3][(slot >> 1) & 3] >> ((slot & 1) * 16)) & 0xFFFF;
    float top = float((bits & 4095) - 2048);
    // Open water has its column top just above it: anything higher is a roof or a bank.
    return vec2(1.0 - smoothstep(0.5, 2.5, top - height), float(bits >> 12) / 15.0);
}

vec2 wave_shelter(vec3 position) {
    if (WaveState.w < 0.5) return vec2(1.0);
    vec2 q = (position.xz + Water.zw) * 0.25 - 0.5;
    ivec2 cell = ivec2(floor(q));
    vec2 f = q - floor(q);
    float height = HeightParams.x + position.y;
    vec2 near = mix(mix(wave_cell(cell, height), wave_cell(cell + ivec2(1, 0), height), f.x),
                    mix(wave_cell(cell + ivec2(0, 1), height), wave_cell(cell + ivec2(1), height), f.x), f.y);
    // The grid ends here: beyond it, open water.
    return mix(near, vec2(1.0), smoothstep(48.0, 60.0, max(abs(position.x), abs(position.z))));
}

// 0 still, 0.5 breeze, 1 strong wind, 2 storm, as felt by the water at this place.
float wave_sea(vec2 shelter) {
    return WaveWind.z * shelter.x * mix(0.15, 1.0, shelter.y);
}

// The wind direction and sea state at a place. Where the pipeline has the local wind (LOCAL_WIND), the weather's values
// are turned and scaled by how the wind here differs from the global one; directions of the waves themselves stay put.
// The debug arrows repeat this in dev.candela.debug.WindMarks: change both.
vec3 wave_wind(vec3 position, vec2 shelter) {
    float sea = wave_sea(shelter);
    vec2 dir = WaveWind.xy;
#ifdef LOCAL_WIND
    if (LocalWindGlobal.w > 0.5) {
        vec2 p = position.xz + Water.zw;
        LocalWindSample local = local_wind(vec3(p.x, HeightParams.x + position.y + 0.3, p.y));
        float speed = length(local.velocity), global = max(length(LocalWindGlobal.xy), 0.5);
        sea *= min(speed / global, 1.6);
        if (speed > 0.05) {
            // Turn the weather's direction by the angle between the local and the global wind.
            vec2 from = LocalWindGlobal.xy / global, to = local.velocity / speed;
            float c = dot(from, to), s = from.x * to.y - from.y * to.x;
            dir = vec2(dir.x * c - dir.y * s, dir.x * s + dir.y * c);
        }
    }
#endif
    return vec3(dir, sea);
}

vec2 wave_slope(vec2 p, int count, vec2 wind, float sea, float fetch) {
    vec2 slope = vec2(0.0);
    float angle = 0.6;
    float frequency = 1.1;
    float weight = 1.0;
    float total = 0.0;
    float speed = 1.3;
    float rough = min(sea, 1.0);
    for (int i = 0; i < count; i++) {
        vec2 dir = vec2(sin(angle), cos(angle));
        vec2 k = vec2(wave_whole(dir.x * frequency, 4096.0), wave_whole(dir.y * frequency, 4096.0));
        float x = dot(k, p) - WaveState.z * wave_whole(speed, 3600.0);
        float d = exp(sin(x) - 1.0) * cos(x);
        // Waves running with the wind grow. The longest need wind and room.
        float along = max(dot(dir, wind), 0.0);
        float height = weight * (i < 4 ? mix(0.25, 1.0, rough * fetch) : 1.0) * mix(0.8, 0.25 + 1.5 * along * along, rough);
        slope += k * d * height;
        p -= dir * d * height * (0.2 + 0.1 * sea);
        total += weight;
        weight *= 0.8;
        frequency *= 1.24;
        speed *= 1.08;
        angle += 2.39996;
    }
    return slope / total;
}

// How strongly the finer of those waves gather sunlight at a place: the downward curve of their crests, about -0.2 to 1.
float wave_focus(vec2 p, vec2 wind, float sea, float fetch) {
    float curve = 0.0;
    float total = 0.0;
    float angle = 0.6;
    float frequency = 1.1;
    float weight = 1.0;
    float speed = 1.3;
    float rough = min(sea, 1.0);
    for (int i = 0; i < 9; i++) {
        vec2 dir = vec2(sin(angle), cos(angle));
        vec2 k = vec2(wave_whole(dir.x * frequency, 4096.0), wave_whole(dir.y * frequency, 4096.0));
        float x = dot(k, p) - WaveState.z * wave_whole(speed, 3600.0);
        float e = exp(sin(x) - 1.0);
        float along = max(dot(dir, wind), 0.0);
        float height = weight * (i < 4 ? mix(0.25, 1.0, rough * fetch) : 1.0) * mix(0.8, 0.25 + 1.5 * along * along, rough);
        if (i >= 3) {
            float share = dot(k, k);
            curve -= e * (cos(x) * cos(x) - sin(x)) * height * share;
            total += weight * share;
        }
        p -= dir * e * cos(x) * height * (0.2 + 0.1 * sea);
        weight *= 0.8;
        frequency *= 1.24;
        speed *= 1.08;
        angle += 2.39996;
    }
    return curve / total;
}

// Far away many waves share a pixel. Flatten them, or the surface sparkles.
float wave_calm(float distance) {
    return 1.0 / (1.0 + distance * 0.035);
}

vec3 water_normal(vec3 position, vec3 flatNormal, float distance) {
    int count = Water.y > 2.5 ? 12 : Water.y > 1.5 ? 9 : 6;
    vec2 p = position.xz + Water.zw;
    vec2 shelter = wave_shelter(position);
    vec3 wind = wave_wind(position, shelter);
    float sea = wind.z;
    // Gust patches travel downwind.
    float gust = 1.0 + min(sea, 1.0) * (0.4 + WaveWind.w) * (wave_noise((p - WaveState.xy) / 16.0, 32.0) - 0.45) * 1.4;
    float strength = (0.05 + 0.34 * sea - 0.04 * sea * sea) * max(gust, 0.3);
    // Nothing stirs water under a roof or in a cave.
    strength *= mix(0.2, 1.0, shelter.x);
    // Rough water far off would turn reflections of the land to noise.
    strength = mix(strength, min(strength, 0.24), smoothstep(16.0, 80.0, distance));
    vec2 slope = wave_slope(p, count, wind.xy, sea, shelter.y) * strength * wave_calm(distance) * flatNormal.y;
    // Seen from below (normal turned down), total reflection magnifies every ripple. Flatten them.
    if (flatNormal.y < 0.0) slope *= 0.35;
    return normalize(flatNormal + vec3(-slope.x, 0.0, -slope.y));
}

// Whitecaps: only on steep water in strong wind.
float wave_caps(vec3 position, vec3 normal) {
    if (WaveWind.z <= 1.0) return 0.0;
    float over = clamp(wave_sea(wave_shelter(position)) - 1.0, 0.0, 1.0);
    vec2 p = position.xz + Water.zw - WaveState.xy;
    return over * smoothstep(0.62, 0.85, wave_noise(p * 0.75, 384.0)) * smoothstep(0.08, 0.3, length(normal.xz));
}

// Mirrored view direction. A ripple can point it into the water, so keep it above.
vec3 water_mirror(vec3 dir, vec3 normal, float level) {
    vec3 mirror = reflect(dir, normal);
    if (abs(level) > 0.5) {
        mirror.y = sign(level) * (abs(mirror.y) + 0.01);
        mirror = normalize(mirror);
    }
    return mirror;
}
