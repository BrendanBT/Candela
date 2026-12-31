#version 330
#extension GL_ARB_separate_shader_objects : require

#include <candela:lighting.glsl>
#include <candela:material.glsl>

uniform sampler2D MaterialNormalSampler;
uniform sampler2D MaterialSpecularSampler;

// Runs behind the terrain vertex shader of either the game or Sodium.
#ifdef CANDELA_SODIUM
layout(location = 0) in vec4 vertexColor;
layout(location = 1) in vec2 texCoord;
uniform sampler2D u_BlockTex;
#define BLOCKS u_BlockTex
#else
layout(location = 2) in vec4 vertexColor;
layout(location = 3) in vec2 texCoord;
uniform sampler2D Sampler0;
#define BLOCKS Sampler0
#endif

layout(location = 0) out vec4 surfaceOut;
layout(location = 1) out vec4 albedoOut;

#ifdef CANDELA_PARALLAX
#include <candela:parallax.glsl>
#endif

vec4 fetch(sampler2D source, vec2 uv, int level) {
    ivec2 size = textureSize(source, level);
    return texelFetch(source, clamp(ivec2(uv * vec2(size)), ivec2(0), size - 1), level);
}

float dither() {
    return fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
}

void main() {
    vec2 size = vec2(textureSize(BLOCKS, 0));
    vec2 uvX = dFdx(texCoord);
    vec2 uvY = dFdy(texCoord);
    float footprint = max(dot(uvX * size, uvX * size), dot(uvY * size, uvY * size));
    int level = int(clamp(0.5 * log2(max(footprint, 1e-6)), 0.0, MaterialParams.x));

    // Rebuild the texture's axes on the surface from how position and texture coordinate change on screen.
    vec3 position = position_at(gl_FragCoord.xy / MaterialParams.yz, gl_FragCoord.z);
    vec3 posX = dFdx(position);
    vec3 posY = dFdy(position);
    vec3 normal = normalize(cross(posX, posY));
    normal = dot(normal, position) > 0.0 ? -normal : normal;
    vec3 geoNormal = normal;
    bool slanted = max(abs(normal.x), max(abs(normal.y), abs(normal.z))) < 0.95;
    float vMax = max(vertexColor.r, max(vertexColor.g, vertexColor.b));
    float vMin = min(vertexColor.r, min(vertexColor.g, vertexColor.b));
    float axisShade = slanted ? 1.0 : geoNormal.y > 0.5 ? 1.0 : geoNormal.y < -0.5 ? 0.5 : abs(geoNormal.z) > 0.5 ? 0.8 : 0.6;
    vec3 surfaceTint = (vMax - vMin) < 0.008 ? vec3(1.0) : clamp(vertexColor.rgb / max(axisShade, 0.5), 0.0, 1.0);
    vec3 perpX = cross(normal, posX);
    vec3 perpY = cross(posY, normal);
    vec3 tangent = perpY * uvX.x + perpX * uvY.x;
    vec3 bitangent = perpY * uvX.y + perpX * uvY.y;
    float scale = max(dot(tangent, tangent), dot(bitangent, bitangent));

    vec2 uv = texCoord;
    vec4 color = fetch(BLOCKS, uv, level);
    #ifdef ALPHA_CUTOUT
    if (color.a < ALPHA_CUTOUT) discard;
    #endif
    #ifdef CANDELA_PARALLAX
    originalOut = vec4(0.0);
    float det = dot(perpY, posX);
    if (!slanted && abs(det) > 1e-10 && color.a > 0.99) {
        float shadow;
        vec2 displaced = parallax_uv(position, normal, tangent / det, bitangent / det, size, level, shadow);
        if (displaced != texCoord || shadow > 0.0) {
            vec4 shifted = fetch(BLOCKS, displaced, level);
            if (shifted.a > 0.99) {
                vec4 original = fetch(MaterialNormalSampler, texCoord, level);
                originalOut = vec4(color.rgb * surfaceTint * mix(1.0, original.b, 0.8), (1.0 + 254.0 * shadow) / 255.0);
                color = shifted;
                uv = displaced;
            }
        }
    }
    #endif
    // RT needs geometry and albedo even when the player disabled LabPBR.
    vec4 bump = TorchCounts.z > 0.0 ? fetch(MaterialNormalSampler, uv, level) : vec4(128.0 / 255.0, 128.0 / 255.0, 1.0, 1.0);
    vec4 specular = TorchCounts.z > 0.0 ? fetch(MaterialSpecularSampler, uv, level) : vec4(0.0);

    vec3 local;
    local.xy = bump.xy * (255.0 / 127.0) - (128.0 / 127.0);
    local.z = sqrt(max(1.0 - dot(local.xy, local.xy), 0.0));
    // Bumps on slanted geometry, mostly plants, only read as noise.
    if (scale > 0.0 && !slanted) {
        float inverseScale = inversesqrt(scale);
        // LabPBR normals point down the texture for positive green, which matches increasing V.
        normal = normalize(tangent * inverseScale * local.x + bitangent * inverseScale * local.y + normal * max(local.z, 0.05));
    }

    int daylight = int(clamp(vertexColor.a, 0.0, 1.0) * 15.0 + dither());
    int glow = int(specular.a * (255.0 / 254.0) * 7.0 + 0.5);
    surfaceOut = vec4(octahedral_encode(normal), (1.0 + specular.r * 254.0) / 255.0, specular.g);
    albedoOut = vec4(color.rgb * surfaceTint * mix(1.0, bump.b, 0.8), float(min(daylight, 15) << 4 | (slanted ? 8 : 0) | min(glow, 7)) / 255.0);
}
