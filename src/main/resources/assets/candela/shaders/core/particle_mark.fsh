#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <candela:material.glsl>

uniform sampler2D Sampler0;

layout(location = 0) in vec2 uv;
layout(location = 1) in vec4 tint;
layout(location = 2) flat in ivec2 light;

layout(location = 0) out vec4 surfaceOut;
layout(location = 1) out vec4 albedoOut;
#ifdef CANDELA_PARALLAX
layout(location = 2) out vec4 originalOut;
#endif

float dither() {
    return fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
}

void main() {
    vec4 color = texture(Sampler0, uv) * tint * ColorModulator;
    // Same cut as the game's particle.fsh, or the background gets marked.
    if (color.a < 0.1) discard;
    // Emissive particles stay as the game drew them.
    if ((light.x & 1) != 0 || light.x >= 240) discard;

    float sky = float(light.y) / 16.0;
    float block = float(light.x) / 16.0;
    float day = sky * sky;
    float share = day / (day + block * block + 0.5);
    int daylight = min(int(share * 15.0 + dither()), 15);
    // Present, not smooth, facing up, and slanted like a plant.
    surfaceOut = vec4(octahedral_encode(vec3(0.0, 1.0, 0.0)), 1.0 / 255.0, 0.0);
    albedoOut = vec4(color.rgb, float(daylight << 4 | 8) / 255.0);
#ifdef CANDELA_PARALLAX
    originalOut = vec4(0.0);
#endif
}
