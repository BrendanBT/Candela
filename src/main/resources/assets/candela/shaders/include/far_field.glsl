#include <candela:cloud_shade.glsl>

uniform sampler2D FarFieldSampler;

vec2 far_field_uv(vec2 relXZ) {
    return (relXZ * 0.25 + FarField.xy) / FarField.z;
}

float far_decode_y(float enc) {
    return ((enc * 65535.0 - 1.0) / 65534.0) * 640.0 - 128.0;
}

// One bilinear fetch against the pre-swept upstream mountain shadow plane.
float far_sun_land(vec3 position, float nearReach) {
    if (FarField.w < 0.5 || HeightParams.w < 0.5 || LightDirDensity.y <= 0.005) {
        return 1.0;
    }
    float dist = length(position.xz);
    float forward = nearReach > 0.0 ? max(0.0, nearReach * 0.85 - dist) : 0.0;
    vec3 p = position + LightDirDensity.xyz * forward;
    vec4 f = textureLod(FarFieldSampler, far_field_uv(p.xz), 0.0);
    if (f.r <= 0.0001) {
        return 1.0;
    }
    float shadowY = far_decode_y(f.g);
    float diff = shadowY - (p.y + HeightParams.x);
    float penumbra = clamp(1.5 + dist * 0.012, 1.5, 10.0);
    return 1.0 - smoothstep(0.0, penumbra, diff);
}

// Sun left after the mountains and the clouds: the one place where clouds dim direct sun.
float far_sun(vec3 position, float nearReach) {
    return far_sun_land(position, nearReach) * cloud_shade(position);
}

// Smooth macro terrain normal and valley AO for distant LOD surfaces.
void far_terrain_surface(vec3 position, float solid, inout vec3 flatNormal, inout float aligned, inout float occlusion) {
    if (FarField.w < 0.5) {
        return;
    }
    float dist = length(position);
    float blend = smoothstep(140.0, 320.0, dist);
    if (blend <= 0.001) {
        return;
    }
    vec2 uv = far_field_uv(position.xz);
    vec4 c = textureLod(FarFieldSampler, uv, 0.0);
    if (c.r <= 0.0001) {
        return;
    }
    float stepUv = 1.0 / FarField.z;
    float rx = textureLod(FarFieldSampler, uv + vec2(stepUv, 0.0), 0.0).r;
    float rz = textureLod(FarFieldSampler, uv + vec2(0.0, stepUv), 0.0).r;
    float h0 = far_decode_y(c.r);
    float hx = rx > 0.0001 ? far_decode_y(rx) : h0;
    float hz = rz > 0.0001 ? far_decode_y(rz) : h0;
    vec3 macroNormal = normalize(vec3(h0 - hx, 4.0, h0 - hz));
    float normalBlend = blend * (flatNormal.y > 0.9 && solid > 0.8 ? 0.35 : 1.0);
    flatNormal = normalize(mix(flatNormal, macroNormal, normalBlend));
    aligned = max(aligned, blend * 0.85);
    occlusion *= mix(1.0, c.b, blend);
}

// Exponential heightfield march for far-off mountain reflections on water and glossy surfaces.
vec4 far_reflection(vec3 origin, vec3 dir, float startT, bool linearOut) {
    if (FarField.w < 0.5) {
        return vec4(0.0);
    }
    // The march assumes it starts above the height field. Well below it (caves, under water) every ray would "hit".
    // The margin covers surfaces next to a bank or a tree, where the 4 block cell is higher than the surface.
    float above = textureLod(FarFieldSampler, far_field_uv(origin.xz), 0.0).r;
    if (above > 0.0001 && far_decode_y(above) > origin.y + HeightParams.x + 8.0) {
        return vec4(0.0);
    }
    float maxRange = min(FarField.z * 2.0 - 64.0, 2048.0);
    float t = startT;
    float prevT = startT;
    float prevDiff = -1.0;
    bool hit = false;
    float hitT = 0.0;
    for (int i = 0; i < 16 && t < maxRange; i++) {
        vec3 p = origin + dir * t;
        vec4 f = textureLod(FarFieldSampler, far_field_uv(p.xz), 0.0);
        if (f.r > 0.0001) {
            float diff = far_decode_y(f.r) - (p.y + HeightParams.x);
            if (diff > 0.0) {
                hitT = prevDiff < 0.0 ? mix(prevT, t, clamp(-prevDiff / max(diff - prevDiff, 0.001), 0.0, 1.0)) : t;
                hit = true;
                break;
            }
            prevDiff = diff;
        } else {
            prevDiff = -1.0;
        }
        prevT = t;
        t *= 1.24;
    }
    if (!hit) {
        return vec4(0.0);
    }
    vec3 hitPos = origin + dir * hitT;
    vec2 uv = far_field_uv(hitPos.xz);
    vec4 f = textureLod(FarFieldSampler, uv, 0.0);
    if (f.r <= 0.0001) {
        return vec4(0.0);
    }
    int size = int(FarField.z);
    ivec2 texel = ivec2(floor(hitPos.xz * 0.25 + FarField.xy)) & (size - 1);
    uint packed = uint(round(texelFetch(FarFieldSampler, texel, 0).a * 65535.0));
    vec3 albedo = vec3(float((packed >> 10) & 31u), float((packed >> 5) & 31u), float(packed & 31u)) / 31.0;
    bool isWater = (packed & 0x8000u) != 0u;
    float stepUv = 1.0 / FarField.z;
    float rx = textureLod(FarFieldSampler, uv + vec2(stepUv, 0.0), 0.0).r;
    float rz = textureLod(FarFieldSampler, uv + vec2(0.0, stepUv), 0.0).r;
    float h0 = far_decode_y(f.r);
    vec3 normal = normalize(vec3(h0 - (rx > 0.0001 ? far_decode_y(rx) : h0), 4.0, h0 - (rz > 0.0001 ? far_decode_y(rz) : h0)));
    float sunLit = far_sun(hitPos, 0.0);
    float facing = isWater ? max(LightDirDensity.y, 0.0) : max(dot(normal, LightDirDensity.xyz), 0.0);
    vec3 sunColor = linearOut ? pow(LightColorPhase.rgb, vec3(2.2)) * 2.2 : LightColorPhase.rgb * 0.85;
    vec3 skyColor = linearOut ? pow(AmbientColor.rgb, vec3(2.2)) * 0.55 : AmbientColor.rgb * 0.55;
    vec3 hazeColor = linearOut ? pow(haze_color(dir), vec3(2.2)) : haze_color(dir);
    vec3 lit = albedo * (skyColor * f.b + sunColor * facing * sunLit);
    if (linearOut) {
        lit *= pow(albedo, vec3(1.2));
    }
    float falloff = 1.0 / HeightParams.z;
    float atCamera = LightDirDensity.w * exp(-clamp((HeightParams.x - HeightParams.y) * falloff, -2.0, 20.0));
    float k = clamp(dir.y * falloff * hitT, -40.0, 40.0);
    float shape = abs(k) < 1e-3 ? 1.0 - 0.5 * k : (1.0 - exp(-k)) / k;
    float haze = 1.0 - exp(-min(atCamera * hitT * shape, 20.0));
    return vec4(mix(lit, hazeColor, haze), 1.0);
}
