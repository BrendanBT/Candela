// The light on a particle element's speck.
#ifndef CANDELA_PARTICLE_LIGHT_GLSL
#define CANDELA_PARTICLE_LIGHT_GLSL
// p: blocks from the camera. Linear. For now the light at the camera, without shadow or cloud.
vec3 particle_light(vec3 p) {
    if (Particles.y <= 0.5) return vec3(1.0);
    return vec3(0.05) + Plain.x * vec3(0.8, 0.68, 0.52) + Plain.y * (0.28 * AmbientColor.rgb + 0.6 * LightColorPhase.rgb);
}
#endif
