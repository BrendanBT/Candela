#include <candela:far_field.glsl>

uniform sampler2D EntitySampler;

// Fade each shadow map independently before running out of coverage.
float air_sun(vec3 p, float t, bool entities) {
    float lit = 1.0;
    if (t < ShadowParams.x) {
        lit = mix(shadow_lit(p), 1.0, smoothstep(0.7 * ShadowParams.x, ShadowParams.x, t));
    }
    lit = min(lit, far_sun(p, ShadowParams.x));
    if (entities && t < EntityParams.x) {
        vec3 s = (EntityMatrix * vec4(p, 1.0)).xyz;
        if (all(greaterThanEqual(s.xy, vec2(0.0))) && all(lessThanEqual(s.xy, vec2(1.0)))
                && textureLod(EntitySampler, s.xy, 0.0).r > s.z + 0.05 * EntityParams.z) {
            lit *= smoothstep(0.75 * EntityParams.x, EntityParams.x, t);
        }
    }
    return lit;
}
