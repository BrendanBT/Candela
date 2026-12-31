#version 330
#extension GL_ARB_separate_shader_objects : require
#include <candela:surf.glsl>

// A grid around the camera over open water, raised by the long waves. No vertex buffer: fine cells out to 24 blocks
// (half a block, or a quarter at Extreme), one-block cells to 64. It only ever rises from the flat water, so the flat
// surface below closes every gap.

uniform sampler2D ShoreTint;

layout(location = 0) flat out vec3 tint;

void main() {
    int near = SurfSea.w > 3.5 ? 192 : 96;
    int index = gl_VertexIndex / 6;
    int corner = gl_VertexIndex % 6;
    const ivec2 corners[6] = ivec2[6](ivec2(0), ivec2(1, 0), ivec2(1), ivec2(0), ivec2(1), ivec2(0, 1));
    bool fine = index < near * near;
    int side = fine ? near : 128;
    int i = fine ? index : index - near * near;
    float size = fine ? 48.0 / float(near) : 1.0;
    // Snapped to whole blocks of the world, so that the grid does not swim.
    vec2 base = floor(SurfEye.xy) - SurfEye.xy;
    vec2 low = base + vec2(ivec2(i % side, i / side)) * size - float(side) * size * 0.5;
    vec2 middle = low + 0.5 * size;
    bool inner = max(abs(middle.x - base.x), abs(middle.y - base.y)) < 24.0;
    Shore column = shore_at(middle);
    gl_Position = vec4(0.0, 0.0, -1.0, 1.0);
    tint = vec3(0.0);
    if ((!fine && inner) || column.open <= 0.001 || column.surface < -9000.0 || column.dist < 0.4) return;
    vec2 position = low + vec2(corners[corner]) * size;
    Shore shore = shore_at(position);
    shore.surface = column.surface;
    float height = surf_height(position, shore);
    gl_Position = SurfClip * vec4(position.x, column.surface + height + 0.002, position.y, 1.0);
    tint = texelFetch(ShoreTint, ivec2(floor(middle - SurfGrid.xy)), 0).rgb;
}
