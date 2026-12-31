#version 330
#extension GL_ARB_separate_shader_objects : require

// The sky itself, where the game draws its disc: sun, moon, stars and clouds go over it as ever.
layout(std140) uniform SkyDraw {
    mat4 SkyClipToWorld;
};
#include <candela:sky_light.glsl>

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

void main() {
    vec4 world = SkyClipToWorld * vec4(texCoord * 2.0 - 1.0, 0.5, 1.0);
    vec3 colour = pow(sky_radiance(normalize(world.xyz / world.w)), vec3(1.0 / 2.2));
    // A still pattern of less than one step, so the gradient shows no bands.
    float noise = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
    fragColor = vec4(colour + (noise - 0.5) / 255.0, 1.0);
}
