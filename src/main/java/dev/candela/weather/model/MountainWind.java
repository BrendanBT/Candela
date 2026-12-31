package dev.candela.weather.model;

import java.util.function.DoubleBinaryOperator;

/**
 * What mountains do to the wind near the ground, the same for the sky's columns and the local wind: faster over crests
 * and through gaps, a warm fall down steep lee slopes, and slope air rising by day and draining by night. Continuous
 * in place and time, and nothing but the slope air on flat land.
 */
public final class MountainWind {
	private static final int SLOPE_REACH = 64;
	/**
	 * The most a fall down the lee adds and the fastest it makes the wind, blocks per second.
	 */
	private static final double FALL = 7;
	private static final double FALLING = 10.5;
	/** The most there is under a flat wind below 2 blocks a second, and how fast that limit rises above it. */
	private static final double LIGHT = 4;
	private static final double OPENING = 7;

	private MountainWind() {
	}

	/** Writes the wind over {@code height} into {@code out}. {@code dayTicks} is the time of day, sunrise at 0. */
	public static void at(DoubleBinaryOperator height, double x, double z, double windX, double windZ, double dayTicks,
			double[] out) {
		at(height, null, x, z, windX, windZ, dayTicks, 1, out);
	}

	/** The same with breezes off {@code water}, null for none, and {@code clear} 0..1 the open sky. */
	public static void at(DoubleBinaryOperator height, DoubleBinaryOperator water, double x, double z, double windX,
			double windZ, double dayTicks, double clear, double[] out) {
		double speed = Math.hypot(windX, windZ);
		double dirX = speed > 0 ? windX / speed : 1, dirZ = speed > 0 ? windZ / speed : 0;
		double here = height.applyAsDouble(x, z);
		double near = height.applyAsDouble(x - dirX * 96, z - dirZ * 96);
		double far = height.applyAsDouble(x - dirX * 192, z - dirZ * 192);
		double ahead = height.applyAsDouble(x + dirX * 192, z + dirZ * 192);
		double crest = Curves.smooth(12, 100, here - 0.5 * (far + ahead));
		// A broad range rises too gently to show over that span: a wider one finds it.
		double broad = height.applyAsDouble(x - dirX * 512, z - dirZ * 512) + height.applyAsDouble(x + dirX * 512, z + dirZ * 512);
		crest = Math.max(crest, Curves.smooth(20, 120, here - 0.5 * broad) * (1 - Curves.smooth(20, 120, Math.abs(far - ahead))));
		double left = height.applyAsDouble(x - dirZ * 128, z + dirX * 128);
		double right = height.applyAsDouble(x + dirZ * 128, z - dirX * 128);
		double gap = Curves.smooth(12, 90, Math.min(left, right) - here);
		double gain = Math.min(1.79, (1 + 0.8 * crest) * (1 + 0.4 * gap));
		double fall = Math.min(FALL * Curves.smooth(25, 110, Math.max(near - here, 0.85 * (far - here))) * Curves.smooth(0, 4, speed),
				Math.max(0, FALLING - speed * gain));
		double slopeX = (height.applyAsDouble(x + SLOPE_REACH, z) - height.applyAsDouble(x - SLOPE_REACH, z)) / (2 * SLOPE_REACH);
		double slopeZ = (height.applyAsDouble(x, z + SLOPE_REACH) - height.applyAsDouble(x, z - SLOPE_REACH)) / (2 * SLOPE_REACH);
		double steep = Math.hypot(slopeX, slopeZ);
		double draft = steep > 1e-6 ? Relief.draft(dayTicks, speed, clear) / steep : 0;
		// Cold air running down gathers on gentle slopes too.
		draft *= Math.min(1, steep * (draft < 0 ? 12 : 4));
		out[0] = windX * gain + dirX * fall;
		out[1] = windZ * gain + dirZ * fall;
		Relief.turn(height, x, z, dirX, dirZ, speed, dayTicks, out);
		out[0] += slopeX * draft;
		out[1] += slopeZ * draft;
		if (water != null) {
			double[] toWater = Breeze.scratch();
			Breeze.water(water, x, z, dayTicks, toWater);
			double breeze = Breeze.speed(dayTicks, speed, clear);
			out[0] -= toWater[0] * breeze;
			out[1] -= toWater[1] * breeze;
		}
		// Under a light wind the ratios to flat land mean nothing: there the total stays low, and the limit opens
		// steeply from 2 blocks a second.
		double limit = LIGHT + OPENING * Math.max(0, speed - 2);
		double total = Math.hypot(out[0], out[1]);
		if (total > limit) {
			out[0] *= limit / total;
			out[1] *= limit / total;
		}
	}
}
