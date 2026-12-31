#ifndef CANDELA_CLOUD_SHADE_GLSL
#define CANDELA_CLOUD_SHADE_GLSL
// How much of the sun gets through the clouds. CloudShade.java makes the map and the values.
// Define CLOUD_SHADE_DECLARED to declare the block and sampler yourself (a compute shader with its own bindings).
#ifndef CLOUD_SHADE_DECLARED
layout(std140) uniform CloudShade {
    vec4 CloudShadePlace; // xy: the camera on the map, in blocks. z: one over the map's width. w: average share.
    vec4 CloudShadeSun;   // xy: towards the sun (it moves in the x-y plane). z: camera height. w: usual cloud height.
    vec4 CloudShadeLight; // x: how much clouds count now, 0 at Low, Medium, night and rain. y: steps of the far rays.
};
uniform sampler2D CloudShadeSampler; // r: share of sun. g: height of the cloud stopping it.
#endif

// p: a world position relative to the camera, world axes. 1 is full sun, about 0.35 under thick cloud.
float cloud_share(vec3 p) {
    float y = CloudShadeSun.z + p.y;
    float lean = CloudShadeSun.x / max(CloudShadeSun.y, 0.15);
    vec2 at = p.xz + CloudShadePlace.xy;
    // The squares lie in the plane of the usual height, each cloud moved there along the sun.
    vec2 uv = (at + vec2(lean * max(CloudShadeSun.w - y, 0.0), 0.0)) * CloudShadePlace.z;
    float rise = textureLod(CloudShadeSampler, uv, 0.0).g * 1020.0 - 64.0 - y;
    if (rise <= 0.0) return 1.0;
    float inside = 1.0 - smoothstep(0.45, 0.5, max(abs(uv.x - 0.5), abs(uv.y - 0.5)));
    float near = inside * smoothstep(0.02, 0.12, CloudShadeSun.y);
    float share = mix(CloudShadePlace.w, textureLod(CloudShadeSampler, uv, 0.0).r, near);
    return mix(1.0, share, min(rise / 16.0, 1.0));
}

// The same, weighted by how much clouds count now. Without a map this is 1.
float cloud_shade(vec3 p) {
    return CloudShadeLight.x <= 0.0 ? 1.0 : mix(1.0, cloud_share(p), CloudShadeLight.x);
}

// What the clouds round about let through: a wide blur of the map.
float cloud_around(vec3 p) {
    float lean = CloudShadeSun.x / max(CloudShadeSun.y, 0.15);
    vec2 uv = (p.xz + CloudShadePlace.xy + vec2(lean * max(CloudShadeSun.w - CloudShadeSun.z - p.y, 0.0), 0.0)) * CloudShadePlace.z;
    float wide = 224.0 * CloudShadePlace.z;
    float sum = 0.0;
    for (int i = 0; i < 4; i++) {
        vec2 side = vec2((i & 1) == 0 ? 1.0 : -1.0, (i & 2) == 0 ? 1.0 : -1.0);
        sum += textureLod(CloudShadeSampler, uv + side * wide, 0.0).r + textureLod(CloudShadeSampler, uv + side.yx * wide * vec2(2.3, 0.4), 0.0).r;
    }
    float inside = 1.0 - smoothstep(0.3, 0.5, max(abs(uv.x - 0.5), abs(uv.y - 0.5)));
    return mix(CloudShadePlace.w, sum / 8.0, inside);
}
#endif
