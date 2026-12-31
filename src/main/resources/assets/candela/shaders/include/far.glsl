layout(std140) uniform Far {
    mat4 ViewProjection;
    vec4 MaskOrigin; // xy: camera in mask pixels, z: mask size, w: nearEdge in blocks
    vec4 Detail;     // x: distance at which cells become 2 blocks wide, yz: finest and coarsest level, w: grassRange
    vec4 GrassUv0;   // short_grass u0, v0, u1, v1
    vec4 GrassUv1;   // fern u0, v0, u1, v1
    vec4 GrassParams;// x: grassTintScale, y: radius in chunks of the test tint, 0 off
    vec4 Horizon;    // curved horizon, see horizon.glsl
};

#include <candela:horizon.glsl>

layout(push_constant) uniform Tile {
    vec4 Offset;     // xyz: tile position, w: packed bits (level, parent/child built, selfReady, parentReady)
    vec4 ChildReady; // readiness 0..1 of the 4 child tiles
};

const float TILE_CELLS = 64.0;
// Neighbouring levels blend over this much of a level, half on each side. Keep in sync with FarTerrain.java.
const float BLEND = 0.75;
