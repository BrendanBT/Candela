// The looks of cloud lit by the light volume. Any stage may call these. The test's LookMirror repeats them in Java.
#include <candela:cloud_light_volume.glsl>

struct CloudPoint {
    vec3 p;          // relative to the camera, world axes
    vec3 normal;     // of the face
    float height;    // world height
    float up;        // 0 at this cloud's base, 1 at its top
    float thickness; // 1 - exp(-tau / 4): 0 a wisp or thin edge, near 1 a storm
};

// The light on a face is read half a cell out along its normal, so a tower's far side reads the shade behind it.
vec3 cloud_light_face(vec3 p, vec3 normal) {
    return cloud_light(p + normal * CloudLightSky.w * 0.5);
}

// Light scattered many times: weaker copies that fall off more slowly. A storm and more drama keep less of them.
float cl_soft(float share, float storm, float drama) {
    float keep = clamp(1.0 - 0.6 * storm - 0.35 * (drama - 1.0), 0.0, 1.0);
    float wide = 0.4 * keep * pow(share, 0.4), wider = 0.15 * keep * pow(share, 0.15);
    return (share + wide + wider) / (1.0 + 0.55 * keep);
}

// The sun's colour by its height as this cloud sees it: violet, orange, gold, warm cream.
vec3 cl_sun_colour(float lift) {
    vec3 c = mix(vec3(0.66, 0.20, 0.36), vec3(1.20, 0.46, 0.16), smoothstep(-0.10, 0.02, lift));
    c = mix(c, vec3(1.18, 0.78, 0.36), smoothstep(0.02, 0.20, lift));
    return mix(c, vec3(1.0, 0.89, 0.68), smoothstep(0.20, 0.50, lift));
}

// Sky light: blue by day, violet at dusk and warm towards the low sun, deep blue at night.
vec3 cl_ambient(float up, float sunY, float toward, float lift) {
    float day = smoothstep(-0.18, 0.25, lift);
    float dusk = (1.0 - smoothstep(0.08, 0.45, abs(sunY))) * smoothstep(-0.28, -0.04, lift);
    vec3 noon = mix(vec3(0.39, 0.46, 0.65), vec3(0.50, 0.56, 0.70), up);
    vec3 sky = mix(vec3(0.050, 0.065, 0.120), mix(noon, CloudLightSky.rgb, 0.15), day);
    vec3 evening = mix(vec3(0.27, 0.28, 0.55), vec3(0.46, 0.31, 0.40), toward) * (0.75 + 0.35 * up);
    return mix(sky, evening * (0.35 + 0.65 * day), dusk * 0.9);
}

// Forward scattering: how much brighter than side-on, for the cosine between the view and the light.
float cl_rim(float c) {
    float forward = 0.36 / pow(1.64 - 1.6 * c, 1.5);
    return max(forward - 0.171, 0.0) * 0.03;
}

// The glow of a flash inside cloud: falls with distance, strong in the thick, weak on the skin.
float cl_flash(vec4 flash, vec3 p, float inside) {
    return flash.w * exp(-distance(flash.xyz, p) / 110.0) * (0.25 + 0.75 * inside);
}

// How much the fair daytime tones apply: a high sun, no rain.
float cl_noon(float sunY, bool moon) {
    return moon ? 0.0 : smoothstep(0.22, 0.55, sunY) * (1.0 - max(CloudLightWeather.x, CloudLightWeather.y));
}

// Far cloud takes the horizon's colour; high cloud is seen through thinner air.
vec3 cloud_light_haze(vec3 colour, vec3 p, float height, vec3 horizon) {
    float thick = mix(1.0, 0.35, smoothstep(100.0, 450.0, height));
    // By day near cloud keeps its own white: the haze starts farther out.
    float far = max(length(p.xz) - 700.0 * cl_noon(CloudLightDir.y, CloudLightDir.w > 0.5), 0.0);
    return mix(colour, horizon, 1.0 - exp(-far * thick / 2600.0));
}

vec3 cl_roll(vec3 colour) {
    float peak = max(colour.r, max(colour.g, colour.b));
    if (peak > 0.8) colour *= (0.8 + 0.195 * (1.0 - exp(-(peak - 0.8) / 0.3))) / peak;
    return colour;
}

// Optical depth back from the thickness.
float cl_tau(float thickness) {
    return -4.0 * log(1.0 - min(thickness, 0.98));
}

// Underside against sunlit top, by optical depth: the light that comes through and is scattered back. A thin cloud is as
// bright below as above, a fair one a step darker, a thick one dark.
float cl_through(float tau) {
    return 1.0 - 0.06 * smoothstep(0.8, 2.0, tau) - 0.16 * smoothstep(2.0, 4.5, tau) - 0.08 * smoothstep(4.5, 6.0, tau)
        - 0.23 * smoothstep(6.0, 12.0, tau);
}

