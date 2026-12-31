#version 330
#extension GL_ARB_separate_shader_objects : require

layout(std140) uniform Bloom {
    vec4 Params; // threshold, knee, exposure, strength per level
    vec4 Sun;
};
uniform sampler2D SourceSampler;

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

// Tent over the smaller level, added onto the target: four linear taps half a texel out weigh the source 1-2-1.
// Alpha adds nothing.
void main() {
#ifdef SINGLE
    vec3 sum = textureLod(SourceSampler, texCoord, 0.0).rgb;
#else
    vec2 t = 0.5 / vec2(textureSize(SourceSampler, 0));
    vec3 sum = 0.25 * (textureLod(SourceSampler, texCoord - t, 0.0).rgb + textureLod(SourceSampler, texCoord + t, 0.0).rgb
        + textureLod(SourceSampler, texCoord + vec2(t.x, -t.y), 0.0).rgb + textureLod(SourceSampler, texCoord + vec2(-t.x, t.y), 0.0).rgb);
#endif
#ifdef APPLY
    sum *= Params.w;
    // Most of the screen has no glow at night: skip the blend there.
    if (max(sum.r, max(sum.g, sum.b)) < 2e-5) discard;
#endif
    fragColor = vec4(sum, 0.0);
}
