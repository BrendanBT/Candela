// Blocky water from above, Medium and up: everything is worked out once per water pixel of water_grid.glsl.
// Needs the helpers of core/water.fsh. The game's animated water texture is never sampled here.

// The screen pixel that shows a camera relative position, or fallback where it is off the picture.
ivec2 water_screen(vec3 position, ivec2 fallback) {
    vec4 clip = WorldToClip * vec4(position, 1.0);
    vec2 uv = clip.xy / clip.w * 0.5 + 0.5;
    if (clip.w <= 0.0 || any(lessThan(uv, vec2(0.0))) || any(greaterThanEqual(uv, vec2(1.0)))) return fallback;
    return ivec2(uv * vec2(textureSize(DepthSampler, 0)));
}

// Share of what lies behind that gets through the water: red goes first, as the biome's water colour says.
vec3 water_keep(vec3 tint, float take, float blue) {
    vec3 t = clamp(tint / max(max(tint.r, max(tint.g, tint.b)), 0.01), 0.0, 1.0);
    vec3 lost = (1.0 - t) * (1.0 - t);
    lost.g = min(lost.g, 0.15);
    vec3 keep = max(1.0 - take * lost, vec3(0.2));
    keep.b *= blue;
    return Display.x > 0.5 ? to_linear(keep) : keep;
}

#include <candela:water_fall.glsl>

