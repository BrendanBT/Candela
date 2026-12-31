package dev.candela.weather.model;

import dev.candela.weather.WeatherNoise;
import dev.candela.weather.WindLayer;

/** Highs and lows carried by the steering wind, about 4000 blocks across. */
public final class Pressure {
	private static final double SCALE = 4000;

	private Pressure() {
	}

	/** -1 deep low to 1 strong high, before any front. */
	static double at(Sources sources, Drift drift, double x, double z) {
		double u = (x - drift.offsetX[WindLayer.MID.ordinal()]) / SCALE;
		double v = (z - drift.offsetZ[WindLayer.MID.ordinal()]) / SCALE;
		long seed = sources.seed() ^ 0x50524553L;
		double value = WeatherNoise.gradient(seed, u, v) + 0.5 * WeatherNoise.gradient(seed + 1, u * 2, v * 2);
		return Math.clamp(value * 1.4, -1, 1);
	}
}
