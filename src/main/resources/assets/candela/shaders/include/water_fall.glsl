// Falling and steeply flowing water, Medium and up: the same blue blocky water as the waves, standing upright and
// running down. Needs the helpers of core/water.fsh and water_block.glsl.
#define LIGHT_ONLY
#include <candela:light_volume.glsl>
#undef LIGHT_ONLY

const float FALL_SPEED = 4.0; // blocks per second

// Direction of the face from the neighbours that lie on the same surface, clean at silhouettes.
vec3 fall_face(ivec2 pixel, vec3 p, vec3 fallback) {
    ivec2 last = textureSize(WaterDepthSampler, 0) - 1;
    vec3 tangent[2];
    for (int axis = 0; axis < 2; axis++) {
        ivec2 next = axis == 0 ? ivec2(1, 0) : ivec2(0, 1);
        ivec2 a = min(pixel + next, last), b = max(pixel - next, ivec2(0));
        vec3 ahead = pixel_position(a, max(texelFetch(WaterDepthSampler, a, 0).r, 1e-6)) - p;
        vec3 behind = p - pixel_position(b, max(texelFetch(WaterDepthSampler, b, 0).r, 1e-6));
        tangent[axis] = dot(ahead, ahead) < dot(behind, behind) && a != pixel ? ahead : behind;
    }
    vec3 n = cross(tangent[0], tangent[1]);
    if (dot(n, n) < 1e-20) return fallback;
    n = normalize(n);
    return dot(n, p) > 0.0 ? -n : n;
}

// Whether the falling water is also at this point. Off the picture it is taken to go on.
bool fall_at(vec3 p) {
    vec4 clip = WorldToClip * vec4(p, 1.0);
    vec2 uv = clip.xy / clip.w * 0.5 + 0.5;
    if (clip.w <= 0.0 || any(lessThan(uv, vec2(0.0))) || any(greaterThanEqual(uv, vec2(1.0)))) return true;
    ivec2 at = ivec2(uv * vec2(textureSize(WaterDepthSampler, 0)));
    if ((int(texelFetch(WaterSampler, at, 0).a * 255.0 + 0.5) & 96) != 96) return false;
    float d = length(p);
    return abs(length(pixel_position(at, max(texelFetch(WaterDepthSampler, at, 0).r, 1e-6))) - d) < 0.4 + d * 0.01;
}

// Light of torches and lamps on the sheet (linear), and in glint what it mirrors of them.
vec3 fall_lamps(vec3 position, vec3 n, vec3 normal, vec3 dir, float open, out vec3 glint) {
    vec3 lamp = vec3(0.0);
    glint = vec3(0.0);
    ivec3 cell = ivec3(floor(position + n * 0.5 + VolumeCamera.xyz));
    if (VolumeCamera.w > 0.0 && volume_inside(cell)) lamp += texelFetch(LightSampler, volume_texel(cell), 0).rgb * open;
    for (int i = 0; i < int(TorchCounts.x); i++) {
        vec3 to = TorchPos[i].xyz - position;
        float d2 = dot(to, to), reach = TorchPos[i].w;
        if (d2 >= reach * reach) continue;
        float fade = 1.0 - d2 / (reach * reach);
        vec3 l = to * inversesqrt(max(d2, 1e-4));
        // A thin sheet: light from behind comes through.
        vec3 light = TorchColor[i].rgb * (reach / 13.0) * 0.7 * fade * fade / (0.65 + 0.48 * d2);
        lamp += light * (0.5 + 0.5 * abs(dot(l, n)));
        if (dot(l, n) > 0.0 && pow(max(dot(normal, normalize(l - dir)), 0.0), 120.0) > 0.5) glint += TorchColor[i].rgb * fade * fade;
    }
    if (HeldLight.w > 0.0) lamp += HeldLight.rgb * Display.z / (1.0 + dot(position - Hand.xyz, position - Hand.xyz));
    return min(lamp, vec3(2.0));
}

