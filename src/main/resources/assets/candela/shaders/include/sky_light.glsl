// The physical sky as every lighting path reads it. Only pipelines built with CANDELA_SKY have it.
uniform sampler2D SkySampler;

// The sky's light from a direction, linear, without sun and moon.
vec3 sky_radiance(vec3 dir) {
    float e = asin(clamp(dir.y / max(length(dir), 1e-6), -1.0, 1.0));
    float t = sign(e) * sqrt(abs(e) / 1.5707963);
    float u = fract(atan(dir.z, dir.x) / 6.2831853);
    vec3 light = textureLod(SkySampler, vec2(u, clamp(0.5 + 0.5 * t, 0.5 / 108.0, 1.0 - 0.5 / 108.0)), 0.0).rgb;
    // The game adds the sun on top: the glow around it stays short of white, or the square would drown in it.
    float level = dot(light, vec3(0.2126, 0.7152, 0.0722));
    float held = level <= 0.45 ? level : 0.45 + 0.2 * (1.0 - exp((0.45 - level) / 0.2));
    return light * (held / max(level, 1e-5));
}

#ifdef CANDELA_SKY_AMBIENT
uniform sampler2D SkyAmbSampler;

// How the sky's light on a face differs in colour from that on the ground. 1 at night.
vec3 sky_tint(vec3 n, float daylight) {
    vec3 w = n * n;
    vec3 light = w.x * texelFetch(SkyAmbSampler, ivec2(n.x < 0.0 ? 1 : 0, 0), 0).rgb
        + w.y * texelFetch(SkyAmbSampler, ivec2(n.y < 0.0 ? 3 : 2, 0), 0).rgb
        + w.z * texelFetch(SkyAmbSampler, ivec2(n.z < 0.0 ? 5 : 4, 0), 0).rgb;
    vec3 up = texelFetch(SkyAmbSampler, ivec2(2, 0), 0).rgb;
    vec3 luma = vec3(0.2126, 0.7152, 0.0722);
    float level = max(dot(up, luma), 1e-5);
    vec3 tint = clamp((light / max(dot(light, luma), 1e-5)) / (up / level), 0.7, 1.25);
    return mix(vec3(1.0), tint, 0.5 * daylight * smoothstep(0.02, 0.15, level));
}
#endif
