#version 330
#extension GL_ARB_separate_shader_objects : require

// The tables of the physical sky; one define picks the table.
#include <candela:sky_physics.glsl>

#ifdef SKY_VIEW
uniform sampler2D SkyMSSampler;
uniform sampler2D SkyRefSampler;
#endif
#ifdef SKY_GRADE
uniform sampler2D SkyMSRefSampler;
#endif
#if defined(SKY_AMBIENT) || defined(SKY_SHOWN)
uniform sampler2D SkySourceSampler;
#endif
#if defined(SKY_SHOWN)
uniform sampler2D SkyBeforeSampler;
#endif

layout(location = 0) out vec4 fragColor;

#ifdef SKY_TRANSMITTANCE
void main() {
    vec2 size = vec2(128.0, 32.0);
    vec2 uv = (gl_FragCoord.xy - 0.5) / (size - 1.0);
    float r = GROUND + (TOP - GROUND) * uv.y * uv.y;
    r = max(r, GROUND + 0.001);
    float low = horizon_mu(r);
    float mu = low + (1.0 - low) * uv.x * uv.x;
    float length_ = to_top(r, mu);
    vec3 depth = vec3(0.0);
    float t = 0.0;
    for (int i = 1; i <= 32; i++) {
        float next = length_ * float(i * i) / 1024.0;
        float mid = 0.5 * (t + next);
        float h = sqrt(r * r + mid * mid + 2.0 * r * mu * mid) - GROUND;
        depth += air_at_height(max(h, 0.0)).extinction * (next - t);
        t = next;
    }
    fragColor = vec4(exp(-depth), 1.0);
}
#endif

#ifdef SKY_MULTI
void main() {
    vec2 uv = (gl_FragCoord.xy - 0.5) / 15.0;
    float muSun = uv.x * 2.0 - 1.0;
    float r = GROUND + 0.001 + (TOP - GROUND - 0.002) * uv.y;
    vec3 sun = vec3(sqrt(max(1.0 - muSun * muSun, 0.0)), muSun, 0.0);
    vec3 second = vec3(0.0);
    vec3 factor = vec3(0.0);
    for (int k = 0; k < 64; k++) {
        float y = 1.0 - (float(k) + 0.5) / 32.0;
        float turn = float(k) * 2.39996323;
        vec3 dir = vec3(sqrt(1.0 - y * y) * cos(turn), y, sqrt(1.0 - y * y) * sin(turn));
        float ground = to_ground(r, dir.y);
        float length_ = ground >= 0.0 ? ground : to_top(r, dir.y);
        vec3 through = vec3(1.0);
        float t = 0.0;
        for (int i = 1; i <= 16; i++) {
            float next = length_ * float(i * i) / 256.0;
            float mid = 0.5 * (t + next);
            vec3 p = vec3(0.0, r, 0.0) + dir * mid;
            float pr = length(p);
            Air a = air_at_height(max(pr - GROUND, 0.0));
            vec3 scatter = a.rayleigh + a.mie;
            vec3 step_ = exp(-a.extinction * (next - t));
            vec3 share = through * (1.0 - step_) / max(a.extinction, vec3(1e-7));
            second += share * scatter * sun_transmittance(pr, dot(p / pr, sun)) / (4.0 * PI);
            factor += share * scatter;
            through *= step_;
            t = next;
        }
        if (ground >= 0.0) {
            vec3 p = vec3(0.0, r, 0.0) + dir * ground;
            float muGround = dot(normalize(p), sun);
            second += through * sun_transmittance(GROUND, muGround) * max(muGround, 0.0) * ALBEDO / PI;
        }
    }
    second *= SUN / 64.0;
    factor /= 64.0;
    fragColor = vec4(second / (1.0 - min(factor, vec3(0.95))), 1.0);
}
#endif

#if defined(SKY_VIEW) || defined(SKY_GRADE)
// Cloud cover at a place, in km from the camera.
float cover_at(vec2 p) {
    float d = length(p);
    float a = fract(atan(p.y, p.x) / (2.0 * PI)) * 32.0;
    int i = int(a) & 31;
    float f = fract(a);
    vec4 c = mix(SkyCover[i], SkyCover[(i + 1) & 31], f);
    return d < 1.0 ? mix(c.x, c.y, clamp((d - 0.25) / 0.75, 0.0, 1.0))
        : d < 2.5 ? mix(c.y, c.z, (d - 1.0) / 1.5) : mix(c.z, c.w, clamp((d - 2.5) / 2.5, 0.0, 1.0));
}

