package dev.candela.weather.wind;

import org.jspecify.annotations.Nullable;

/**
 * For tests: one steady wind instead of the world's, so that a shot does not depend on the weather seed. The property
 * {@value #PROPERTY} holds the velocity as {@code x,z} in blocks per second. Read every frame.
 */
public final class FixedWind {
	public static final String PROPERTY = "candela.testWind";

	/** Velocity in blocks per second. */
	public record Velocity(double x, double z) {
		/** How far the air has travelled since tick zero. */
		public double offsetX(double ticks) {
			return x * ticks / 20.0;
		}

		public double offsetZ(double ticks) {
			return z * ticks / 20.0;
		}
	}

	private FixedWind() {
	}

	public static @Nullable Velocity get() {
		String value = System.getProperty(PROPERTY);
		if (value == null) return null;
		int comma = value.indexOf(',');
		return new Velocity(Double.parseDouble(value.substring(0, comma)), Double.parseDouble(value.substring(comma + 1)));
	}
}
