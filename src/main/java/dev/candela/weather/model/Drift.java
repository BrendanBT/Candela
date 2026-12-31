package dev.candela.weather.model;

import dev.candela.weather.WindLayer;
import dev.candela.weather.SkyWind;

/**
 * The steering wind at one tick, worked out once: {@link WindModel} sums several sines for every question, and a whole
 * grid of columns asks about the same tick.
 */
final class Drift {
	final double[] offsetX = new double[3];
	final double[] offsetZ = new double[3];
	final double[] velocityX = new double[3];
	final double[] velocityZ = new double[3];
	private static final WindLayer[] LAYERS = WindLayer.values();
	/** The season's swing of temperature in degrees. */
	double season;
	/** {@link DayCycle#warmth}, {@link DayCycle#sun} and the fair day mixed depth, for the day time asked. */
	double warmth;
	double sun;
	double mixedDepth;
	private long time = Long.MIN_VALUE;
	private long day = Long.MIN_VALUE;

	Drift at(SkyWind wind, long now) {
		if (now == time) return this;
		time = now;
		season = 3 * Math.sin(Math.PI * 2 * (now % 2304000) / 2304000.0);
		for (int i = 0; i < LAYERS.length; i++) {
			offsetX[i] = wind.offsetX(LAYERS[i], now);
			offsetZ[i] = wind.offsetZ(LAYERS[i], now);
			velocityX[i] = wind.velocityX(LAYERS[i], now);
			velocityZ[i] = wind.velocityZ(LAYERS[i], now);
		}
		return this;
	}

	Drift day(long dayTime) {
		if (dayTime == day) return this;
		day = dayTime;
		warmth = DayCycle.warmth(dayTime);
		sun = DayCycle.sun(dayTime);
		mixedDepth = DayCycle.mixedDepth(dayTime);
		return this;
	}
}