float phase_air(float c) {
    return 3.0 / (16.0 * PI) * (1.0 + c * c);
}

float phase_haze(float c) {
    const float g = 0.7;
    return (1.0 - g * g) / (4.0 * PI * pow(1.0 + g * g - 2.0 * g * c, 1.5));
}

// Light coming from dir. clouds: whether the local cover shades the air.
vec3 radiance(sampler2D multi, vec3 dir, vec3 sun, float altitude, bool clouds) {
    float r = GROUND + max(altitude, 0.001);
    float ground = to_ground(r, dir.y);
    float length_ = ground >= 0.0 ? ground : to_top(r, dir.y);
    float c = dot(dir, sun);
    float airPhase = phase_air(c);
    float hazePhase = phase_haze(c);
    float dry = 1.0 - SkyWet.x;
    float overhead = clouds ? cover_at(vec2(0.0)) * dry : 0.0;
    vec3 light = vec3(0.0);
    vec3 through = vec3(1.0);
    float t = 0.0;
    for (int i = 1; i <= 24; i++) {
        float next = length_ * float(i * i) / 576.0;
        float mid = 0.5 * (t + next);
        vec3 p = vec3(0.0, r, 0.0) + dir * mid;
        float pr = length(p);
        float h = max(pr - GROUND, 0.0);
        Air a = air_at_height(h);
        float muSun = dot(p / pr, sun);
        float lit = 1.0;
        // Below the clouds, the sun's way to this air may pass through one: a break towards it lights the air.
        if (clouds && h < 1.5 && sun.y > -0.05) {
            float away = min((1.5 - h) * abs(sun.x) / max(sun.y, 0.05), 5.0);
            lit = 1.0 - 0.8 * dry * cover_at(dir.xz * mid + vec2(sign(sun.x) * away, 0.0));
        }
        vec3 multiple = textureLod(multi, (vec2(muSun * 0.5 + 0.5, h / (TOP - GROUND)) * 15.0 + 0.5) / 16.0, 0.0).rgb;
        vec3 source = SUN * sun_transmittance(pr, muSun) * (a.rayleigh * airPhase + a.mie * hazePhase) * lit
            + multiple * (a.rayleigh + a.mie) * (1.0 - 0.5 * overhead);
        vec3 step_ = exp(-a.extinction * (next - t));
        light += through * source * (1.0 - step_) / max(a.extinction, vec3(1e-7));
        through *= step_;
        t = next;
    }
    return light;
}
#endif

#ifdef SKY_GRADE
// Texel x: overhead, horizon side on, horizon towards the sun. Row 0 the gain, row 1 what is added.
void main() {
    int x = int(gl_FragCoord.x);
    vec3 sunward = vec3(SkySun.x >= 0.0 ? 1.0 : -1.0, 0.0, 0.0);
    float low = radians(2.0);
    // Overhead is read a little off the zenith: the glare round a noon sun there is not the sky's colour.
    vec3 dir = x == 0 ? vec3(0.0, sin(radians(75.0)), cos(radians(75.0))) : x == 1 ? vec3(0.0, sin(low), cos(low))
        : vec3(sunward.x * cos(low), sin(low), 0.0);
    vec3 reference = radiance(SkyMSRefSampler, dir, SkySun.xyz, SkySun.w, false);
    // Twilight has next to no light to measure against: the gain stops at four times what noon asks for.
    float noon = dot(radiance(SkyMSRefSampler, vec3(0.0, 1.0, 0.0), vec3(0.0, 1.0, 0.0), SkySun.w, false), vec3(0.2126, 0.7152, 0.0722));
    float most = 4.0 * 0.4 / noon;
    vec3 want = x == 0 ? SkyZenith.rgb : x == 1 ? SkySide.rgb : SkyToward.rgb;
    vec3 gain = min(want / max(reference, vec3(1e-6)), vec3(most));
    fragColor = vec4(gl_FragCoord.y < 1.0 ? gain : max(want - gain * reference, vec3(0.0)), 1.0);
}
#endif

