layout(std140) uniform Upscale {
    mat4 ClipToWorld;       // full size picture to camera-relative position
    mat4 LastWorldToClip;   // previous frame
    vec4 CameraStep;        // xyz: how far the camera moved, w: 1 if there is a previous frame
    vec4 Sizes;             // xy: small picture, zw: full size
    vec4 Jitter;            // xy: shift in small pixels, z: sharpness, w: 1 if the picture still has to go through the tone curve
    vec4 Lens; // vignette, grain, radial dispersion, grain seed
};
