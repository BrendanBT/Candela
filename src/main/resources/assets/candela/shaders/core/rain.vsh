#version 330
#extension GL_ARB_separate_shader_objects : require
#include <candela:lighting.glsl>
#include <candela:tone.glsl>
#include <candela:rain_fall.glsl>
#include <candela:rain_veil.glsl>

layout(location = 0) out vec2 corner;
layout(location = 1) out vec4 light;    // linear colour and coverage
layout(location = 2) out vec3 place;    // camera-relative
layout(location = 4) out vec2 bend;      // where in the picture, from here, a drop's light comes
layout(location = 3) flat out int kind; // 0 rain, 1 snow, 2 splash ring, 3 splash droplet, 4 veil
layout(location = 5) flat out int under; // 1: in the air under a roof

vec3 random3(float n) {
    vec3 p = fract(vec3(n + 1.0) * vec3(0.1031, 0.11369, 0.13787));
    p += dot(p, p.yzx + 19.19);
    return fract((p.xxy + p.yzz) * p.zyx);
}

float grey(vec3 c) {
    return dot(c, vec3(0.2126, 0.7152, 0.0722));
}

// The open sky's light on water, by brightness.
float skylight() {
    return grey(to_linear(mix(SkyColor.rgb, AmbientColor.rgb, 0.6))) * 1.2 + 0.0015;
}

// The light a drop gathers. Water has no colour of its own, so the sky counts by brightness only.
vec3 lamp_light(vec3 p) {
    vec3 lamps = vec3(0.0);
    if (RainEye.w > 1.5) {
        for (int i = 0; i < int(TorchCounts.x); i++) {
            vec3 to = TorchPos[i].xyz - p;
            float d2 = dot(to, to);
            float fade = max(1.0 - d2 / (TorchPos[i].w * TorchPos[i].w), 0.0);
            lamps += TorchColor[i].rgb * ((TorchPos[i].w / 8.0) * fade * fade / (0.65 + 0.48 * d2));
        }
        if (HeldLight.w > 0.0) lamps += HeldLight.rgb * Display.z / (1.0 + dot(p - Hand.xyz, p - Hand.xyz));
    }
    return lamps;
}

vec3 gathered(vec3 p) {
    // Near a lamp drops glint in its colour; away from it they get next to nothing.
    vec3 lamps = lamp_light(p);
    lamps = lamps * 5.0 / (1.0 + lamps * 2.0);
    // Under a part-clear sky the drops between the eye and the sun light up.
    float glint = RainEye.w > 1.5 ? pow(max(dot(normalize(p), LightDirDensity.xyz), 0.0), 12.0) * grey(LightColorPhase.rgb) : 0.0;
    // A drop bends in light from the whole sky, which is brighter than the land and the horizon behind it.
    return vec3(skylight() * 2.2 + glint) + mix(lamps, vec3(grey(lamps)), 0.15);
}

float lattice(vec2 p, float cells) {
    vec2 i = floor(p), f = p - i;
    f *= f * (3.0 - 2.0 * f);
    vec4 h = vec4(random3(dot(mod(i, cells), vec2(1.0, 57.0))).x, random3(dot(mod(i + vec2(1, 0), cells), vec2(1.0, 57.0))).x,
        random3(dot(mod(i + vec2(0, 1), cells), vec2(1.0, 57.0))).x, random3(dot(mod(i + 1.0, cells), vec2(1.0, 57.0))).x);
    return mix(mix(h.x, h.y, f.x), mix(h.z, h.w, f.x), f.y);
}

// Thicker and thinner curtains that travel with the wind.
float sheet(vec2 p) {
    if (RainEye.w < 1.5) return 1.0;
    vec2 q = p + RainGust.yz;
    float n = 0.65 * lattice(q / 24.0, 8.0) + 0.35 * lattice(q / 8.0, 24.0);
    return mix(1.0 - RainForce.z, 1.0 + 0.6 * RainForce.z, smoothstep(0.3, 0.7, n));
}

void hide() {
    gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
}

