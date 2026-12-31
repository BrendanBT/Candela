// The haze that lies where the curve lets the land fall away, and how far land and sea are lost in it.
// Needs lighting.glsl.

// Share of the sky's colour laid over a point. position is as drawn, from the camera. Nothing before the drop starts,
// thickest at the line, less up high so feet go first and peaks last. Rain (Weather.x) or thick haze
// (LightDirDensity.w) make it dense, dry air leaves a veil.
float drop_veil(vec3 position) {
    float drop = horizon_drop(length(position.xz), Horizon);
    if (drop <= 0.0) {
        return 0.0;
    }
    float share = min(drop / horizon_drop(Horizon.z, Horizon), 1.0);
    // From the ground the whole drop is a few rows of pixels, so the haze comes in sooner there.
    share = mix(sqrt(share), share, height_share());
    float above = HeightParams.x + position.y + drop - HeightParams.y;
    float damp = max(Weather.x, clamp((LightDirDensity.w - 0.0012) * 150.0, 0.0, 1.0));
    // Lighter from height, where the curve is to be seen.
    return Horizon.w * mix(mix(0.65, 0.3, height_share()), 0.9, damp) * share * (1.0 - 0.6 * smoothstep(8.0, 160.0, above));
}

// How far distant land and sea are lost in the sky. From the ground they go early, or shores pale as the sky leave
// dots. From height they keep their colour longer, so that the curve of the sea can be seen.
float drop_gone(float d) {
    float gone = horizon_fade(d, Horizon);
    float late = Horizon.y > 0.0 ? Horizon.w * smoothstep(max(Horizon.x, Horizon.z * 0.76), Horizon.z, d) : 0.0;
    return mix(gone * (2.0 - gone), late, height_share());
}
