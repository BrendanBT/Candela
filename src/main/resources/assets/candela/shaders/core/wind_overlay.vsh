#version 330
#extension GL_ARB_separate_shader_objects : require

// Six vertices for each line of debug/WindOverlay.java: a quad around it, wide enough for its dark rim.
layout(std140) uniform WindOverlay {
    mat4 ViewProj;    // camera relative to clip, without the upscaler's shift
    vec4 Screen;      // width, height, pixels per block at distance 1, height / 1080
    vec4 Gui;         // GUI scale
    vec4 Seg[2048];   // end a and colour, end b and alpha (plus 2 for marks)
};

layout(location = 0) out vec2 place;                  // along and across the line, pixels
layout(location = 1) flat out float span;             // length, pixels
layout(location = 2) flat out vec4 colour;
layout(location = 3) flat out vec2 widths;            // core and rim, pixels

const float NEAR = 0.05;

void main() {
    int id = gl_VertexIndex / 6;
    int corner = gl_VertexIndex % 6;
    vec4 from = Seg[2 * id];
    vec4 to = Seg[2 * id + 1];
    bool mark = to.w >= 2.0;
    bool dot_mark = from.xyz == to.xyz;
    int rgb = int(from.w);
    colour = vec4(vec3((rgb >> 16) & 255, (rgb >> 8) & 255, rgb & 255) / 255.0, mark ? to.w - 2.0 : to.w);
    place = vec2(0.0);
    span = 0.0;
    widths = vec2(0.0);
    vec4 a = ViewProj * vec4(from.xyz, 1.0);
    vec4 b = ViewProj * vec4(to.xyz, 1.0);
    if (a.w < NEAR && b.w < NEAR) {
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        return;
    }
    if (a.w < NEAR) a = mix(a, b, (NEAR - a.w) / (b.w - a.w));
    else if (b.w < NEAR) b = mix(b, a, (NEAR - b.w) / (a.w - b.w));
    float scaled = Screen.z / (0.5 * (a.w + b.w));
    float core = dot_mark ? 6.0 : mark ? clamp(0.05 * scaled, 2.5, 5.0) : clamp(0.03 * scaled, 2.0, 4.0);
    float rim = max(1.0, Screen.w);
    float reach = 0.5 * core + rim;
    vec2 pa = (a.xy / a.w * 0.5 + 0.5) * Screen.xy;
    vec2 pb = (b.xy / b.w * 0.5 + 0.5) * Screen.xy;
    span = length(pb - pa);
    vec2 along = span > 0.0001 ? (pb - pa) / span : vec2(1.0, 0.0);
    // Two triangles: start left, start right, end left; end left, start right, end right.
    bool at_end = corner == 2 || corner == 3 || corner == 5;
    float side = corner == 1 || corner == 4 || corner == 5 ? 1.0 : -1.0;
    place = vec2(at_end ? span + reach : -reach, side * reach);
    widths = vec2(core, rim);
    vec2 pixel = pa + along * place.x + vec2(-along.y, along.x) * place.y;
    gl_Position = vec4(pixel / Screen.xy * 2.0 - 1.0, at_end ? b.z / b.w : a.z / a.w, 1.0);
}
