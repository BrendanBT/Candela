// Air, haze and ozone over a round planet, from the published formulas (Rayleigh, Mie with the Cornette-free
// Henyey-Greenstein phase, a tent of ozone). Lengths in km, coefficients per km, sunlight of strength SUN.

layout(std140) uniform SkyData {
    vec4 SkySun;     // xyz: towards the sun, w: camera height in km
    vec4 SkyAirMix;  // x: haze amount (1 = clear), y: dust 0..1, z: ground albedo, w: ozone amount
    vec4 SkyWet;     // x: rain level, y: deep thunder 0..1, z: grade (0 = physics alone), w: share of the new table shown
    vec4 SkyZenith;  // linear colours the game gives: overhead, at the horizon side on, at the horizon towards the sun
    vec4 SkySide;
    vec4 SkyToward;
    vec4 SkyBend;    // x: how far the bent horizon lies below level in radians
    vec4 SkyCover[32]; // cloud cover by azimuth (from +x towards +z) at 0.25, 1, 2.5 and 5 km
};

const float GROUND = 6360.0;
const float TOP = 6460.0;
const float SUN = 20.0;
const float PI = 3.14159265;
const vec3 RAYLEIGH = vec3(5.802e-3, 13.558e-3, 33.1e-3);
const vec3 OZONE = vec3(0.650e-3, 1.881e-3, 0.085e-3);

#ifdef SKY_REF
    // Clear reference air, which the game's colours are measured against.
    #define HAZE 1.0
    #define DUST 0.0
    #define ALBEDO 0.3
    #define OZONE_AMOUNT 1.0
#else
    #define HAZE SkyAirMix.x
    #define DUST SkyAirMix.y
    #define ALBEDO SkyAirMix.z
    #define OZONE_AMOUNT SkyAirMix.w
#endif

struct Air {
    vec3 rayleigh;
    vec3 mie;
    vec3 extinction;
};

Air air_at_height(float h) {
    float r = exp(-h / 8.0);
    float m = exp(-h / 1.2) * HAZE;
    Air a;
    a.rayleigh = RAYLEIGH * r;
    a.mie = 3.996e-3 * m * mix(vec3(1.0), vec3(0.86, 0.69, 0.47), DUST);
    // Dust also takes more of the blue than of the red.
    a.extinction = a.rayleigh + 3.996e-3 * m + 4.40e-3 * m * mix(vec3(1.0), vec3(0.6, 1.1, 1.9), DUST)
        + OZONE * max(0.0, 1.0 - abs(h - 25.0) / 15.0) * OZONE_AMOUNT;
    return a;
}

// Distance to the top of the air from radius r at zenith cosine mu.
float to_top(float r, float mu) {
    return -r * mu + sqrt(max(r * r * (mu * mu - 1.0) + TOP * TOP, 0.0));
}

// Distance to the ground, or below 0 where the ray misses it.
float to_ground(float r, float mu) {
    float d = r * r * (mu * mu - 1.0) + GROUND * GROUND;
    return d < 0.0 || mu > 0.0 ? -1.0 : -r * mu - sqrt(d);
}

// Zenith cosine of the horizon from radius r.
float horizon_mu(float r) {
    return -sqrt(max(1.0 - (GROUND / r) * (GROUND / r), 0.0));
}

vec2 transmittance_uv(float r, float mu) {
    float low = horizon_mu(r);
    return vec2(sqrt(clamp((mu - low) / (1.0 - low), 0.0, 1.0)), sqrt(clamp((r - GROUND) / (TOP - GROUND), 0.0, 1.0)));
}

#if !defined(SKY_TRANSMITTANCE) && !defined(SKY_SHOWN) && !defined(SKY_AMBIENT)
uniform sampler2D SkyTSampler;

// Share of the sunlight that reaches radius r from zenith cosine mu: nothing once the planet is in the way.
vec3 sun_transmittance(float r, float mu) {
    float low = horizon_mu(r);
    float seen = smoothstep(low - 0.006, low + 0.006, mu);
    if (seen <= 0.0) return vec3(0.0);
    vec2 size = vec2(textureSize(SkyTSampler, 0));
    vec2 uv = transmittance_uv(r, mu) * (size - 1.0) / size + 0.5 / size;
    return textureLod(SkyTSampler, uv, 0.0).rgb * seen;
}
#endif