vec4 block_water(ivec2 pixel, vec3 actual, vec3 face, bool farWater, float waterDepth, float depth, vec4 data) {
    if (!farWater && (int(data.a * 255.0 + 0.5) & 32) != 0) {
        vec3 steep = fall_face(pixel, actual, face);
        if (steep.y < 0.8 && steep.y > -0.5) return fall_water(pixel, actual, steep, waterDepth, data);
    }
    // 0 near, 1 where water pixels are smaller than screen pixels and only the band colour is left.
    float far = smoothstep(0.7, 1.6, sqrt(length(cross(dFdx(actual), dFdy(actual)))) * 16.0);
    vec3 origin = vec3(Water.z, HeightParams.x, Water.w);
    vec3 position = far < 1.0 ? water_snap(actual, face, origin) : actual;

    // Depth, tint and light are read where the centre of the water pixel shows, if that is water too.
    ivec2 at = water_screen(position, pixel);
    vec4 there = texelFetch(WaterSampler, at, 0);
    float thereDepth = texelFetch(DepthSampler, at, 0).r;
    if (!farWater && int(there.a * 255.0 + 0.5) >= 64 && texelFetch(WaterDepthSampler, at, 0).r > thereDepth) {
        data = there;
        depth = thereDepth > 0.0 && far_top(at) ? 0.0 : thereDepth;
    } else {
        at = pixel;
    }
    int bits = int(data.a * 255.0 + 0.5);
    float daylight = float(bits & 15) / 15.0;
    bool flowing = (bits & 32) != 0;
    float distance = length(position);
    vec3 dir = position / distance;
    float level = max(face.y, 0.0);
    vec2 world = position.xz + Water.zw;
    float height = position.y + HeightParams.x;
    float calm = wave_calm(distance);

    vec3 flatNormal = face;
    Shore shore = shore_at(position.xz);
    float raised = position.y - shore.surface;
    bool sea = !farWater && !flowing && flatNormal.y > 0.5 && shore.open > 0.001 && raised > -1.2 && raised < 1.2 + SeaSize.w;
    // A wave's face is still open water: the triangles of core/wave_mesh.vsh must not show through what depends on level.
    if (sea) {
        flatNormal = vec3(0.0, 1.0, 0.0);
        level = 1.0;
    }
    vec3 normal = water_normal(position, flatNormal, distance);
    if (sea) normal = surf_normal(normal, position.xz, shore, distance);
    // Slopes come in steps, so reflections fall into flat patches.
    if (!farWater && normal.y > 0.5) {
        vec2 slope = floor(normal.xz / normal.y / 0.04 + 0.5) * 0.04;
        normal = normalize(vec3(slope.x, 1.0, slope.y));
    }
    if (!farWater) normal = normalize(mix(normal, flatNormal, far));

    // How deep the water stands here, straight down.
    float deepness = depth > 0.0 ? max(position.y - pixel_position(at, depth).y, 0.0) : 100.0;

    // The bed, shifted by the waves; one sample for the whole water pixel.
    ivec2 size = textureSize(DepthSampler, 0);
    vec2 shift = (normal.xz - flatNormal.xz) * clamp(deepness * 0.25, 0.0, 1.0) * 0.2 / (1.0 + distance * 0.08);
    ivec2 bent = clamp(at + ivec2(shift * float(size.y)), ivec2(0), size - 1);
    float bentDepth = texelFetch(DepthSampler, bent, 0).r;
    if (bentDepth >= texelFetch(WaterDepthSampler, bent, 0).r) {
        bent = at;
        bentDepth = depth;
    }
    if (bentDepth > 0.0 && far_top(bent)) bentDepth = 0.0;
    vec3 below = texelFetch(SceneSampler, bent, 0).rgb;

    float sunHere = ShadowParams.x > 0.0 && distance < ShadowParams.x ? shadow_lit(position + vec3(0.0, 0.1, 0.0)) : 1.0;
    sunHere = min(sunHere, far_sun(position, ShadowParams.x));
    float day = clamp(LightDirDensity.y * 3.0, 0.0, 1.0);
    float sunUp = day * daylight;
    if (bentDepth > 0.0 && level > 0.9) {
        below *= 1.0 + water_caustics(bent, pixel_position(bent, bentDepth), position.y) * daylight * (1.0 - far);
    }

    // Four bands from shallow to deep, close to the biome's water colour.
    int band = level < 0.9 ? 2 : deepness < 0.8 ? 0 : deepness < 2.2 ? 1 : deepness < 4.5 ? 2 : 3;
    float shade = band == 0 ? 1.15 : band == 1 ? 0.95 : band == 2 ? 0.78 : 0.64;
    float cover = band == 0 ? 0.45 : band == 1 ? 0.66 : band == 2 ? 0.83 : 0.95;
    if (level >= 0.9 && (band < 3 || bentDepth > 0.0)) below *= water_keep(data.rgb,
        band == 0 ? 0.9 : band == 1 ? 1.05 : band == 2 ? 1.25 : 0.40, band == 0 ? 0.90 : band == 1 ? 0.82 : band == 2 ? 0.70 : 0.90);
    // The path tracer lights the bed as dry land: take off what the light loses on its way down. The game's light does this in raster.
    if (level >= 0.9 && bentDepth > 0.0 && RayMore.y > 0.0) {
        float traced = 1.0 - smoothstep(0.7, 0.92, length(pixel_position(bent, bentDepth)) / RayMore.w);
        float sunny = LightColorPhase.r >= LightColorPhase.b ? sunUp * sunHere * traced : 0.0;
        float reach = band == 0 ? 0.63 : band == 1 ? 0.60 : band == 2 ? 0.47 : 0.25;
        vec3 down = vec3(mix(1.0, reach, sunny));
        below *= Display.x > 0.5 ? to_linear(down) : down;
    }
    vec3 light = AmbientColor.rgb * 0.55 * daylight + LightColorPhase.rgb * sunUp * 0.35 * sunHere;
    // Overcast and storm by day still light the water.
    light = max(light, vec3(0.6 * day * daylight));
    // Over the outermost real chunks the near water turns into what distant water is: the deepest band, fully covering.
    float real = farWater ? 0.0 : 1.0;
    if (!farWater && FarMask.w > 0.0) real = smoothstep(0.52, 0.78, texture(FarMaskSampler, (position.xz / 16.0 + FarMask.xy) / FarMask.z).g);
    shade = mix(0.64, shade, real);
    cover = mix(1.0, cover, real);
    // Only the hue of the tint counts: the far field's water colours are stored darker than the biome's.
    vec3 hue = data.rgb / max(max(data.r, max(data.g, data.b)), 0.01) * 0.89;
    vec3 body = hue * shade * (0.06 + 0.9 * light);
    if (Display.x > 0.5) body = to_linear(body);
    vec3 color = mix(below, body, cover);

    // A soft reflection: never a mirror.
    vec3 mirror = water_mirror(dir, normal, level);
    float fresnel = 0.02 + 0.98 * pow(1.0 - clamp(dot(-dir, normal), 0.0, 1.0), 5.0);
    vec3 reflected = sky_color(mirror) * max(daylight, 0.02);
    if (Display.x > 0.5) reflected = to_linear(reflected);
    reflected = water_reflection(position, flatNormal, mirror, distance, reflected, farWater,
        (vec2(at) + 0.5) / vec2(size));
    color = mix(color, reflected, mix(min(fresnel * 0.75, 0.55), min(fresnel, 0.92), max(far, 1.0 - real)) * mix(0.35, 1.0, level));

    // Square sun sparkles: a water pixel either catches the sun or not.
    vec3 middle = normalize(LightDirDensity.xyz - dir);
    float roughness = 0.0025 + 0.02 * (1.0 - calm);
    float nh = max(dot(normal, middle), 0.0);
    float spread = nh * nh * (roughness - 1.0) + 1.0;
    float glitter = min(roughness / (3.14159 * spread * spread), 60.0) * (0.02 + 0.98 * pow(1.0 - max(dot(-dir, middle), 0.0), 5.0));
    float spark = glitter > 1.5 ? 2.5 : glitter > 0.6 ? 0.8 : 0.0;
    glitter = mix(spark, min(glitter, 1.0), far);
    if (Display.x > 0.5) color += glitter * to_linear(LightColorPhase.rgb) * sunHere * daylight;
    else color += (1.0 - min(color, 1.0)) * (1.0 - exp(-glitter * 0.9 * LightColorPhase.rgb * sunHere * daylight));

    // Foam: at the shore, on crests, and as streaks that run with falls and streams.
    float foam = farWater ? 0.0 : level * smoothstep(0.4, 0.0, deepness + 0.25 * noise(world * 2.5 + Water.x * 0.35)) * 0.45;
    if (flowing && level >= 0.8 && length(face.xz) > 0.02) {
        vec2 downhill = normalize(face.xz);
        float along = dot(world, vec2(-downhill.y, downhill.x));
        foam = max(foam, smoothstep(0.6, 0.95, noise(vec2(along * 5.0, dot(world, downhill) * 2.0 - Water.x * 3.0))) * 0.5);
    }
    foam = max(foam, level * wave_caps(position, normal) * 0.7);
    if (sea) foam = max(foam, level * surf_foam(position.xz, shore) * 0.85);
    foam *= calm * (1.0 - 0.5 * far) * real;
    // Three tones.
    float tone = foam > 0.55 ? 0.9 : foam > 0.32 ? 0.6 : foam > 0.14 ? 0.3 : 0.0;
    vec3 white = vec3(0.85) * (light + 0.05) * 1.3;
    color = mix(color, Display.x > 0.5 ? to_linear(white) : white, mix(tone, foam, far));

    float hazeDistance = distance;
    if (farWater && FarMask.w > 0.0) {
        float faded = texture(FarMaskSampler, (position.xz / 16.0 + FarMask.xy) / FarMask.z).r;
        color = mix(color, Display.x > 0.5 ? to_linear(haze_color(dir)) : haze_color(dir), faded);
        hazeDistance = mix(distance, 1024.0, faded);
    }
    color = atmosphere(color, dir, distance, hazeDistance, sunHere);
    return vec4(color, farWater ? 1.0 : texelFetch(SceneSampler, pixel, 0).a);
}
