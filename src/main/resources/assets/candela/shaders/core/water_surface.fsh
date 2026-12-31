#version 330
#extension GL_ARB_separate_shader_objects : require

// Runs behind the terrain vertex shader of either the game or Sodium. Keeps only water and stores its tint and light.
#ifdef CANDELA_SODIUM
layout(location = 0) in vec4 vertexColor;
layout(location = 1) in vec2 texCoord;
#else
layout(location = 2) in vec4 vertexColor;
layout(location = 3) in vec2 texCoord;
#endif

layout(std140) uniform WaterSprites {
    vec4 Sprites[3]; // still, flowing, against glass. xy: lowest, zw: highest texture coordinate
};

uniform sampler2D GameMaskSampler;

layout(location = 0) out vec4 fragColor;

bool on(vec4 sprite) {
    return all(greaterThanEqual(texCoord, sprite.xy)) && all(lessThanEqual(texCoord, sprite.zw));
}

void main() {
    bool flowing = on(Sprites[1]);
    if (!flowing && !on(Sprites[0]) && !on(Sprites[2])) {
        discard;
    }
    // The inside of a boat stays dry.
    if (gl_FragCoord.z <= texelFetch(GameMaskSampler, ivec2(gl_FragCoord.xy), 0).r) {
        discard;
    }
    int daylight = int(clamp(vertexColor.a, 0.0, 1.0) * 15.0 + 0.5);
    fragColor = vec4(vertexColor.rgb, float(64 | (flowing ? 32 : 0) | daylight) / 255.0);
}
