package dev.candela.weather.model;

/**
 * Haze from the local moisture and dust: slow from about 60 percent humidity, steep above 85, washed out by rain.
 * Fog adds on top from nothing, so there is no step between them.
 */
public final class Haze {
	/** Extinction per block of clean air, and of the thickest fog. [A] */
	public static final double CLEAN = 0.0003;
	public static final double THICKEST_FOG = Water.extinction(Water.FOG, 1);
	/** Blocks over which damp and dry haze thin out with height. */
	private static final double DAMP_DEPTH = 80;
	private static final double DUST_DEPTH = 220;

	private Haze() {
	}

	static void fill(Column column, double washed) {
		double humidity = column.relativeHumidity();
		double kept = 1 - 0.6 * washed;
		double damp = 0.0005 * Curves.smooth(0.58, 0.95, humidity) + 0.004 * Curves.smooth(0.84, 1.02, humidity)
				+ 0.0003 * column.salt;
		double dust = 0.0012 * column.dust;
		column.haze = CLEAN + (damp + dust) * kept;
		column.hazeDust = dust * kept;
		double brown = column.hazeDust / column.haze;
		column.hazeRed = Curves.lerp(0.80, 0.86, brown);
		column.hazeGreen = Curves.lerp(0.85, 0.69, brown);
		column.hazeBlue = Curves.lerp(0.93, 0.47, brown);
	}

	/** Extinction per block a height above the ground, haze and fog together. */
	public static double extinction(Column column, double above) {
		double up = Math.max(0, above);
		double haze = CLEAN + (column.haze - column.hazeDust - CLEAN) * StrictMath.exp(-up / DAMP_DEPTH)
				+ column.hazeDust * StrictMath.exp(-up / DUST_DEPTH);
		double top = column.fogHeight;
		return haze + Water.extinction(column.fogWater, 1) * (1 - Curves.smooth(0.7 * top, 1.3 * top, up));
	}
}
