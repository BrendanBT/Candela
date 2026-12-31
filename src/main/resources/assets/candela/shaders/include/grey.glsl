#include <minecraft:dynamictransforms.glsl>

uniform sampler2D Sampler0;
layout(location = 0) in vec2 texCoord0;
layout(location = 1) in vec4 vertexColor;
layout(location = 0) out vec4 fragColor;

void main() {
    vec4 c = texture(Sampler0, texCoord0);
    if (c.a * vertexColor.a == 0.0) discard;
    float hi = max(c.r, max(c.g, c.b));
    float lo = min(c.r, min(c.g, c.b));
    // Preserve color-coded icons, white focus outlines and the bevels of slots.
    float neutral = 1.0 - smoothstep(0.025, 0.095, hi - lo);
    float shade = 0.38 + 0.14 * smoothstep(0.65, 0.93, hi);
#ifdef CONTAINER
    shade += 0.08 * smoothstep(0.93, 1.0, hi);
#else
    shade += 0.48 * smoothstep(0.93, 1.0, hi);
#endif
    c.rgb *= mix(1.0, shade, neutral);
    fragColor = c * vertexColor * ColorModulator;
}
