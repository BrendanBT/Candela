package dev.candela.weather.span;

import dev.candela.weather.WeatherNoise;

/**
 * {@link WeatherNoise#value} for a caller that walks across the noise in small steps: the four corners of the noise
 * cell are kept while the walk stays inside it. Gives the same values. One per stream of lookups and per thread.
 */
final class NoiseCursor {
	private long seed;
	private long cellX = Long.MIN_VALUE;
	private long cellZ;
	private double a;
	private double b;
	private double c;
	private double d;

	double value(long seed, double x, double z) {
		double floorX = Math.floor(x), floorZ = Math.floor(z);
		long atX = (long) floorX, atZ = (long) floorZ;
		if (atX != cellX || atZ != cellZ || seed != this.seed) {
			this.seed = seed;
			cellX = atX;
			cellZ = atZ;
			a = corner(seed, atX, atZ);
			b = corner(seed, atX + 1, atZ);
			c = corner(seed, atX, atZ + 1);
			d = corner(seed, atX + 1, atZ + 1);
		}
		double u = fade(x - floorX), v = fade(z - floorZ);
		double near = a + u * (b - a), far = c + u * (d - c);
		return near + v * (far - near);
	}

	private static double corner(long seed, long x, long z) {
		return (WeatherNoise.hash(seed, x, z) >>> 11) * 0x1.0p-53;
	}

	private static double fade(double t) {
		return t * t * t * (t * (t * 6 - 15) + 10);
	}
}
