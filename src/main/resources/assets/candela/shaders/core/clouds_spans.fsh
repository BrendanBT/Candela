#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:fog.glsl>
#ifdef CLOUD_PIXEL
#include <candela:cloud_span_colour.glsl>
#endif

layout(location = 0) in float vertexDistance;
layout(location = 1) in vec4 vertexColor;
#ifdef CLOUD_PIXEL
layout(location = 2) in vec3 cloudPos;
layout(location = 3) flat in vec3 cloudNormal;
layout(location = 4) in vec3 cloudShape;
layout(location = 5) flat in vec4 cloudTint;
#endif

layout(location = 0) out vec4 fragColor;

void main() {
    float alpha = vertexColor.a * (1.0 - linear_fog_value(vertexDistance, 0.5 * FogCloudsEnd, FogCloudsEnd));
    // What cannot be seen must not hide what is behind it; the depth pass discards the same.
    if (vertexColor.a < 0.004) discard;
    vec3 colour = vertexColor.rgb;
#ifdef CLOUD_PIXEL
    CloudPoint at = CloudPoint(cloudPos, cloudNormal, cloudShape.x, cloudShape.y, cloudShape.z);
    colour = span_cloud(at, cloud_light_face(cloudPos, cloudNormal), cloudTint);
#endif
    // The target is 8-bit and the colours are soft gradients: dither.
    float noise = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715)))) - 0.5;
    fragColor = vec4(colour + noise / 255.0, alpha);
}
