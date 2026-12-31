vec4 climate_at(ivec2 p) {
    p = clamp(p, ivec2(0), ivec2(15));
    return Climate[p.x + p.y * 16];
}

vec4 regional_at(ivec2 p) {
    p = clamp(p, ivec2(0), ivec2(7));
    return Climate[256 + p.x + p.y * 8];
}

// Extinction per metre. Sheltered air stays dry. Mist pools over water and in low ground.
float mist_density(vec3 p) {
    vec2 q = (p.xz + LocalGrid.xy) * 0.5 - 0.5;
    ivec2 cell = ivec2(floor(q));
    vec2 f = fract(q);
    vec4 c = mix(mix(climate_at(cell), climate_at(cell + ivec2(1,0)), f.x),
                 mix(climate_at(cell + ivec2(0,1)), climate_at(cell + ivec2(1)), f.x), f.y);
    float radius = max(abs(p.x), abs(p.z));
    float edge = 1.0 - smoothstep(10.0, 14.0, radius);
    if (Weather.z >= 3.0 && radius > 10.0) {
        q = (p.xz + RegionGrid.xy) / 16.0 - 0.5;
        cell = ivec2(floor(q));
        f = fract(q);
        vec4 region = mix(mix(regional_at(cell), regional_at(cell + ivec2(1,0)), f.x),
                          mix(regional_at(cell + ivec2(0,1)), regional_at(cell + ivec2(1)), f.x), f.y);
        c = mix(region, c, edge);
        edge = 1.0 - smoothstep(36.0, 48.0, radius);
    }
    float y = HeightParams.x + p.y;
    float above = y - c.x;
    float low = exp(-max(above, 0.0) * 0.22);
    float ground = (0.0007 + 0.006 * c.z + 0.001 * (1.0 - smoothstep(0.0, 14.0, y - LocalGrid.z))) * low * RegionGrid.z;
    float front = smoothstep(0.14, 0.85, c.w);
    float rain = Weather.x * abs(c.y) * (0.002 + 0.014 * front) * (1.0 + Weather.y * 0.85);
    // Keep the rain curtain below the cloud deck. Storms bring its base down.
    rain *= 1.0 - smoothstep(94.0, 148.0, y - LocalGrid.z + Weather.y * 32.0);
    return AirParams.x * edge * smoothstep(-0.7, 0.9, above) * (ground * (0.4 + front) + rain);
}
