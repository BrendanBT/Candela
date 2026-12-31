#ifndef CANDELA_TONE_GLSL
#define CANDELA_TONE_GLSL
// Color space conversion for linear HDR guides (DLSS Ray Reconstruction) and sRGB display output.
vec3 to_linear(vec3 srgb) {
    return pow(max(srgb, vec3(0.0)), vec3(2.2));
}

vec3 to_srgb(vec3 linear) {
    return pow(max(linear, vec3(0.0)), vec3(1.0 / 2.2));
}

vec3 expand(vec3 c) {
    return to_linear(c);
}

vec3 compress(vec3 c) {
    return to_srgb(c);
}
#endif