// Fair daytime tones: neutral white where thin; thicker, white tops with a touch of cream, sides a step down (those
// towards the sun brighter) and grey undersides. Cloud between the point and the sun turns lit faces grey.
vec3 cl_day(CloudPoint at, vec3 light, vec3 toLight) {
    float tau = cl_tau(at.thickness);
    float body = smoothstep(1.0, 3.0, tau), dark = smoothstep(4.5, 8.0, tau);
    vec3 top = mix(vec3(1.0, 1.0, 0.985), vec3(1.0, 0.952, 0.840), body);
    vec3 under = vec3(0.965) * mix(vec3(1.0, 1.0, 0.985), vec3(0.965, 0.997, 1.075), smoothstep(2.0, 8.0, tau)) * cl_through(tau);
    under *= 1.0 - 0.12 * (1.0 - light.z) * dark;
    if (at.normal.y < -0.5) return under;
    float shade = 1.0 - smoothstep(0.1, 0.8, light.x);
    vec3 lit = top;
    if (at.normal.y < 0.5) {
        vec3 side = mix(vec3(0.845, 0.830, 0.810), vec3(0.960, 0.905, 0.805), smoothstep(-0.6, 0.6, dot(at.normal, toLight)));
        side = mix(top * 0.995, side, body);
        lit = mix(mix(under, side, mix(0.5, 0.2, dark)), side, at.up);
    }
    return mix(lit, vec3(0.68, 0.69, 0.73), shade * (0.35 + 0.65 * at.thickness) * smoothstep(0.8, 4.0, tau));
}

// The colour of a point of cloud, light already read with cloud_light_face (or cloud_light per pixel).
vec3 cloud_light_colour(CloudPoint at, vec3 light) {
    bool moon = CloudLightDir.w > 0.5;
    vec3 toLight = CloudLightDir.xyz;
    float sunY = moon ? -toLight.y : toLight.y;
    float drama = CloudLightWeather.w;
    vec3 view = normalize(at.p);
    float lift = sunY + clamp(at.height - 64.0, 0.0, 480.0) * 0.0002;
    float toward = smoothstep(-0.8, 0.8, dot(view.xz, vec2(toLight.x >= 0.0 != moon ? 1.0 : -1.0, 0.0)));
    float storm = max(CloudLightWeather.x * 0.6, CloudLightWeather.y) * (1.0 - light.z);
    float thin = 1.0 - at.thickness;
    vec3 direct = moon ? vec3(0.20, 0.27, 0.44) * CloudLightWeather.z : cl_sun_colour(lift) * smoothstep(-0.20, -0.04, lift);

    float facing = max((dot(at.normal, toLight) + 0.3) / 1.3, 0.0);
    // Light comes down through thin cloud, and a low sun reaches under the bases.
    float low = 1.0 - smoothstep(0.02, 0.30, sunY);
    if (at.normal.y < -0.5) facing += 0.55 * thin * thin + (moon ? 0.0 : 0.55 * low * (1.0 - 0.6 * at.thickness));
    // Away from a low sun the light turns rose.
    if (!moon) direct = mix(direct, direct * vec3(0.95, 0.74, 1.35) + vec3(0.08, 0.01, 0.08), low * (1.0 - toward));
    float soft = cl_soft(light.x, storm, drama);

    // Dark heavy bases: little sky reaches under thick cloud.
    float buried = drama * (0.55 * (1.0 - light.z) + 0.25 * (1.0 - at.up) * at.thickness);
    vec3 ambient = cl_ambient(at.up, sunY, toward, lift) * clamp(1.0 - buried, 0.2, 1.0) * (1.0 - 0.6 * storm);
    ambient += vec3(0.07, 0.06, 0.04) * max(-at.normal.y, 0.0) * smoothstep(0.0, 0.3, sunY) * (1.0 - at.thickness);

    vec3 colour = ambient + direct * facing * soft * 0.82;
    float c = dot(view, toLight);
    // Powder: thin edges a little darker with the light behind the viewer.
    float noon = cl_noon(sunY, moon);
    colour *= 1.0 - 0.2 * thin * smoothstep(0.0, 1.0, -c);
    vec3 rim = direct * cl_rim(c) * thin * thin * light.x * drama;
    colour += rim;
    // In rain and storm the cloud that holds much water is dark below.
    float dim = max(CloudLightWeather.x * 0.7, CloudLightWeather.y) * smoothstep(2.0, 11.0, cl_tau(at.thickness));
    colour *= 1.0 - dim * (at.normal.y < -0.5 ? 0.55 : 0.1 + 0.4 * (1.0 - at.up));
    float inside = max(light.y, 1.0 - light.z);
    vec3 flash = vec3(0.75, 0.80, 1.0) * (cl_flash(CloudLightFlash0, at.p, inside) + cl_flash(CloudLightFlash1, at.p, inside));
    // The day tones are set as they are to be seen, so they skip the roll off.
    return mix(cl_roll(colour + flash), min(cl_day(at, light, toLight) + rim + flash, 1.0), noon);
}
