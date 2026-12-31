package dev.candela.weather.local;

import dev.candela.weather.model.MountainWind;

/** What mountains and seas add to the global wind, from the large landforms. */
final class LargeWind {
	private static final double SEA_GAIN = 0.8;
	private static final double[] SEA_WEIGHT = {0.35, 0.25, 0.18, 0.13, 0.09};
	private static final int SEA_STEP = 128;

	private LargeWind() {
	}

	private static final int SLOPE_REACH = 64;
	private static final double DRAFT = 2;

	/**
	 * Writes the wind at a place into {@code out}. Sea air is stronger and fades as it travels over land; mountains
	 * do the rest, see {@link MountainWind}; without {@code mountains} only slopes draw air up by day and let it run down
	 * by night, as below High quality. {@code dayTicks} is the time of day, sunrise at 0.
	 */
	static void at(Landform land, double x, double z, double windX, double windZ, double dayTicks, boolean mountains,
			double[] out) {
		at(land, x, z, windX, windZ, dayTicks, mountains, 1, out);
	}

	/** The same with {@code clear} 0..1 the open sky, for the winds the sun drives. */
	static void at(Landform land, double x, double z, double windX, double windZ, double dayTicks, boolean mountains,
			double clear, double[] out) {
		double speed = Math.hypot(windX, windZ);
		double dirX = speed > 0 ? windX / speed : 1, dirZ = speed > 0 ? windZ / speed : 0;
		double sea = 0;
		for (int i = 0; i < SEA_WEIGHT.length; i++) {
			sea += SEA_WEIGHT[i] * land.water(x - dirX * i * SEA_STEP, z - dirZ * i * SEA_STEP);
		}
		double gain = 1 + SEA_GAIN * sea;
		if (mountains) {
			MountainWind.at(land::height, land::water, x, z, windX * gain, windZ * gain, dayTicks, clear, out);
			return;
		}
		double slopeX = (land.height(x + SLOPE_REACH, z) - land.height(x - SLOPE_REACH, z)) / (2.0 * SLOPE_REACH);
		double slopeZ = (land.height(x, z + SLOPE_REACH) - land.height(x, z - SLOPE_REACH)) / (2.0 * SLOPE_REACH);
		double steep = Math.hypot(slopeX, slopeZ);
		double draft = steep > 1.0e-6 ? DRAFT * Math.min(steep * 4, 1) * Math.sin(dayTicks * Math.PI / 12000) / steep : 0;
		out[0] = windX * gain + slopeX * draft;
		out[1] = windZ * gain + slopeZ * draft;
	}
}
