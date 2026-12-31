// The raster and ray passes evaluate the same rising sparks. Seed by block, independent of list order.
vec4 ember(int source, int index) {
    vec3 origin = TorchPos[source].xyz;
    vec3 cell = floor(origin + vec3(Water.z, HeightParams.x, Water.w));
    float seed = fract(dot(mod(cell, 256.0), vec3(0.171, 0.541, 0.371)) + float(index) * 0.618034);
    float age = fract(Weather.w * (0.75 + floor(seed * 4.0) * 0.125) + seed * 11.0);
    float spin = seed * 51.7 + age * 3.5;
    float radius = 0.025 + age * (0.04 + 0.15 * seed);
    vec3 drift = vec3(cos(spin) * radius, age * (1.3 - 0.48 * age) * (0.6 + seed), sin(spin) * radius);
    if (TorchColor[source].w > 0.8) drift.y += 0.52;
    return vec4(origin + drift, smoothstep(0.0, 0.08, age) * (1.0 - smoothstep(0.38, 1.0, age)));
}
