package dev.candela.weather.light;

/** {@code exp(-depth)} from a table, within half a percent: the sweep and the packing ask once a box. */
final class Fade {
	private static final int PER_UNIT = 256, UNITS = 12;
	private static final float[] TABLE = new float[PER_UNIT * UNITS + 1];

	static {
		for (int i = 0; i < TABLE.length; i++) TABLE[i] = (float) Math.exp(-(double) i / PER_UNIT);
	}

	private Fade() {
	}

	/** {@code depth} is not below zero. */
	static float of(float depth) {
		float at = depth * PER_UNIT + 0.5F;
		return at < TABLE.length ? TABLE[(int) at] : 0;
	}
}
