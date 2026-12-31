// The end of every particle element's vertex shader: a speck keeps its size in the world or is left out whole.
#ifndef CANDELA_PARTICLE_MAIN_GLSL
#define CANDELA_PARTICLE_MAIN_GLSL
layout(location = 0) out vec3 quad_spot;
layout(location = 1) out vec2 quad_place;
layout(location = 2) flat out ivec4 quad_rect;
layout(location = 3) flat out ivec2 quad_drawn;
layout(location = 4) flat out vec3 quad_tint;
layout(location = 5) flat out vec3 quad_light;
layout(location = 6) flat out int quad_sheet;

bool speck_dropped(int i, Speck s, ivec2 drawn, float w) {
    #ifdef VEIL_PASS
    const bool veil_pass = true;
    #else
    const bool veil_pass = false;
    #endif
    if (!s.shown || !(w > 0.05) || min(s.rect.z, s.rect.w) < 1) return true;
    if (min(drawn.x, drawn.y) < 1 || max(drawn.x, drawn.y) > 16) return true;
    if ((s.veil && Head.y < 1.0) != veil_pass) return true;
    // By distance and not by depth, so turning the head drops nothing.
    float away = length(s.at);
    if (away > min(Head.z, Edge) * (1.0 - 0.2 * rnd(i, 100))) return true;
    float share = float(max(drawn.x, drawn.y)) * Head.x * View.y / away;
    return share > mix(1.0 / 7.0, 1.0 / 10.0, rnd(i, 101)) || share * View.z < 1.0 + rnd(i, 102);
}

void main() {
    int i = gl_VertexIndex / 6;
    int v = gl_VertexIndex % 6;
    Speck s = Speck(vec3(0.0), ivec4(0), ivec2(0), vec3(1.0), 0, 0.0, false, false);
    speck(i, s);
    ivec2 drawn = s.sheet == 0 || s.size == ivec2(0) ? s.rect.zw : s.size;
    float w = (WorldToClip * vec4(s.at, 1.0)).w;
    quad_spot = s.at;
    quad_place = vec2(0.0);
    quad_rect = s.rect;
    quad_drawn = drawn;
    quad_tint = s.tint;
    quad_light = vec3(0.0);
    quad_sheet = s.sheet;
    if (speck_dropped(i, s, drawn, w)) {
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        return;
    }
    quad_light = particle_light(s.at);
    vec2 corner = vec2(v == 0 || v == 3 || v == 5 ? -1.0 : 1.0, v == 0 || v == 1 || v == 3 ? -1.0 : 1.0);
    quad_place = vec2(0.5 + 0.5 * corner.x, 0.5 - 0.5 * corner.y) * vec2(drawn);
    // At least one drawn pixel each way.
    vec2 offset = corner * max(vec2(drawn) * Head.x * 0.5, vec2(0.5 * w / (View.y * View.w)));
    if (s.sheet == 1) offset = mat2(cos(s.roll), sin(s.roll), -sin(s.roll), cos(s.roll)) * offset;
    quad_spot = s.at + transpose(mat3(ViewRotation)) * vec3(offset, 0.0);
    gl_Position = WorldToClip * vec4(quad_spot, 1.0);
}
#endif