#ifdef SKY_VIEW
// Azimuth along x, elevation along y: 0 to 90 degrees, more texels near the horizon.
void main() {
    vec2 uv = gl_FragCoord.xy / vec2(192.0, 108.0);
    float azimuth = uv.x * 2.0 * PI;
    float v = (gl_FragCoord.y - 0.5) / 107.0;
    float elevation = v * v * 0.5 * PI;
    vec3 dir = vec3(cos(elevation) * cos(azimuth), sin(elevation), cos(elevation) * sin(azimuth));
    vec3 light = radiance(SkyMSSampler, dir, SkySun.xyz, SkySun.w, true);
    if (SkyWet.z <= 0.0) {
        fragColor = vec4(light, 1.0);
        return;
    }
    // As wide as the glow of the old haze: the sunset colour reaches well round to the sides.
    float toward = smoothstep(-0.4, 1.0, cos(azimuth) * sign(SkySun.x + 1e-6));
    float low = sin(radians(2.0));
    // The overhead colour is reached by 30 degrees, as on the game's own disc.
    float up = sqrt(clamp((dir.y - low) / (0.5 - low), 0.0, 1.0));
    vec3 gain = mix(mix(texelFetch(SkyRefSampler, ivec2(1, 0), 0).rgb, texelFetch(SkyRefSampler, ivec2(2, 0), 0).rgb, toward),
        texelFetch(SkyRefSampler, ivec2(0, 0), 0).rgb, up);
    vec3 added = mix(mix(texelFetch(SkyRefSampler, ivec2(1, 1), 0).rgb, texelFetch(SkyRefSampler, ivec2(2, 1), 0).rgb, toward),
        texelFetch(SkyRefSampler, ivec2(0, 1), 0).rgb, up);
    vec3 graded = light * gain + added;
    // Under a deep thunder cloud the light turns a little green. Art, not physics.
    graded *= mix(vec3(1.0), vec3(0.90, 1.0, 0.92), SkyWet.y);
    // At the horizon it is exactly the colour the game gives there, which weather and time are already in, so land
    // fades into it and no band lies under the sky. The physics takes over above.
    graded = mix(mix(SkySide.rgb, SkyToward.rgb, toward), graded, smoothstep(radians(2.0), radians(16.0), elevation));
    float peak = max(graded.r, max(graded.g, graded.b));
    fragColor = vec4(graded / max(peak, 1.0), 1.0);
}
#endif

#ifdef SKY_SHOWN
// The two tables faded into one, moved down to the bent horizon. y: -90 to 90 degrees, finest at the horizon.
void main() {
    vec2 uv = gl_FragCoord.xy / vec2(192.0, 108.0);
    float t = uv.y * 2.0 - 1.0;
    float elevation = sign(t) * t * t * 0.5 * PI;
    // Nothing lower than the horizon the game's colour is fitted at, so no band lies along it.
    float source = max(elevation + SkyBend.x * (1.0 - clamp(elevation / (0.5 * PI), 0.0, 1.0)), radians(2.0));
    vec2 at = vec2(uv.x, (sqrt(source / (0.5 * PI)) * 107.0 + 0.5) / 108.0);
    fragColor = vec4(mix(textureLod(SkyBeforeSampler, at, 0.0).rgb, textureLod(SkySourceSampler, at, 0.0).rgb, SkyWet.w), 1.0);
}
#endif

#ifdef SKY_AMBIENT
// Texel: the face +x, -x, +y, -y, +z, -z. The light falling on it from the shown sky.
void main() {
    int face = int(gl_FragCoord.x);
    vec3 n = vec3(0.0);
    n[face / 2] = (face & 1) == 0 ? 1.0 : -1.0;
    vec3 side = abs(n.y) > 0.5 ? vec3(1.0, 0.0, 0.0) : vec3(0.0, 1.0, 0.0);
    vec3 a = normalize(cross(n, side));
    vec3 b = cross(n, a);
    vec3 sum = vec3(0.0);
    for (int i = 0; i < 64; i++) {
        float radius = sqrt((float(i) + 0.5) / 64.0);
        float turn = float(i) * 2.39996323;
        vec3 dir = a * radius * cos(turn) + b * radius * sin(turn) + n * sqrt(1.0 - radius * radius);
        // Below the horizon is ground, lit by the sky just above it.
        float e = asin(clamp(dir.y, -1.0, 1.0));
        float v = 0.5 + 0.5 * sqrt(max(e, 0.0) / (0.5 * PI));
        vec3 light = textureLod(SkySourceSampler, vec2(fract(atan(dir.z, dir.x) / (2.0 * PI)), v), 0.0).rgb;
        sum += dir.y < 0.0 ? light * ALBEDO : light;
    }
    fragColor = vec4(sum / 64.0, 1.0);
}
#endif
