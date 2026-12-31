uniform sampler2D DepthSampler;

vec2 pixel_uv(ivec2 pixel) {
    return (vec2(pixel) + 0.5) / vec2(textureSize(DepthSampler, 0));
}

vec3 pixel_position(ivec2 pixel, float depth) {
    return position_at(pixel_uv(pixel), depth);
}

// How far, in blocks, a pixel is away from both its neighbours. 0 on surfaces, also slanted ones, and along their edges.
float alone(float before, float depth, float after, float distance) {
    return min(abs(before + after - 2.0 * depth), min(abs(before - depth), abs(after - depth))) / max(depth, 1e-7) * distance;
}

// 'solid' is 0 for blades of grass and the like, which are too thin on screen to have a direction.
// Uses whichever neighbour on each axis is on the same surface, so block edges stay sharp.
vec3 surface_normal(ivec2 p, vec3 position, float depth, out float solid) {
    ivec2 last = textureSize(DepthSampler, 0) - 1;
    ivec2 left = max(p - ivec2(1, 0), ivec2(0));
    ivec2 right = min(p + ivec2(1, 0), last);
    ivec2 down = max(p - ivec2(0, 1), ivec2(0));
    ivec2 up = min(p + ivec2(0, 1), last);
    float l = texelFetch(DepthSampler, left, 0).r;
    float r = texelFetch(DepthSampler, right, 0).r;
    float d = texelFetch(DepthSampler, down, 0).r;
    float u = texelFetch(DepthSampler, up, 0).r;
    float distance = length(position);
    solid = 1.0 - smoothstep(0.1, 0.4, max(alone(l, depth, r, distance), alone(d, depth, u, distance)));
    // At the rim of the picture there is only one neighbour. Comparing a pixel with itself gives no direction at all.
    vec3 dx = p.x > 0 && (p.x == last.x || abs(l - depth) < abs(r - depth)) ? position - pixel_position(left, l) : pixel_position(right, r) - position;
    vec3 dy = p.y > 0 && (p.y == last.y || abs(d - depth) < abs(u - depth)) ? position - pixel_position(down, d) : pixel_position(up, u) - position;
    vec3 normal = normalize(cross(dx, dy));
    return dot(normal, position) > 0.0 ? -normal : normal;
}
