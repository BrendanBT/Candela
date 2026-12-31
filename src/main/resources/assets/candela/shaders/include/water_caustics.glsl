// Sunlight focused by the surface waves onto whatever lies under water, Medium and up. In steps, on the block grid of
// the surface it falls on. Needs waves.glsl, water_grid.glsl and the shadow lookups.

// Face direction of the land a screen pixel shows, from its neighbours. Block faces come out exactly along an axis.
vec3 water_bed_normal(ivec2 pixel, vec3 position) {
    ivec2 size = textureSize(DepthSampler, 0);
    vec3 side[2];
    for (int axis = 0; axis < 2; axis++) {
        ivec2 step = axis == 0 ? ivec2(1, 0) : ivec2(0, 1);
        ivec2 up = min(pixel + step, size - 1), down = max(pixel - step, ivec2(0));
        vec3 a = pixel_position(up, max(texelFetch(DepthSampler, up, 0).r, 1e-6)) - position;
        vec3 b = position - pixel_position(down, max(texelFetch(DepthSampler, down, 0).r, 1e-6));
        side[axis] = dot(a, a) < dot(b, b) ? a : b;
    }
    vec3 n = normalize(cross(side[0], side[1]));
    if (any(isnan(n))) return vec3(0.0, 1.0, 0.0);
    if (dot(n, position) > 0.0) n = -n;
    vec3 a = abs(n);
    float most = max(a.x, max(a.y, a.z));
    return most > 0.9 ? sign(n) * step(vec3(most), a) : n;
}

// Extra light, as a share of what is there, at a camera relative point under water whose surface lies at height surface.
vec3 water_caustics(ivec2 pixel, vec3 point, float surface) {
    vec3 sun = LightDirDensity.xyz;
    if (sun.y <= 0.0 || surface - point.y > 9.0) return vec3(0.0);
    vec3 face = water_bed_normal(pixel, point);
    float facing = dot(face, sun);
    if (facing <= 0.05) return vec3(0.0);
    vec3 position = water_snap(point, face, vec3(Water.z, HeightParams.x, Water.w));
    float down = surface - position.y;
    float strength = smoothstep(0.02, 0.3, down) * (1.0 - smoothstep(3.5, 9.0, down));
    // Overcast and rain take the sharp sun away; moonlight is faint.
    strength *= (1.0 - smoothstep(0.2, 0.8, Weather.y)) * (1.0 - smoothstep(0.0, 0.3, SurfSky.x)) * clamp(sun.y * 3.0, 0.0, 1.0);
    if (LightColorPhase.r < LightColorPhase.b) strength *= 0.3;
    if (strength <= 0.01) return vec3(0.0);
    float lit = ShadowParams.x > length(position) ? shadow_lit(position + face * 0.08) : 1.0;
    lit = min(lit, far_sun(position, ShadowParams.x));
    if (lit <= 0.01) return vec3(0.0);
    // Where the sun's ray to this point came through the surface.
    vec3 top = vec3(position.x, surface, position.z);
    top.xz += sun.xz / max(sun.y, 0.3) * down;
    vec2 shelter = wave_shelter(top);
    vec3 wind = wave_wind(top, shelter);
    float focus = wave_focus(top.xz + Water.zw, wind.xy, wind.z, shelter.y);
    // Bright lines along one level of the curve, in two steps; deeper down they are wider, softer and dimmer.
    float wide = clamp(down / 6.0, 0.0, 1.0);
    float off = abs(focus - 0.1);
    float light = off < mix(0.035, 0.06, wide) ? 1.0 : off < mix(0.075, 0.13, wide) ? 0.4 : 0.0;
    float stir = (0.25 + 0.75 * min(wind.z * 2.0, 1.0)) * mix(0.3, 1.0, shelter.x);
    return LightColorPhase.rgb * light * stir * strength * lit * mix(1.3, 0.5, wide);
}
