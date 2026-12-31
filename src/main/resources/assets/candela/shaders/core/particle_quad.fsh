#version 330
#extension GL_ARB_separate_shader_objects : require
#include <candela:lighting.glsl>
#include <candela:tone.glsl>

// The specks of all particle elements: hard texels, each speck lit once, in its vertex shader.
layout(std140) uniform ElementHead {
    vec4 Head;
    ivec4 Counts;
};
uniform sampler2D DepthSampler;
uniform sampler2D WaterDepthSampler;
uniform sampler2D SheetSampler;
uniform sampler2D GameSheet;
uniform sampler2D BlockSheet;

layout(location = 0) in vec3 quad_spot;
layout(location = 1) in vec2 quad_place;
layout(location = 2) flat in ivec4 quad_rect;
layout(location = 3) flat in ivec2 quad_drawn;
layout(location = 4) flat in vec3 quad_tint;
layout(location = 5) flat in vec3 quad_light;
layout(location = 6) flat in int quad_sheet;
layout(location = 0) out vec4 fragColor;

void main() {
    ivec2 cell = clamp(ivec2(floor(quad_place)), ivec2(0), quad_drawn - 1);
    ivec2 at = quad_rect.xy + ivec2((vec2(cell) + 0.5) * vec2(quad_rect.zw) / vec2(quad_drawn));
    vec4 texel = quad_sheet == 0 ? texelFetch(SheetSampler, at, 0) : quad_sheet == 1 ? texelFetch(GameSheet, at, 0) : texelFetch(BlockSheet, at, 0);
    if (texel.a < 0.5) discard;
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    float depth = texelFetch(DepthSampler, pixel, 0).r;
    if (Water.y > 0.0) depth = max(depth, texelFetch(WaterDepthSampler, pixel, 0).r);
    if (depth > 0.0 && length(position_at(gl_FragCoord.xy / vec2(textureSize(DepthSampler, 0)), depth)) <= length(quad_spot)) discard;
    vec3 color = to_linear(texel.rgb * quad_tint) * quad_light;
    #ifdef VEIL_PASS
    float alpha = Head.y;
    #else
    float alpha = 1.0;
    #endif
    fragColor = vec4(Display.x > 0.5 ? color : to_srgb(color), alpha);
}
