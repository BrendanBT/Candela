package dev.candela.weather.light;

/**
 * The direct light: the sun, or the moon once no sun reaches any height. Both move in the east-west upright plane.
 *
 * @param x    towards the light, east
 * @param y    towards the light, up; a little below zero at sunset, when cloud is lit from underneath
 * @param moon whether this is the moon
 */
public record LightSun(float x, float y, boolean moon) {
	/** The sun's height below which the moon takes over: no level sees the sun there. */
	public static final float SWITCH = -0.2F;

	/** From the game's sun angle in radians. */
	public static LightSun of(double angle) {
		float x = (float) -Math.sin(angle), y = (float) Math.cos(angle);
		return y > SWITCH ? new LightSun(x, y, false) : new LightSun(-x, -y, true);
	}

	/** How far the horizon lies below level at a height: high cloud keeps the sun longer. */
	public static float dip(double height) {
		return (float) Math.clamp(0.02 + 0.00035 * (height - 64), 0.02, 0.17);
	}

	/** 0 once the earth hides the light from this height, 1 in full view. */
	public float seenFrom(double height) {
		float t = Math.clamp((y + dip(height) + 0.03F) / 0.06F, 0, 1);
		return t * t * (3 - 2 * t);
	}
}
