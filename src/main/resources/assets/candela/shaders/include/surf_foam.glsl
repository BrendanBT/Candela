// Foam, whitecaps and rain on the water. Needs waves.glsl, surf.glsl and sea_now.

float surf_hash(vec2 cell) {
    uvec2 q = uvec2(ivec2(cell) & 4095);
    uint h = (q.x * 1597334673u ^ q.y * 3812015801u) * 2246822519u;
    return float(h >> 8) / 16777216.0;
}

float surf_noise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    return mix(mix(surf_hash(i), surf_hash(i + vec2(1.0, 0.0)), f.x), mix(surf_hash(i + vec2(0.0, 1.0)), surf_hash(i + 1.0), f.x), f.y);
}

// Lace: broken foam rather than a white sheet.
float surf_lace(vec2 world) {
    return smoothstep(0.25, 0.75, surf_noise(world * 2.0) * 0.6 + surf_noise(world * 5.0 + SurfSky.z * 0.4) * 0.4);
}

// Foam on the water at a camera relative x and z, 0 to 1.
float surf_foam(vec2 position, Shore shore) {
    if (shore.open <= 0.001 || shore.surface < -9000.0) return 0.0;
    SurfWave wave = surf_wave(position, shore);
    vec2 world = position + SurfEye.xy;
    float lace = surf_lace(world);
    // The breaking front, then the fading trail behind it.
    float front = smoothstep(0.82, 0.98, 1.0 - wave.since) + exp(-wave.since * 5.0);
    float foam = wave.breaking * front * (0.55 + 0.75 * lace);
    // The wash at the waterline, breathing with each wave.
    float reach = 0.3 + 1.6 * min(surf_swell(shore.open) + 0.1, 0.5) * (0.5 + 0.5 * sin(surf_phase(world, 0.0)));
    float exposed = smoothstep(0.2, 0.6, shore.open);
    foam = max(foam, (1.0 - smoothstep(reach * 0.5, reach, shore.dist)) * lace * mix(0.2, 0.9, exposed));
    // Whitecaps on the open sea in a strong wind.
    float over = smoothstep(0.65, 1.4, SurfSea.z * shore.open);
    if (over > 0.0) {
        float patchy = smoothstep(0.55, 0.8, wave_noise((world - WaveState.xy * 3.0) * 0.5, 256.0));
        foam = max(foam, over * patchy * smoothstep(0.55, 0.9, sea_now.crest) * smoothstep(0.2, 0.6, sea_now.whole) * (0.4 + 0.6 * lace));
    }
    return clamp(foam, 0.0, 1.0);
}

// Slope of the rings of rain drops: one drop per half block cell at a time, more of them the harder it rains.
vec2 surf_ripples(vec2 world) {
    if (SurfSky.x <= 0.01) return vec2(0.0);
    vec2 slope = vec2(0.0);
    for (int layer = 0; layer < 2; layer++) {
        vec2 p = world * 2.0 + float(layer) * vec2(0.5, 0.31);
        vec2 cell = floor(p);
        float seed = surf_hash(cell + float(layer) * 97.0);
        float t = SurfSky.z * 1.6 + seed * 7.0;
        float age = fract(t);
        if (surf_hash(cell + vec2(floor(t), 13.0)) > SurfSky.x) continue;
        vec2 centre = vec2(surf_hash(cell + 3.0), surf_hash(cell + 7.0)) * 0.4 + 0.3;
        vec2 away = p - cell - centre;
        float r = length(away);
        float ring = r - age * 0.3;
        slope += away / max(r, 0.01) * sin(ring * 60.0) * exp(-ring * ring * 250.0) * (1.0 - age);
    }
    return slope * 0.35;
}
