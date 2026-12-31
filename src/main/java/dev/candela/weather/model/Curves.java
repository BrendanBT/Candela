package dev.candela.weather.model;

/** Small shared arithmetic. */
public final class Curves {
	private Curves() {
	}

	/** 0 below {@code from}, 1 above {@code to}, smooth between. */
	public static double smooth(double from, double to, double value) {
		double t = Math.clamp((value - from) / (to - from), 0, 1);
		return t * t * (3 - 2 * t);
	}

	public static double lerp(double a, double b, double t) {
		return a + (b - a) * t;
	}
}
