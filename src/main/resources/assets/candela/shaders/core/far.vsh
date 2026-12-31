#version 330
#extension GL_ARB_separate_shader_objects : require

#include <candela:far.glsl>

uniform sampler2D LightmapSampler;

layout(location = 0) in ivec4 Position; // y in eighths of a block (or 1/16 blocks for grass), w: facing or packed grass uv/height
layout(location = 1) in vec4 Color;

layout(location = 0) out vec4 surfaceColor;
layout(location = 1) out vec3 relative;
layout(location = 2) out vec2 maskPosition;
layout(location = 3) out vec3 local;
layout(location = 4) out vec2 grassUv;

// Up, north, south, west, east, down. The same shading the game gives its blocks.
const float SHADE[6] = float[](1.0, 0.8, 0.8, 0.6, 0.6, 0.5);
const vec2 INWARD[6] = vec2[](vec2(0.0), vec2(0.0, 0.5), vec2(0.0, -0.5), vec2(0.5, 0.0), vec2(-0.5, 0.0), vec2(0.0));

void main() {
    vec3 skyLight = texelFetch(LightmapSampler, ivec2(0, 15), 0).rgb;
    #ifdef GRASS
    local = vec3(Position.xyz) * 0.0625;
    relative = local + Offset.xyz;
    float dist = length(relative);
    float selfReady = float((floatBitsToInt(Offset.w) >> 8) & 255) / 255.0;
    float fade = (1.0 - smoothstep(Detail.w * 0.62, Detail.w, dist)) * selfReady;
    int w = Position.w;
    int u = w & 1;
    int v = (w >> 1) & 1;
    int variant = (w >> 2) & 1;
    float bladeHeight = float((w >> 3) & 255) / 32.0;
    if (fade <= 0.001) {
        local = vec3(0.0);
        relative = Offset.xyz;
    } else if (v > 0) {
        local.y += bladeHeight * fade;
        relative.y += bladeHeight * fade;
    }
    vec4 uvRect = variant == 0 ? GrassUv0 : GrassUv1;
    grassUv = vec2(mix(uvRect.x, uvRect.z, float(u)), mix(uvRect.w, uvRect.y, float(v)));
    float push = 2.0 * (1.0 - smoothstep(MaskOrigin.w * 1.15, MaskOrigin.w * 1.65, max(dist, 1.0)));
    vec3 drawn = relative * (1.0 + push / max(dist, 1.0));
    drawn.y -= horizon_drop(length(relative.xz), Horizon);
    gl_Position = ViewProjection * vec4(drawn, 1.0);
    surfaceColor = vec4(Color.rgb * mix(0.78, 1.04, float(v)) * skyLight, 1.0);
    maskPosition = relative.xz / 16.0 + MaskOrigin.xy;
    #else
    local = vec3(Position.xyz) * vec3(1.0, 0.125, 1.0);
    relative = local + Offset.xyz;
    float dist = max(length(relative), 1.0);
    // Smoothly decay the near depth push so tiles never snap when crossing nearEdge.
    float push = 2.0 * (1.0 - smoothstep(MaskOrigin.w * 1.15, MaskOrigin.w * 1.65, dist));
    vec3 drawn = relative * (1.0 + push / dist);
    drawn.y -= horizon_drop(length(relative.xz), Horizon);
    gl_Position = ViewProjection * vec4(drawn, 1.0);
    // Full daylight, no block light: follows time of day, weather and night vision.
    surfaceColor = vec4(Color.rgb * SHADE[Position.w] * skyLight, Color.a);
    // Walls sit exactly between two chunks. Count them as part of the block they belong to.
    maskPosition = (relative.xz + INWARD[Position.w]) / 16.0 + MaskOrigin.xy;
    grassUv = vec2(0.0);
    #endif
}
