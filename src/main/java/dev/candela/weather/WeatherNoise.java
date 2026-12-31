package dev.candela.weather;

/** Seeded 2D noise. Nothing here allocates, so it is safe in tight loops and on any thread. */
public final class WeatherNoise {
	private static final double DIAGONAL = Math.sqrt(0.5);
	private static final double[] GRADIENT_X = {1, DIAGONAL, 0, -DIAGONAL, -1, -DIAGONAL, 0, DIAGONAL};
	private static final double[] GRADIENT_Z = {0, DIAGONAL, 1, DIAGONAL, 0, -DIAGONAL, -1, -DIAGONAL};

	private WeatherNoise() {
	}

	/** The SplitMix64 finaliser: every input bit reaches every output bit. */
	public static long mix(long value) {
		value = (value ^ value >>> 30) * 0xBF58476D1CE4E5B9L;
		value = (value ^ value >>> 27) * 0x94D049BB133111EBL;
		return value ^ value >>> 31;
	}

	public static long hash(long seed, long x, long z) {
		return mix(mix(seed + x * 0x9E3779B97F4A7C15L) + z * 0xD1B54A32D192ED03L);
	}

	/** Value noise in 0..1 with one cell per unit. */
	public static double value(long seed, double x, double z) {
		double floorX = Math.floor(x);
		double floorZ = Math.floor(z);
		long cellX = (long) floorX;
		long cellZ = (long) floorZ;
		double u = fade(x - floorX);
		double v = fade(z - floorZ);
		double near = lerp(u, unit(hash(seed, cellX, cellZ)), unit(hash(seed, cellX + 1, cellZ)));
		double far = lerp(u, unit(hash(seed, cellX, cellZ + 1)), unit(hash(seed, cellX + 1, cellZ + 1)));
		return lerp(v, near, far);
	}

	/** Gradient noise in -1..1 with one cell per unit. */
	public static double gradient(long seed, double x, double z) {
		double floorX = Math.floor(x);
		double floorZ = Math.floor(z);
		long cellX = (long) floorX;
		long cellZ = (long) floorZ;
		double fx = x - floorX;
		double fz = z - floorZ;
		double u = fade(fx);
		double near = lerp(u, slope(hash(seed, cellX, cellZ), fx, fz), slope(hash(seed, cellX + 1, cellZ), fx - 1, fz));
		double far = lerp(u, slope(hash(seed, cellX, cellZ + 1), fx, fz - 1), slope(hash(seed, cellX + 1, cellZ + 1), fx - 1, fz - 1));
		// Unit gradients reach at most the square root of a half.
		return lerp(fade(fz), near, far) / DIAGONAL;
	}

	/** Value noise octaves in 0..1, each twice as fine and half as strong as the one before. */
	public static double octaves(long seed, double x, double z, int count) {
		double sum = 0;
		double total = 0;
		double weight = 1;
		double scale = 1;
		for (int octave = 0; octave < count; octave++) {
			sum += weight * value(seed + octave, x * scale, z * scale);
			total += weight;
			weight *= 0.5;
			scale *= 2;
		}
		return total > 0 ? sum / total : 0;
	}

	private static double unit(long hash) {
		return (hash >>> 11) * 0x1.0p-53;
	}

	private static double slope(long hash, double x, double z) {
		int index = (int) (hash >>> 61);
		return GRADIENT_X[index] * x + GRADIENT_Z[index] * z;
	}

	private static double fade(double t) {
		return t * t * t * (t * (t * 6 - 15) + 10);
	}

	private static double lerp(double t, double a, double b) {
		return a + t * (b - a);
	}
}
