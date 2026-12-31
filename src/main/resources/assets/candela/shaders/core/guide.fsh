#version 330
#extension GL_ARB_separate_shader_objects : require

// The extra pictures DLSS, FSR and XeSS ask for, one per variant of this shader.
#include <candela:upscale.glsl>
#include <candela:tone.glsl>
#include <candela:material.glsl>

uniform sampler2D SceneSampler;
uniform sampler2D DepthSampler;
uniform sampler2D SurfaceSampler;
uniform sampler2D AlbedoSampler;

layout(location = 0) in vec2 texCoord;

layout(location = 0) out vec4 fragColor;

void main() {
    ivec2 p = ivec2(gl_FragCoord.xy);
    vec2 texCoord = texCoord;
    #ifdef FLIPPED
    p.y = textureSize(SceneSampler, 0).y - 1 - p.y;
    texCoord.y = 1.0 - texCoord.y;
    #endif
    #if defined(DEPTH)
    fragColor = vec4(texelFetch(DepthSampler, p, 0).r, 0.0, 0.0, 1.0);
    #elif defined(COPY)
    fragColor = vec4(texelFetch(SceneSampler, p, 0).rgb, 1.0);
    #elif defined(MOTION)
    // Where this pixel was in the last frame, in small pixels. Only the camera moves things so far.
    float depth = max(texelFetch(DepthSampler, p, 0).r, 1e-7);
    #ifndef RENDERPEARL_DEPTH_IS_ZERO_TO_ONE
    depth = depth * 2.0 - 1.0;
    #endif
    vec2 at = texCoord - Jitter.xy / Sizes.xy;
    vec4 world = ClipToWorld * vec4(at * 2.0 - 1.0, depth, 1.0);
    vec4 clip = LastWorldToClip * vec4(world.xyz / world.w + CameraStep.xyz, 1.0);
    vec2 before = clip.w > 0.0 ? clip.xy / clip.w * 0.5 + 0.5 : at;
    fragColor = vec4((before - at) * Sizes.xy * CameraStep.w, 0.0, 1.0);
    #ifdef FLIPPED
    fragColor.y = -fragColor.y;
    #endif
    #else
    Material material = material_unpack(texelFetch(SurfaceSampler, p, 0), texelFetch(AlbedoSampler, p, 0));
    vec3 color = expand(texelFetch(SceneSampler, p, 0).rgb);
    float gloss = specular_weight(material);
    bool metal = is_metal(material);
    #if defined(LINEAR)
    fragColor = vec4(color, 1.0);
    #elif defined(DIFFUSE)
    fragColor = vec4(!material.present ? min(color, 1.0) : material.albedo * (metal ? 1.0 - gloss : 1.0), 1.0);
    #elif defined(SPECULAR)
    fragColor = vec4(gloss * (metal ? material.albedo : vec3(material.reflectance)), 1.0);
    #else
    fragColor = material.present ? vec4(material.normal, 1.0 - gloss) : vec4(0.0, 1.0, 0.0, 1.0);
    #endif
    #endif
}
