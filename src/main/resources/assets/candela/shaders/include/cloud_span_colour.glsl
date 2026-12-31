// The colour of the simulated clouds at High and Extreme: the light volume's looks, the haze, and a little variety.
#include <minecraft:fog.glsl>
#include <candela:cloud_light.glsl>

// tint: xy the place in the world as two angles, z how moist the column is, w blocks above the low deck.
vec3 span_cloud(CloudPoint at, vec3 light, vec4 tint) {
    vec3 colour = cloud_light_colour(at, light);
    // Groups hundreds of blocks across differ a little in warmth and brightness; moist ones lean blue, dry ones cream.
    float day = smoothstep(0.1, 0.4, CloudLightDir.y) * (1.0 - CloudLightDir.w) * (1.0 - CloudLightWeather.y);
    float warm = sin(tint.x * 7.0 + 1.0) * sin(tint.y * 5.0 + 2.0);
    float pale = sin(tint.x * 11.0 + tint.y * 9.0);
    // Thin cloud stays a neutral white by day.
    float body = mix(1.0, smoothstep(0.25, 0.6, at.thickness), day);
    colour *= 1.0 + body * day * (warm * vec3(0.040, 0.005, -0.040) + pale * 0.035);
    colour *= mix(vec3(1.0), mix(vec3(1.015, 1.0, 0.975), vec3(0.96, 0.985, 1.02), tint.z), body);
    if (tint.w > 0.0 && tint.w < 150.0) colour *= mix(vec3(1.0), vec3(0.965, 0.985, 1.015), day * body);
    // The horizon's colour is the game's fog colour.
    return cloud_light_haze(colour, at.p, at.height, FogColor.rgb);
}