vec4 fall_water(ivec2 pixel, vec3 actual, vec3 n, float waterDepth, vec4 data) {
    float far = smoothstep(0.7, 1.6, sqrt(length(cross(dFdx(actual), dFdy(actual)))) * 16.0);
    vec3 position = far < 1.0 ? water_snap(actual, n, vec3(Water.z, HeightParams.x, Water.w)) : actual;
    float distance = length(position);
    vec3 dir = position / distance;
    float daylight = float(int(data.a * 255.0 + 0.5) & 15) / 15.0;
    vec3 across = normalize(vec3(-n.z, 0.0, n.x));
    float along = dot(position.xz + Water.zw, across.xz);
    float height = position.y + HeightParams.x;
    // The pattern runs down in whole water pixels.
    float run = height + floor(Water.x * FALL_SPEED * 16.0) / 16.0;

    // The waves' stepped slopes, upright and running down.
    vec2 slope = vec2(surf_noise(vec2(along * 3.0 + 17.0, run * 1.2)), surf_noise(vec2(along * 3.0 + 41.0, run * 1.6))) - 0.5;
    slope = floor(slope * 0.5 / 0.04 + 0.5) * 0.04 * (1.0 - far);
    vec3 normal = normalize(n + across * slope.x + vec3(0.0, slope.y, 0.0));

    // Where on the fall this is: blocks fallen, edge, width and whether something is hit just below.
    float fallen = 1.0 - fract(height);
    int reach = Water.y > 2.5 ? 12 : 6;
    for (int i = 1; i <= reach; i++) {
        vec3 up = position + vec3(0.0, fallen + 0.5, 0.0);
        vec4 clip = WorldToClip * vec4(up, 1.0);
        if (clip.w <= 0.0 || any(greaterThan(abs(clip.xy), vec2(clip.w))) || !fall_at(up)) break;
        fallen += 1.0;
    }
    float edge = fall_at(position + across * 0.22) && fall_at(position - across * 0.22) ? 0.0 : 1.0;
    float wide = (fall_at(position + across * 1.6) ? 0.5 : 0.0) + (fall_at(position - across * 1.6) ? 0.5 : 0.0);
    float foot = !fall_at(position - vec3(0.0, 0.6, 0.0)) ? 1.0 : !fall_at(position - vec3(0.0, 1.4, 0.0)) ? 0.5 : 0.0;

    float sunHere = ShadowParams.x > 0.0 && distance < ShadowParams.x ? shadow_lit(position + n * 0.1) : 1.0;
    sunHere = min(sunHere, far_sun(position, ShadowParams.x));
    float day = clamp(LightDirDensity.y * 3.0, 0.0, 1.0);
    float sunUp = day * daylight;
    // The same light as on the waves, and the lamps'.
    vec3 light = AmbientColor.rgb * 0.55 * daylight + LightColorPhase.rgb * sunUp * 0.35 * sunHere;
    light = max(light, vec3(0.6 * day * daylight));
    vec3 glint;
    vec3 lamp = fall_lamps(position, n, normal, dir, 1.0 - daylight, glint);
    vec3 lit = to_srgb(to_linear(light) + lamp);
    // Sun or moon behind the sheet shines through it.
    float back = pow(max(dot(dir, LightDirDensity.xyz), 0.0), 6.0) * sunHere * daylight * step(0.0, LightDirDensity.y);

    // What lies behind, bent in steps.
    ivec2 size = textureSize(DepthSampler, 0);
    vec3 moved = position + (across * slope.x + vec3(0.0, slope.y, 0.0)) * 0.6;
    ivec2 bent = clamp(pixel + water_screen(moved, pixel) - water_screen(position, pixel), ivec2(0), size - 1);
    if (texelFetch(DepthSampler, bent, 0).r >= texelFetch(WaterDepthSampler, bent, 0).r) bent = pixel;
    vec3 below = texelFetch(SceneSampler, bent, 0).rgb;

    vec3 hue = data.rgb / max(max(data.r, max(data.g, data.b)), 0.01) * 0.89;
    // Lamp light is also scattered and mirrored by the surface itself, so it keeps most of its own colour.
    vec3 body = hue * 0.85 * (0.06 * daylight + 0.9 * light) + mix(hue, vec3(1.0), 0.75) * 0.77 * (lit - light) + LightColorPhase.rgb * back * 0.25;
    if (Display.x > 0.5) body = to_linear(body);
    body = atmosphere(body, dir, distance, distance, sunHere);
    float cosine = clamp(-dot(dir, normal), 0.0, 1.0);
    // About half comes through at a straight look. In the dark there is nothing to give the water a colour.
    float cover = mix(0.49, 0.75, (1.0 - cosine) * (1.0 - cosine)) * mix(0.1, 1.0, smoothstep(0.0, 0.2, max(lit.r, max(lit.g, lit.b))));
    vec3 color = mix(below, body, cover);

    float fresnel = 0.02 + 0.98 * pow(1.0 - cosine, 5.0);
    vec3 mirror = reflect(dir, normal);
    vec3 reflected = sky_color(normalize(vec3(mirror.x, max(mirror.y, 0.0), mirror.z)))
        * daylight * mix(0.4, 1.0, smoothstep(-0.4, 0.1, mirror.y));
    if (Display.x > 0.5) reflected = to_linear(reflected);
    if (Water.y > 2.5) {
        vec2 screen = (vec2(pixel) + 0.5) / vec2(size);
        if (daylight > 0.0 || RayMore.x > 0.0) reflected = water_reflection(position, n, mirror, distance, reflected, false, screen);
        else {
            vec4 hit = mirror_scene(position + n * 0.05, mirror, distance);
            reflected = mix(reflected, hit.rgb, hit.a);
        }
    }
    color = mix(color, reflected, min(fresnel * 0.9, 0.75));

    // Square glints of sun or moon.
    if (dot(n, LightDirDensity.xyz) > 0.0) {
        vec3 middle = normalize(LightDirDensity.xyz - dir);
        float nh = max(dot(normal, middle), 0.0);
        float spread = nh * nh * (0.006 - 1.0) + 1.0;
        float glitter = min(0.006 / (3.14159 * spread * spread), 60.0) * (0.02 + 0.98 * pow(1.0 - max(dot(-dir, middle), 0.0), 5.0));
        glint += LightColorPhase.rgb * sunHere * daylight * (glitter > 0.6 ? 2.5 : glitter > 0.2 ? 0.8 : 0.0);
    }
    if (Display.x > 0.5) color += to_linear(min(glint, vec3(1.0))) * 0.6;
    else color += (1.0 - min(color, 1.0)) * (1.0 - exp(-glint * 0.6));

    // The waves' foam: the same lace in three tones, running down, gathering on the way.
    float lace = surf_noise(vec2(along * 2.0, run * 0.45)) * 0.6 + surf_noise(vec2(along * 5.0, run * 1.3)) * 0.4;
    float gathered = smoothstep(0.5, 10.0, fallen);
    float share = gathered * (0.2 + 0.1 * wide) + 0.2 * foot + 0.08 * edge;
    float level = 0.8 - share * 0.55;
    float tone = lace > level + 0.12 ? 0.9 : lace > level ? 0.6 : lace > level - 0.06 ? 0.3 : 0.0;
    // Foam is white, so at night it takes only what the moon and the sky give the blocks around it.
    vec3 white = vec3(0.85) * (lit - light * 0.55 * (1.0 - day) + 0.05 * day * daylight) * 1.3 + LightColorPhase.rgb * back * 0.6;
    if (Display.x > 0.5) white = to_linear(white);
    white = atmosphere(white, dir, distance, distance, sunHere);
    color = mix(color, white, mix(tone, share * 0.6, far));
    return vec4(color, texelFetch(SceneSampler, pixel, 0).a);
}
