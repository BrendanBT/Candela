#version 330
#extension GL_ARB_separate_shader_objects : require
#include <candela:lighting.glsl>
#include <candela:surf.glsl>

uniform sampler2D DepthSampler;

layout(location = 0) in vec2 corner;
layout(location = 1) in vec3 centre;
layout(location = 2) flat in float strength;

layout(location = 0) out vec4 fragColor;

void main() {
    float soft = max(1.0 - dot(corner, corner), 0.0);
    float depth = texelFetch(DepthSampler, ivec2(gl_FragCoord.xy), 0).r;
    // Land, boats and mobs in front hide it.
    if (gl_FragCoord.z < depth) {
        discard;
    }
    vec3 color = min(vec3(0.85) * (AmbientColor.rgb * 0.7 + LightColorPhase.rgb * 0.4) * SurfSky.y, vec3(1.0));
    fragColor = vec4(color, soft * strength * 0.6);
}
