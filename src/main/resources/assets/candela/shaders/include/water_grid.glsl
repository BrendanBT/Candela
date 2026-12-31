// The block water grid: 16 water pixels per block, fixed to the world like the block textures. Snap a position before
// working anything out from it, and every screen pixel of one water pixel gets the same answer.

// position: camera relative. normal: of the face it lies on. origin: added to position, gives the world position.
// Returns the camera relative centre of the water pixel, still on the face's plane.
vec3 water_snap(vec3 position, vec3 normal, vec3 origin) {
    vec3 d = (floor((position + origin) * 16.0) + 0.5) / 16.0 - origin - position;
    vec3 a = abs(normal);
    if (a.y >= 0.5) d.y = -dot(normal.xz, d.xz) / normal.y;
    else if (a.x >= a.z) d.x = -dot(normal.yz, d.yz) / normal.x;
    else d.z = -dot(normal.xy, d.xy) / normal.z;
    return position + d;
}
