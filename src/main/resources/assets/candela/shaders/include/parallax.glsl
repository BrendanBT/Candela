// LabPBR encodes the top of the surface as 1. Clamp the filter footprint, not just its centre,
// to the sprite. Even at grazing angles we must never pick up the next tile in the block atlas.
uniform sampler2D BoundsSampler;
layout(location = 2) out vec4 originalOut;

float relief_depth(vec2 uv, vec4 bounds, int level) {
    return 1.0 - textureLod(MaterialNormalSampler, clamp(uv, bounds.xy, bounds.zw), float(level)).a;
}

// dU and dV are gradients in atlas units per block, so mirrored, rotated and scaled faces
// follow their real UV axes and the apparent depth is independent of resource pack resolution.
vec2 parallax_uv(vec3 pos, vec3 n, vec3 dU, vec3 dV, vec2 atlas, int level, out float shadow) {
    shadow = 0.0;
    float distance = length(pos);
    int quality = int(EntityParams.w);
    float range = 8.0 + 6.0 * float(quality);
    if (distance >= range || level > 2) return texCoord;
    ivec2 cell = clamp(ivec2(texCoord * atlas) / 8, ivec2(0), textureSize(BoundsSampler, 0) - 1);
    vec4 box = round(texelFetch(BoundsSampler, cell, 0) * 65535.0);
    vec2 px = texCoord * atlas;
    if (any(lessThan(px, box.xy)) || any(greaterThanEqual(px, box.zw))) return texCoord;

    float inset = 0.5 * exp2(float(level));
    if (any(lessThanEqual(box.zw - box.xy, vec2(2.0 * inset)))) return texCoord;
    vec4 bounds = (box + vec4(inset, inset, -inset, -inset)) / atlas.xyxy;
    float first = relief_depth(texCoord, bounds, level);
    if (first < 0.001) return texCoord;

    vec3 eye = -pos / max(distance, 1e-5);
    float facing = max(dot(n, eye), 0.0);
    float relief = 0.065 * (1.0 - smoothstep(range * 0.6, range, distance)) * smoothstep(0.06, 0.22, facing);
    vec2 travel = -vec2(dot(eye, dU), dot(eye, dV)) * (relief / max(facing, 0.22));
    int limit = quality == 1 ? 8 : quality == 2 ? 16 : quality == 3 ? 28 : 48;
    int steps = int(mix(float(limit), float(limit) * 0.4, facing));
    float lo = 0.0;
    float hi = 1.0;
    for (int i = 1; i <= steps; i++) {
        float depth = float(i) / float(steps);
        if (depth >= relief_depth(texCoord + depth * travel, bounds, level)) {
            hi = depth;
            break;
        }
        lo = depth;
    }
    for (int i = 0; i < quality; i++) {
        float mid = (lo + hi) * 0.5;
        if (mid < relief_depth(texCoord + mid * travel, bounds, level)) lo = mid;
        else hi = mid;
    }
    vec2 hit = clamp(texCoord + travel * hi, bounds.xy, bounds.zw);
    vec3 sun = LightDirDensity.xyz;
    float incidence = dot(n, sun);
    if (quality == 4 && incidence > 0.04 && ShadowParams.w > 0.0) {
        vec2 towards = vec2(dot(sun, dU), dot(sun, dV)) * (relief / max(incidence, 0.15));
        for (int i = 1; i <= 8; i++) {
            float rise = hi * float(i) / 8.0;
            float blocker = hi - rise - relief_depth(hit + towards * rise, bounds, level);
            shadow = max(shadow, smoothstep(0.03, 0.14, blocker));
        }
    }
    return hit;
}
