#include <candela:air_weight.glsl>

// Share of the air in front of this pixel that is under the open sky. The outdoor haze hangs only there.
float airOpen = 1.0;

// Exact integral of exponential height haze along the view ray.
float optical_depth(float dirY, float distance) {
    float falloff = 1.0 / HeightParams.z;
    // Never thicker than at its base height: from deep down the sky looks as it does from above.
    float atCamera = LightDirDensity.w * airOpen * exp(-clamp((HeightParams.x - HeightParams.y) * falloff, 0.0, 20.0));
    float k = clamp(dirY * falloff * distance, -40.0, 40.0);
    float shape = abs(k) < 1e-3 ? 1.0 - 0.5 * k : (1.0 - exp(-k)) / k;
    return min(atCamera * distance * shape, 20.0);
}

float phase(float cosTheta, float g) {
    float g2 = g * g;
    return (1.0 - g2) / pow(1.0 + g2 - 2.0 * g * cosTheta, 1.5);
}

// Colour of something after the air in front of it. 'lit' is the share of the nearby air that is in the sun.
vec3 through_air(vec3 color, vec3 dir, float distance, float hazeDistance, float lit) {
    if (LightDirDensity.w <= 0.0) {
        return color;
    }
    float haze = 1.0 - exp(-optical_depth(dir.y, hazeDistance));
    float toLight = min(0.35 * phase(dot(dir, LightDirDensity.xyz), LightColorPhase.w), 2.0);
    vec3 glow = LightColorPhase.rgb * toLight;
    
    // Light shafts: sunlight scattered by the air between here and the surface. More sunlit air always means more glow.
    float limit = Shafts.w > 0.5 ? RayMore.w : ShadowParams.x > 0.0 ? ShadowParams.x : Shafts.z;
    float reach = min(distance, min(limit, Shafts.z));
    float thickness = optical_depth(dir.y, reach) / max(reach, 0.01);
    // Emphasise shafts through nearby openings without washing out distant terrain.
    float strength = (AirParams.w >= 3.0 ? 4.5 : 3.5) * (2.0 - smoothstep(30.0, 80.0, reach));
    float nearby = 1.0 - exp(-strength * thickness * air_amount(reach));
    color = mix(color, Display.x > 0.5 ? to_linear(haze_color(dir)) : haze_color(dir), haze);
    // Down in ravines and caves the boosted shafts veil the sky in the opening, so only a gentle share of them stays.
    float buried = smoothstep(4.0, 28.0, HeightParams.y - HeightParams.x);
    vec3 scattered = glow * (nearby * lit * Shafts.y * (1.0 - 0.85 * buried) + 0.6 * max(haze - nearby, 0.0));
    if (Display.x > 0.5) return color + scattered * 0.72;
    color += (1.0 - color) * (1.0 - exp(-scattered));
    return color;
}

// The near volume already includes directional and local light. Only add analytic sunlight beyond it.
vec3 through_grid(vec3 color, vec3 dir, float distance, vec3 scattered) {
    float haze = 1.0 - exp(-optical_depth(dir.y, distance));
    float nearHaze = 1.0 - exp(-optical_depth(dir.y, min(distance, 96.0)));
    float glow = min(0.35 * phase(dot(dir, LightDirDensity.xyz), LightColorPhase.w), 2.0);
    scattered += LightColorPhase.rgb * (glow * 0.6 * max(haze - nearHaze, 0.0));
    color = mix(color, Display.x > 0.5 ? to_linear(haze_color(dir)) : haze_color(dir), haze);
    if (Display.x > 0.5) return color + scattered * 0.72;
    return color + (1.0 - color) * (1.0 - exp(-scattered));
}
