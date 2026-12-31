#version 330
#extension GL_ARB_separate_shader_objects : require

// A bright line with a dark rim, hidden by the world and the water, faded out around the crosshair.
layout(std140) uniform WindOverlay {
    mat4 ViewProj;
    vec4 Screen;
    vec4 Gui;
    vec4 Seg[2048];
};

uniform sampler2D DepthSampler;
uniform sampler2D WaterDepthSampler;

layout(location = 0) in vec2 place;
layout(location = 1) flat in float span;
layout(location = 2) flat in vec4 colour;
layout(location = 3) flat in vec2 widths;
layout(location = 0) out vec4 fragColor;

void main() {
    vec2 uv = gl_FragCoord.xy / Screen.xy;
    // Reverse Z: nearer is larger.
    if (gl_FragCoord.z < max(texture(DepthSampler, uv).r, texture(WaterDepthSampler, uv).r)) discard;
    float away = length(vec2(place.x - clamp(place.x, 0.0, span), place.y));
    // The core is held to a middle brightness, so that it stands out from a bright sky and from the night alike.
    float alpha = min(1.35 * colour.a, 1.0);
    float light = dot(colour.rgb, vec3(0.2126, 0.7152, 0.0722));
    if (away <= 0.5 * widths.x) fragColor = vec4(colour.rgb * min(0.9, 0.42 / light), alpha);
    else if (away <= 0.5 * widths.x + widths.y) fragColor = vec4(0.0, 0.0, 0.0, 0.7 * alpha);
    else discard;
    // Nothing within 12 GUI pixels of the screen's middle, all of it from 20 on.
    fragColor.a *= smoothstep(12.0, 20.0, length(gl_FragCoord.xy - 0.5 * Screen.xy) / Gui.x);
}
