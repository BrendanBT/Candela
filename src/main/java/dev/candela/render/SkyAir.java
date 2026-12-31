package dev.candela.render;

/**
 * The part of the sky's physics the CPU needs: how much sunlight reaches a height. The same constants and
 * mapping as sky_physics.glsl. Lengths in km, coefficients per km.
 */
public final class SkyAir {
	public static final double GROUND = 6360, TOP = 6460;
	/** Blocks above sea level stand for this many real metres each; the game's world is a small one. */
	public static final double SCALE = 8;

	private SkyAir() {
	}

	/** Camera height in km for a world height. */
	public static float altitude(double y) {
		return (float) Math.max((y - 63) * SCALE / 1000, 0.001);
	}

	/**
	 * Share of red, green and blue sunlight left at a height, towards a sun of zenith cosine {@code mu}; all 0
	 * once the planet is in the way.
	 */
	public static void transmittance(double altitude, double mu, double haze, double dust, float[] out) {
		double r = GROUND + altitude;
		double low = -Math.sqrt(Math.max(1 - (GROUND / r) * (GROUND / r), 0));
		double t = Math.clamp((mu - low + 0.006) / 0.012, 0, 1);
		double seen = t * t * (3 - 2 * t);
		double up = Math.max(mu, low);
		double length = -r * up + Math.sqrt(Math.max(r * r * (up * up - 1) + TOP * TOP, 0));
		double red = 0, green = 0, blue = 0, from = 0;
		for (int i = 1; i <= 40; i++) {
			double to = length * i * i / 1600.0;
			double mid = 0.5 * (from + to);
			double h = Math.max(Math.sqrt(r * r + mid * mid + 2 * r * up * mid) - GROUND, 0);
			double air = Math.exp(-h / 8), mist = Math.exp(-h / 1.2) * haze * (to - from);
			double ozone = Math.max(0, 1 - Math.abs(h - 25) / 15) * (to - from);
			double step = air * (to - from);
			red += 5.802e-3 * step + 3.996e-3 * mist + 4.40e-3 * mist * (1 - 0.4 * dust) + 0.650e-3 * ozone;
			green += 13.558e-3 * step + 3.996e-3 * mist + 4.40e-3 * mist * (1 + 0.1 * dust) + 1.881e-3 * ozone;
			blue += 33.1e-3 * step + 3.996e-3 * mist + 4.40e-3 * mist * (1 + 0.9 * dust) + 0.085e-3 * ozone;
			from = to;
		}
		out[0] = (float) (Math.exp(-red) * seen);
		out[1] = (float) (Math.exp(-green) * seen);
		out[2] = (float) (Math.exp(-blue) * seen);
	}
}
