#version 330
#extension GL_ARB_separate_shader_objects : require

uniform sampler2D WaterDepthSampler;

layout(location = 0) in vec2 texCoord;

layout(location = 0) out vec4 fragColor;

// Tells the game to leave out water here, because Candela draws its own.
void main() {
    float depth = texelFetch(WaterDepthSampler, ivec2(gl_FragCoord.xy), 0).r;
    if (depth <= 0.0) {
        discard;
    }
    fragColor = vec4(depth * 1.00002 + 1e-7);
}
