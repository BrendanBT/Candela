#version 330
#extension GL_ARB_separate_shader_objects : require

#include <candela:lighting.glsl>
#include <candela:shadow_lookup.glsl>
#include <candela:surface.glsl>
#include <candela:air_weight.glsl>
#include <candela:air_shadow.glsl>
#include <candela:fog_grid.glsl>

#include <candela:weather.glsl>
uniform sampler2D FogSampler;
uniform sampler2D ShaftSampler;

layout(location = 0) in vec2 texCoord;

layout(location = 0) out vec4 fragColor;

// Sixteen evenly spread values in a 4x4 pattern. The blur covers exactly one pattern, so they cancel out completely
// and nothing crawls over the picture when the camera moves.
float pattern(ivec2 p) {
    ivec2 a = p & 1;
    ivec2 b = p >> 1 & 1;
    int coarse = (a.x ^ a.y) * 2 + a.y;
    int fine = (b.x ^ b.y) * 2 + b.y;
    return (float(coarse * 4 + fine) + 0.5) / 16.0;
}

float occlusion(ivec2 pixel, vec3 position, float depth, float noise) {
    float solid;
    vec3 normal = surface_normal(pixel, position, depth, solid);
    float distance = length(position);
    vec3 beside = pixel_position(pixel + ivec2(1, 0), depth);
    float blocksPerPixel = max(length(beside - position), 1e-5);
    ivec2 last = textureSize(DepthSampler, 0) - 1;
    float reach = min(Detail.z / blocksPerPixel, float(last.y) * 0.12);
    float visible = smoothstep(3.0, 10.0, reach);
    if (visible == 0.0) {
        return 1.0;
    }
    float sum = 0.0;
    for (int i = 0; i < int(Detail.y); i++) {
        float angle = float(i) * 2.39996 + noise * 6.28319;
        float away = reach * (float(i) + noise) / Detail.y;
        ivec2 other = clamp(pixel + ivec2(vec2(cos(angle), sin(angle)) * max(away, 1.5)), ivec2(0), last);
        float otherDepth = texelFetch(DepthSampler, other, 0).r;
        if (otherDepth <= 0.0) {
            continue;
        }
        vec3 v = pixel_position(other, otherDepth) - position;
        float squared = dot(v, v);
        float near = max(1.0 - squared / (Detail.z * Detail.z), 0.0);
        sum += near * max(dot(v, normal) - 0.02 - 0.002 * distance, 0.0) / (sqrt(squared) + 0.05);
    }
    return 1.0 - visible * min(sum * 5.0 / Detail.y, 0.6) * mix(0.3, 1.0, solid);
}

// Share of the air along the ray that is in the sun.
float sunlit_air(vec3 position, bool sky, float noise) {
    float reach = min(Shafts.z, sky ? ShadowParams.x : min(length(position), ShadowParams.x));
    vec3 dir = normalize(position);
    bool low = Shafts.x < 1.5;
    bool high = Shafts.x > 2.5;
    int steps = low ? 4 : Shafts.x > 3.5 ? 36 : high ? 24 : 12;
    float open = 0.0;
    float weights = 0.0;
    for (int i = 0; i < steps; i++) {
        float t = reach * (float(i) + noise) / float(steps);
        float weight = low ? 1.0 : air_weight(t + 0.01);
        if (high) {
            weight *= exp(-dir.y * t / HeightParams.z - t * LightDirDensity.w);
        }
        open += weight * air_sun(dir * t, t, high);
        weights += weight;
    }
    return open / max(weights, 1e-6);
}

// Beyond the near shafts: the sunlit air under breaks in the clouds. The marks lie on the world and move with the clouds.
float cloud_rays(vec3 position, bool sky, float noise) {
    if (CloudShadeLight.x <= 0.0 || CloudShadeLight.y < 1.0) return 0.0;
    // Only broken cloud makes rays.
    float broken = clamp((1.0 - CloudShadePlace.w) * 3.0, 0.0, 1.0);
    vec3 dir = normalize(position);
    float near = min(Shafts.z, 96.0);
    float far = sky ? 1200.0 : min(length(position), 1200.0);
    if (dir.y > 0.001) far = min(far, max(CloudShadeSun.w - CloudShadeSun.z, 0.0) / dir.y);
    if (broken <= 0.0 || far <= near) return 0.0;
    int steps = int(CloudShadeLight.y);
    float lit = 0.0;
    for (int i = 0; i < steps; i++) {
        float t = mix(near, far, (float(i) + noise) / float(steps));
        lit += smoothstep(0.6, 0.95, cloud_share(dir * t));
    }
    float haze = 1.0 - exp(-(far - near) * max(LightDirDensity.w, 0.0005));
    float toward = 0.15 + 0.85 * pow(max(dot(dir, LightDirDensity.xyz), 0.0), 3.0);
    float low = 1.0 - clamp(LightDirDensity.y * 1.3, 0.0, 0.7);
    // Only the more lit ways stand out.
    return smoothstep(0.25, 0.85, lit / float(steps)) * broken * haze * toward * low * CloudShadeLight.x;
}

