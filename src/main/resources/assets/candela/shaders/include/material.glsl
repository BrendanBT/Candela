// Per-pixel material data, packed into two 8-bit targets.
// Surface: normal (octahedral), smoothness (0 = no material here), reflectance as in LabPBR.
// Albedo: colour, then daylight share (4 bits), slanted (1 bit) and glow (3 bits).
struct Material {
    bool present;
    bool slanted;       // the geometry is not axis aligned, like plants
    vec3 normal;
    float smoothness;
    float reflectance;
    vec3 albedo;
    float daylight;
    float glow;
};

vec2 octahedral_encode(vec3 n) {
    n /= abs(n.x) + abs(n.y) + abs(n.z);
    vec2 side = vec2(n.x >= 0.0 ? 1.0 : -1.0, n.y >= 0.0 ? 1.0 : -1.0);
    return (n.z >= 0.0 ? n.xy : (1.0 - abs(n.yx)) * side) * 0.5 + 0.5;
}

// A reflectance channel alone doesn't imply a polished surface. Fade the coherent
// specular lobe out on rough textures, including dielectric maps with nonzero F0.
float specular_weight(Material m) {
    if (!m.present || m.reflectance <= 0.0) return 0.0;
    return m.smoothness * smoothstep(0.30, 0.90, m.smoothness);
}

bool is_metal(Material m) {
    return m.reflectance > 229.5 / 255.0;
}

vec3 octahedral_decode(vec2 e) {
    e = e * 2.0 - 1.0;
    vec3 n = vec3(e, 1.0 - abs(e.x) - abs(e.y));
    float t = max(-n.z, 0.0);
    n.xy += vec2(n.x >= 0.0 ? -t : t, n.y >= 0.0 ? -t : t);
    return normalize(n);
}

// The block face a bumpy normal belongs to.
vec3 nearest_axis(vec3 n) {
    vec3 a = abs(n);
    return a.x > a.y && a.x > a.z ? vec3(sign(n.x), 0.0, 0.0) : a.y > a.z ? vec3(0.0, sign(n.y), 0.0) : vec3(0.0, 0.0, sign(n.z));
}

Material material_unpack(vec4 surface, vec4 albedo) {
    int bits = int(albedo.a * 255.0 + 0.5);
    return Material(surface.b > 0.0, (bits & 8) != 0, octahedral_decode(surface.rg), (surface.b * 255.0 - 1.0) / 254.0, surface.a,
        albedo.rgb, float(bits >> 4) / 15.0, float(bits & 7) / 7.0);
}
