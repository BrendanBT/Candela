#ifndef CANDELA_SHADOW_LOOKUP_GLSL
#define CANDELA_SHADOW_LOOKUP_GLSL
uniform sampler2D ShadowSampler;

// Reversed depth: larger is closer to the light.
float shadow_lit(vec3 position) {
    vec3 s = (ShadowMatrix * vec4(position, 1.0)).xyz;
    if (any(lessThan(s.xy, vec2(0.0))) || any(greaterThan(s.xy, vec2(1.0)))) {
        return 1.0;
    }
    return textureLod(ShadowSampler, s.xy, 0.0).r <= s.z + 0.05 * ShadowParams.z ? 1.0 : 0.0;
}
#endif
