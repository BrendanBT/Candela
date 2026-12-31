// The same curve as dev.candela.Brightness. What to multiply a display colour of this level by.
float brightness_gain(float level, float strength) {
    // Exactly 1 from white up, so HDR highlights and the peak stay.
    return 1.0 + strength * max(exp(-level / 0.125) - exp(-1.0 / 0.125), 0.0);
}
