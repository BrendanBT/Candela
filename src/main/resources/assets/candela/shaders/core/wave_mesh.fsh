#version 330
#extension GL_ARB_separate_shader_objects : require

uniform sampler2D GameMaskSampler;

layout(location = 0) flat in vec3 tint;

layout(location = 0) out vec4 fragColor;

// The same data water_surface.fsh stores, for open water under the sky.
void main() {
    // The inside of a boat stays dry.
    if (gl_FragCoord.z <= texelFetch(GameMaskSampler, ivec2(gl_FragCoord.xy), 0).r) {
        discard;
    }
    fragColor = vec4(tint, float(64 | 15) / 255.0);
}
