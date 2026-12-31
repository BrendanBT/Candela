#version 330
#extension GL_ARB_separate_shader_objects : require

// The simulated clouds (SpanMesher's vertices). CLOUD_PIXEL: lit per pixel. CLOUD_DEPTH: opacity only.
#include <minecraft:fog.glsl>

#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>

layout(std140) uniform CloudLayer {
    vec4 CloudColor;   // only the alpha is used; the colours are made here
    vec4 CloudOffset;  // xyz: the mesh relative to the camera. w: times the game's cloud range.
    vec4 CloudLean;    // x: world height that mesh height 0 is at. z: eye in cloud. w: keyframe blend.
    vec4 CloudDeck;    // x: blocks above the low deck. y: horizontal reach, 0 for the low deck. zw: the mesh's world place, wrapped.
    vec4 CloudSun;     // xyz: towards the sun, y below zero after sunset. w: moon fullness.
    vec4 CloudWeather; // x: rain. y: thunder. z: edge glow. w: own shadow.
    vec4 CloudSky;     // rgb: the game's sky colour. w: 1 for the test of the clouds' own colour
};

layout(location = 0) in vec3 Position;
// r: face (low 3 bits), rain (5). g: optical depth times 16. b: cloud above in blocks. a: height in the cloud.
layout(location = 1) in vec4 Color;

#if defined(CLOUD_PIXEL) && !defined(CLOUD_DEPTH)
#define PIXEL
#endif
#ifndef CLOUD_DEPTH
#include <candela:cloud_span_colour.glsl>
#endif

layout(location = 0) out float vertexDistance;
layout(location = 1) out vec4 vertexColor; // lit per pixel: rgb are unused
#ifdef PIXEL
layout(location = 2) out vec3 cloudPos;
layout(location = 3) flat out vec3 cloudNormal;
layout(location = 4) out vec3 cloudShape; // world height, up, thickness
layout(location = 5) flat out vec4 cloudTint;
#endif

void main() {
    ivec4 data = ivec4(Color * 255.0 + 0.5);
    int across = int(Position.x), heights = int(Position.y), alphas = int(Position.z);
    float blend = CloudLean.w;
    vec3 local = vec3(float(across % 1024) * 12.0, mix(float(heights % 4096), float(heights / 4096), blend) * 0.5 - 256.0,
        float(across / 1024) * 12.0);
    vec3 pos = local + CloudOffset.xyz;
    gl_Position = ProjMat * ModelViewMat * vec4(pos, 1.0);
    // Height must not fog the upper decks away.
    vertexDistance = (CloudDeck.x > 0.0 ? length(pos.xz) : fog_spherical_distance(pos)) / CloudOffset.w;

    float opacity = mix(float(alphas % 256), float(alphas / 256), blend) / 255.0;
    // In cloud there are no walls to see: what is near fades out and the fog takes over.
    float alpha = CloudColor.a * opacity * (1.0 - smoothstep(0.15, 0.75, CloudLean.z));
    // The upper decks fade out towards their own edge.
    if (CloudDeck.y > 0.0) alpha *= 1.0 - smoothstep(0.65, 1.0, length(pos.xz) / CloudDeck.y);
    vertexColor = vec4(0.0, 0.0, 0.0, alpha);
#ifndef CLOUD_DEPTH
    int face = data.r & 7;
    CloudPoint at;
    at.p = pos;
    at.normal = face == 0 ? vec3(0.0, -1.0, 0.0) : face == 2 ? vec3(0.0, 0.0, -1.0) : face == 3 ? vec3(0.0, 0.0, 1.0)
        : face == 4 ? vec3(-1.0, 0.0, 0.0) : face == 5 ? vec3(1.0, 0.0, 0.0) : vec3(0.0, 1.0, 0.0);
    at.height = CloudLean.x + local.y;
    at.up = Color.a;
    // How thick to light: from the water the column holds. 0 a wisp or frayed edge, near 1 a storm.
    at.thickness = 1.0 - exp(-float(data.g) / 16.0 / 4.0);
    // By day a cloud's body covers more of the sky, so that its own colour shows; wisps and edges stay see-through.
    float solid = 1.0 - (1.0 - opacity) * (1.0 - opacity);
    float body = solid / max(CloudColor.a * opacity, 0.001);
    vertexColor.a *= mix(1.0, body, cl_noon(CloudLightDir.y, CloudLightDir.w > 0.5));
    if (CloudSky.w > 0.5) {
        vertexColor.a = step(0.999, opacity);
        vertexDistance = 0.0;
        // Near enough that no haze of the horizon's colour is mixed in; the direction stays.
        at.p *= min(1.0, 400.0 / max(length(at.p.xz), 1.0));
    }
    vec4 tint = vec4((local.xz + CloudDeck.zw) * (6.2831853 / 4096.0), float(data.r >> 3) / 31.0, CloudDeck.x);
#ifdef PIXEL
    cloudPos = pos;
    cloudNormal = at.normal;
    cloudShape = vec3(at.height, at.up, at.thickness);
    cloudTint = tint;
#else
    vertexColor.rgb = span_cloud(at, cloud_light_face(pos, at.normal), tint);
#endif
#endif
}