void main() {
    int id = gl_VertexIndex / 6;
    bend = vec2(0.0);
    int v = gl_VertexIndex % 6;
    corner = vec2(v == 0 || v == 3 || v == 5 ? -1.0 : 1.0, v == 0 || v == 1 || v == 3 ? -1.0 : 1.0);
    bool test = RainTest.z > 0.5;
    bool splash = id >= int(RainCounts.x);
    int number = splash ? (id - int(RainCounts.x)) / 3 : id;
    float time = RainWind.w;
    light = vec4(0.0);
    place = vec3(0.0);
    kind = 0;
    under = 0;
    // Veils follow the drops and splashes.
    int veil = id - int(RainCounts.x) - 3 * int(RainCounts.y);
    if (veil >= 0) {
        kind = 4;
        place = veil_place(veil, corner);
        light = vec4(vec3(skylight()), RainForce.w * min(RainWind.z * 2.0, 1.0));
        gl_Position = WorldToClip * vec4(horizon_bend(place), 1.0);
        return;
    }
    vec3 axis;
    vec3 side;
    float alpha;
    if (!splash) {
        // Spread evenly, with no clumps: each drop steps on by fixed irrational shares of the box, in whole numbers.
        vec3 r = vec3(uvec3(uint(number)) * uvec3(3518319155u, 2882110340u, 2360945575u)) / 4294967296.0;
        float extent = RainBox.x;
        // Every fourth drop keeps to the inner half, so there is rain before the ground too.
        if ((number & 3) == 3) extent *= 0.5;
        // Snow takes every flake; rain takes only as many as its strength asks for.
        bool snow = number >= int(RainTest.w);
        vec2 xz = mod(r.xz * extent - mod(RainBox.yz, extent), extent) - extent * 0.5;
        if (test) xz = RainTest.xy + 0.15 + 0.7 * fract(r.xz * 37.0);
        vec4 column = cover_at(xz);
        if (!snow && column.g <= 0.0) snow = true;
        if (snow) {
            // Flakes go with a wind of their own, so they stand elsewhere.
            xz = mod(r.xz * extent - mod(SnowBox.xy, extent), extent) - extent * 0.5;
            if (test) xz = RainTest.xy + 0.15 + 0.7 * fract(r.xz * 37.0);
            column = cover_at(xz);
            if (column.g >= 0.0) { hide(); return; }
        }
        int speed = (number >> 3) & 3;
        float fall = snow ? 1.0 + 0.2 * float(min(speed, 2)) : (8.0 + float(speed)) * RainForce.x;
        float fallen = snow ? SnowPhase[min(speed, 2)] : RainPhase[speed];
        float y = mod(r.y * RainBox.w - fallen - SnowPhase.w, RainBox.w) - RainBox.w * 0.5;
        // A gust is a wave across the land that goes with the wind; the drop is shifted by its integral. 1200 seconds hold whole turns.
        vec2 air = snow ? SnowWind.xy : RainWind.xy;
        float swing = snow ? SnowWind.z : RainGust.x;
        vec2 gust = air / max(length(air), 0.001) * swing;
        float wave = dot(xz + RainEye.xz, vec2(3.0, 1.0) * 0.0490874) - 1.70170 * time - (snow ? SnowWind.w : SnowBox.z);
        if (!test) xz += gust * cos(wave) / 1.70170;
        vec2 wind = air + gust * sin(wave);
        if (snow) xz += sin(time * vec2(1.19904, 0.65450) + 36.0 * r.zx) * 0.3;
        place = vec3(xz.x, y, xz.y);
        // Storms drive the streaks further over, never past the steepest.
        vec2 lean = wind * (snow ? 1.0 : min(RainForce.y, RainGust.w * fall / max(length(wind), 0.001)));
        vec3 velocity = vec3(lean.x, -fall, lean.y);
        float len = snow ? 0.045 + 0.035 * r.z : RainLook.x * (0.7 + 0.6 * r.z);
        column = cover_at(xz);
        float amount = cloud_rain(place, fall);
        // Lighter cloud lets fall fewer drops, not only fainter ones.
        if (!snow && fract(float(number) * 0.754877) > 0.3 + 0.7 * amount) { hide(); return; }
        float h = RainEye.y + y;
        vec2 space = rain_space(column);
        under = RainEye.w > 1.5 && h < column.r && h <= space.x && h >= space.y ? 1 : 0;
        if (amount < 0.02 || under == 0 && h + len < column.r
                || RainEye.w > 1.5 && !rain_reaches(place, fall, wind, snow, under == 1)) { hide(); return; }
        float far = length(place);
        float radius = extent * 0.5;
        alpha = RainWind.z * mix(0.6, 1.0, amount) * min(amount * 4.0, 1.0) * sheet(xz) * smoothstep(0.35, 1.0, far)
            * (1.0 - smoothstep(radius * 0.7, radius * 1.1, far))
            * (1.0 - smoothstep(RainBox.w * 0.38, RainBox.w * 0.5, abs(y)));
        if (snow) {
            kind = 1;
            axis = transpose(mat3(ViewRotation))[1] * len;
            side = transpose(mat3(ViewRotation))[0] * len;
            alpha *= 0.95;
        } else {
            // The streak lies along the drop's own motion.
            axis = normalize(velocity) * len;
            side = normalize(cross(axis, place)) * 0.009;
            // The table's peak opacity, easing in as the rain starts.
            alpha *= RainLook.z * (0.6 + 0.4 * r.y) / max(RainWind.z, 0.001) * min(RainWind.z * 4.0, 1.0);
        }
        light.rgb = gathered(place);
    } else {
        float life = 0.14;
        float phase = time / life + fract(float(number) * 0.618034);
        vec3 r = random3(float(number * 131 + int(mod(floor(phase), 4000.0))));
        float age = fract(phase);
        vec2 xz = mod(r.xz * RainSplash.w - RainSplash.xy, RainSplash.w) - RainSplash.w * 0.5;
        if (test) xz = RainTest.xy + 0.2 + 0.6 * r.xz;
        vec4 column = cover_at(xz);
        place = vec3(xz.x, column.r - RainEye.y + 0.015, xz.y);
        float amount = cloud_rain(place, 9.0);
        // Grass and leaves swallow every drop.
        if (column.g <= 0.0 || column.r > 4095.0 || abs(place.y) > 20.0 || amount < 0.02 || column.b == 1.0
                || RainEye.w > 1.5 && !rain_reaches(place, SnowBox.w > 0.5 ? 9.0 * RainForce.x : 9.0, RainWind.xy, false, false)) { hide(); return; }
        float far = length(place);
        alpha = RainLook.z * min(amount * 4.0, 1.0) * smoothstep(0.4, 1.0, far) * (1.0 - smoothstep(9.0, 12.0, far)) * (1.0 - age);
        light.rgb = gathered(place);
        int part = (id - int(RainCounts.x)) % 3;
        float size = RainLook.w * (0.7 + 0.6 * r.x);
        if (column.b == 2.0) {
            // One ring spreading, on water only.
            if (part != 0) { hide(); return; }
            kind = 2;
            size *= 1.0 + 2.0 * age;
            alpha *= 0.45;
            axis = vec3(size, 0.0, 0.0);
            side = vec3(0.0, 0.0, size);
        } else {
            // A broken crown: two or three specks thrown apart.
            if (part == 2 && r.z < 0.5) { hide(); return; }
            kind = 3;
            float turn = r.y * 6.2832 + float(part) * (2.1 + r.x);
            float reach = size * (0.4 + 1.6 * age);
            place += vec3(cos(turn) * reach, size * (0.3 + 4.0 * age * (1.0 - age)), sin(turn) * reach);
            axis = transpose(mat3(ViewRotation))[1] * size * 0.22;
            side = transpose(mat3(ViewRotation))[0] * size * 0.16;
            alpha *= 1.2;
        }
    }
    vec4 middle = WorldToClip * vec4(horizon_bend(place), 1.0);
    vec4 edge = WorldToClip * vec4(horizon_bend(place + side), 1.0);
    if (middle.w < 0.05 || edge.w < 0.05) { hide(); return; }
    float pixels = length((edge.xy / edge.w - middle.xy / middle.w) * RainCounts.zw * 0.5);
    if (kind == 0) {
        // A streak has the table's width on screen at any distance. It is drawn two pixels wide at least,
        // with its opacity cut in the same ratio, so none can turn into a pale bar near the eye.
        float drawn = max(2.0, RainLook.y);
        side *= 0.5 * drawn / max(pixels, 0.001);
        // The soft profile covers about 1.3 of those pixels.
        alpha *= min(RainLook.y / (0.65 * drawn), 1.0) * smoothstep(0.6, 2.2, length(place));
        // A lamp makes a short bright glint of a drop.
        float lit = min(grey(lamp_light(place)) * 12.0, 1.0);
        alpha *= 1.0 + 1.5 * lit;
        axis *= 1.0 - 0.4 * lit;
        // Nor may it run long across the screen.
        vec4 tip = WorldToClip * vec4(horizon_bend(place + axis), 1.0);
        if (tip.w < 0.05) { hide(); return; }
        float long_pixels = length((tip.xy / tip.w - middle.xy / middle.w) * RainCounts.zw * 0.5);
        axis *= min(1.0, RainCounts.w * 0.025 / max(long_pixels, 0.001));
    } else if (kind != 2 && pixels < 0.6) {
        float grow = 0.6 / max(pixels, 0.001);
        side *= grow;
        if (kind == 3) axis *= grow;
        // A speck keeps half its strength, or it could not be seen at all.
        alpha /= kind == 3 ? min(grow, 2.0) : grow;
    }
    if (alpha < 0.002) { hide(); return; }
    light.a = min(alpha, 0.9);
    if (kind == 0 && RainEye.w > 2.5) {
        // A drop is a small lens: it shows what lies across from it and above it.
        vec4 over = WorldToClip * vec4(horizon_bend(place + vec3(0.0, 0.6, 0.0)), 1.0);
        vec4 across = WorldToClip * vec4(horizon_bend(place + side), 1.0);
        if (over.w > 0.05) bend = (over.xy / over.w - middle.xy / middle.w) * 0.5;
        if (RainEye.w > 3.5) bend -= (across.xy / across.w - middle.xy / middle.w) * 3.0 * corner.x;
    }
    place += side * corner.x + axis * corner.y;
    gl_Position = WorldToClip * vec4(horizon_bend(place), 1.0);
}
