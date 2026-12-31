package dev.candela.weather.model;

import dev.candela.weather.WeatherNoise;
import java.util.function.DoubleBinaryOperator;

/** What a cold sea and a warm lake do near their shores. */
final class Coast {
	/** How far upwind the lake is looked at, a step at a time. */
	private static final double STEP = 128;
	private static final int STEPS = 7;
	private static final double LAKE = 192;
	private static final double[][] ALONG = {{1, 0}, {0.7071, 0.7071}, {0, 1}, {-0.7071, 0.7071}};

	private Coast() {
	}

	/**
	 * Share of the time added to the usual rain on a lee shore in late autumn and winter: air at 1.5 km some 13 degrees
	 * colder than an unfrozen water that it has crossed for many hundred blocks. Comes in bands along the wind. Server
	 * and client agree on it. {@code offsetX} and {@code offsetZ} are how far the low air has travelled.
	 */
	static double lakeRain(Ground ground, Terrain terrain, long time, double hour, double windX, double windZ, double warmAir,
			float[] scratch, double offsetX, double offsetZ, double x, double z) {
		double year = Math.floorMod(time, (long) ClimateRows.YEAR) / (double) ClimateRows.YEAR;
		// The warmest month is a quarter into the year.
		double season = Curves.smooth(0.5, 0.62, year) * (1 - Curves.smooth(0.9, 0.99, year));
		double speed = Math.sqrt(windX * windX + windZ * windZ);
		if (season <= 0 || speed <= 0.5) return 0;
		DoubleBinaryOperator water = ground::water;
		double land = 1 - Curves.smooth(0, 1, Soft.at(water, x, z));
		if (land <= 0) return 0;
		double dirX = windX / speed, dirZ = windZ / speed, fetch = 0;
		for (int i = 1; i <= STEPS; i++) fetch += Soft.at(water, x - dirX * STEP * i, z - dirZ * STEP * i);
		double much = season * Curves.smooth(0.3, 0.85, fetch / STEPS) * land * Curves.smooth(0.5, 2, speed);
		if (much <= 0) return 0;
		// The water's climate, from four places round the middle of the fetch.
		double u = (x - dirX * STEP * 3) / LAKE, v = (z - dirZ * STEP * 3) / LAKE;
		double i = Math.floor(u), j = Math.floor(v), now = 0, mean = 0;
		for (int corner = 0; corner < 4; corner++) {
			int dx = corner & 1, dz = corner >> 1;
			if (!ground.climate((i + dx) * LAKE, (j + dz) * LAKE, scratch)) return 0;
			double share = (dx == 1 ? u - i : 1 - u + i) * (dz == 1 ? v - j : 1 - v + j);
			now += share * ClimateRows.temperature(scratch, time, hour);
			mean += share * scratch[0];
		}
		double open = Curves.smooth(-4, 3, now);
		double above = mean + 2 - (ClimateRows.temperature(terrain.climate, time, hour) - 9.75 + warmAir);
		return 0.045 * much * open * Curves.smooth(10, 17, above) * (0.2 + 1.6 * bands(windX / speed, windZ / speed,
				x - offsetX * 0.1, z - offsetZ * 0.1));
	}

	/**
	 * 0..1 long streaks along the wind, about 700 blocks apart: four patterns of fixed direction, weighed by how near
	 * the wind is to each, so that a turning wind changes them gently.
	 */
	private static double bands(double dirX, double dirZ, double x, double z) {
		double sum = 0, weights = 0;
		for (int k = 0; k < ALONG.length; k++) {
			double dot = dirX * ALONG[k][0] + dirZ * ALONG[k][1];
			double weight = dot * dot * dot * dot * dot * dot * dot * dot;
			double along = x * ALONG[k][0] + z * ALONG[k][1], across = z * ALONG[k][0] - x * ALONG[k][1];
			sum += weight * WeatherNoise.value(0x4C414B45L + k, across / 350, along / 2500);
			weights += weight;
		}
		return Curves.smooth(0.35, 0.65, sum / weights);
	}

	/** 0..1: how ready a sea at {@code seaTemperature} is to lay fog and grey cloud under the milder air of a coast. */
	static double cold(double seaTemperature) {
		return Curves.smooth(12, 5, seaTemperature);
	}

	/** How many blocks inland the sea fog lies: it rolls in through the evening and burns back by noon. */
	static double reach(double dayTicks) {
		return 500 * (dayTicks >= 9000 ? Curves.smooth(9000, 16000, dayTicks) : 1 - Curves.smooth(500, 5500, dayTicks));
	}
}
