package dev.candela;

/**
 * The game's Brightness option as a lift of the shadows of the finished picture. The same curve is in
 * shaders/include/brightness.glsl; anything that previews brightness has to use one of the two.
 * Levels are display values from 0 to 1. Black stays black, bright parts stay as they are, and brighter still comes out
 * brighter. At 50%, the default, nothing changes.
 */
public final class Brightness {
	/** About up to which level the lift is felt. */
	private static final float KNEE = 0.125F;

	private Brightness() {
	}

	/** The slider, 0 to 1, as the strength the curve takes. Upwards the curve keeps at least 0.59 of the
	 * contrast anywhere; above 7 it would fold back. */
	public static float strength(double gamma) {
		float away = (float) gamma * 2.0F - 1.0F;
		return away * (away > 0.0F ? 3.0F : 0.7F);
	}

	public static float apply(float level, double gamma) {
		double lift = Math.max(Math.exp(-level / KNEE) - Math.exp(-1.0F / KNEE), 0.0);
		return level * (1.0F + strength(gamma) * (float) lift);
	}
}