// With terrain shadows disabled, trace openings towards the projected sun in the visible depth buffer.
float screen_shafts(vec2 uv, float noise) {
    vec4 light = WorldToClip * vec4(LightDirDensity.xyz, 0.0);
    if (light.w <= 0.0) return 0.0;
    vec2 delta = light.xy / light.w * 0.5 + 0.5 - uv;
    delta /= max(1.0, length(delta) * 2.0);
    int taps = int(Shafts.x) * 6;
    float open = 0.0;
    for (int i = 0; i < taps; i++) {
        vec2 p = uv + delta * ((float(i) + noise) / float(taps));
        if (any(lessThan(p, vec2(0.0))) || any(greaterThan(p, vec2(1.0)))) break;
        open += textureLod(DepthSampler, p, 0.0).r <= 0.0 ? 1.0 : 0.0;
    }
    return open * smoothstep(0.0, 0.3, light.w) / float(taps);
}

float shaft_visibility(vec2 uv, float span) {
    if (Shafts.x <= 1.0) return textureLod(ShaftSampler, uv, 0.0).r;
    ivec2 size = textureSize(ShaftSampler, 0);
    vec2 at = uv * vec2(size) - 0.5;
    ivec2 base = ivec2(floor(at));
    vec2 f = fract(at);
    float total = 0.0;
    float weights = 0.0;
    for (int i = 0; i < 4; i++) {
        ivec2 corner = ivec2(i & 1, i >> 1);
        vec2 sampleRay = texelFetch(ShaftSampler, clamp(base + corner, ivec2(0), size - 1), 0).rg;
        vec2 w = mix(1.0 - f, f, vec2(corner));
        float weight = (w.x * w.y + 0.001) * (0.001 + exp(-abs(sampleRay.y - span) / (0.3 + 0.05 * span)));
        total += sampleRay.x * weight;
        weights += weight;
    }
    return total / weights;
}

// Integrate from front to back. Stop inside the last cell so geometry cuts through the fog smoothly.
vec3 integrate_fog(vec2 uv, float distance) {
    vec3 scattered = vec3(0.0);
    float transmission = 1.0;
    float start = 0.0;
    for (int i = 0; i < FOG_SLICES && start < distance; i++) {
        float end = min(distance, fog_distance(float(i + 1)));
        vec4 cell = fog_cell(FogSampler, uv, i);
        float tau = cell.a * (end - start);
        float through = exp(-tau);
        scattered += transmission * cell.rgb * (tau < 0.001 ? end - start : (1.0 - through) / max(cell.a, 1e-7));
        transmission *= through;
        start = end;
    }
    return scattered;
}

void main() {
    ivec2 size = textureSize(DepthSampler, 0);
    ivec2 pixel = min(ivec2(gl_FragCoord.xy) * 2, size - 1);
    float depth = texelFetch(DepthSampler, pixel, 0).r;
    // On sky pixels, reconstruct direction from un-jittered UV at mid-depth to avoid 1e-6 precision jitter.
    vec2 skyUv = (vec2(pixel) + 0.5 - VanillaFog.zw) / vec2(size);
    vec3 position = depth > 0.0 ? pixel_position(pixel, depth) : position_at(skyUv, 0.5);
    float noise = pattern(ivec2(gl_FragCoord.xy));
    float ao = AirParams.y > 0.0 && depth > 0.0 ? occlusion(pixel, position, depth, noise) : 1.0;
    vec3 air = vec3(0.0);
    if (AirParams.w > 3.5) {
        air = integrate_fog(pixel_uv(pixel), depth > 0.0 ? length(position) : FOG_RANGE);
    } else if (Shafts.x > 0.0 && Shafts.w < 0.5 && ShadowParams.x > 0.0 && LightDirDensity.w > 0.0) {
        air.x = sunlit_air(position, depth <= 0.0, noise);
    }
    if (Shafts.x > 0.0 && (Shafts.w > 0.5 || ShadowParams.x <= 0.0) && LightDirDensity.w > 0.0) {
        float span = min(Shafts.z, depth > 0.0 ? length(position) : Shafts.z);
        if (Shafts.w > 0.5) span = min(RayMore.w, span);
        float lit = Shafts.w > 0.5 ? shaft_visibility(pixel_uv(pixel), span) : screen_shafts(pixel_uv(pixel), noise);
        if (AirParams.w > 3.5) air += LightColorPhase.rgb * lit * min(span * 0.12, 1.0) * LightDirDensity.w * min(span * 2.0, 70.0) * Shafts.y;
        else air.x = lit;
    }
    if (Weather.z > 0.0 && LocalGrid.w > 0.5 && AirParams.w < 3.5) {
        float range = Weather.z >= 3.0 ? 54.0 : 20.0;
        float span = depth > 0.0 ? min(length(position), range) : range;
        int taps = int(Weather.z) * 2;
        vec3 stepRay = normalize(position) * (span / float(taps));
        for (int i = 0; i < taps; i++) air.y += mist_density(stepRay * (float(i) + noise));
        air.y *= span / float(taps);
    }
    float rays = cloud_rays(position, depth <= 0.0, noise);
    if (AirParams.w > 3.5) air += LightColorPhase.rgb * rays * 0.6;
    else air.z = rays;
    fragColor = vec4(ao, air);
}
