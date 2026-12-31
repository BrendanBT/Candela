layout(std140, set = 0, binding = 1) uniform Rays {
    mat4 LastWorldToClip;   // previous frame
    vec4 CameraStep;        // xyz: how far the camera moved since the previous frame, w: frame number
    vec4 LampGrid;          // xyz: corner of the lamp grid, w: number of lamps
    vec4 History;           // x: 1 if the previous frame can be used, y: smoothing passes
};

ivec2 full_pixel_of(ivec2 traced, ivec2 size) {
    int scale = int(RayMore.z);
    return min(traced * scale + scale / 2, size - 1);
}
