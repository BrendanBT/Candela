package dev.candela.weather.model;

import java.util.function.DoubleBinaryOperator;

/** Where the water lies round a place, and the sea or lake breeze it makes: a matter of shares of land and water. */
final class Breeze {
	private static final double[] REACH = {96, 224, 448, 640};
	private static final double[][] AROUND = {{1, 0}, {0.7071, 0.7071}, {0, 1}, {-0.7071, 0.7071}, {-1, 0},
			{-0.7071, -0.7071}, {0, -1}, {0.7071, -0.7071}};
	/** Fastest breeze onto land by day and off it by night, blocks per second. */
	private static final double SEA = 3.5;
	private static final double LAND = 1.4;

	private static final ThreadLocal<double[]> SCRATCH = ThreadLocal.withInitial(() -> new double[3]);

	private Breeze() {
	}

	/** Three numbers of this thread's to have {@link #water} written into, so that none are made for each column. */
	static double[] scratch() {
		return SCRATCH.get();
	}

	/**
	 * Writes into {@code out} the way to the water (length 0..1, how one sided it lies) and, third, the share of water
	 * some hundreds of blocks round. The breeze reaches farther inland as the day goes on.
	 */
	static void water(DoubleBinaryOperator water, double x, double z, double dayTicks, double[] out) {
		double inland = Curves.smooth(4000, 9000, dayTicks) * (1 - Curves.smooth(12000, 14000, dayTicks));
		double gx = 0, gz = 0, share = 0, weights = 0, far = 0, farWeights = 0;
		for (int ring = 0; ring < REACH.length; ring++) {
			double weight = ring < 2 ? 1 : ring == 2 ? 0.4 + 0.6 * inland : inland;
			if (weight <= 0) continue;
			for (double[] to : AROUND) {
				double wet = water.applyAsDouble(x + to[0] * REACH[ring], z + to[1] * REACH[ring]);
				gx += weight * wet * to[0];
				gz += weight * wet * to[1];
				share += weight * wet;
				if (ring > 0) far += weight * wet;
			}
			weights += weight * AROUND.length;
			if (ring > 0) farWeights += weight * AROUND.length;
		}
		// A half plane of water gives about 0.64 here.
		double scale = 2 / weights / 0.4;
		gx *= scale;
		gz *= scale;
		double length = Math.hypot(gx, gz);
		// Under 300 blocks across it is too small to count.
		double size = Curves.smooth(0.03, 0.14, far / farWeights);
		double keep = size / Math.max(1, length);
		out[0] = gx * keep;
		out[1] = gz * keep;
		out[2] = far / farWeights;
	}

	/** Breeze speed away from the water: positive by day, negative by night, none under cloud or in a strong wind. */
	static double speed(double dayTicks, double flat, double clear) {
		double day = Curves.smooth(3000, 7500, dayTicks) * (1 - Curves.smooth(10500, 13500, dayTicks));
		double night = Curves.smooth(13500, 17000, dayTicks) * (1 - Curves.smooth(21500, 23800, dayTicks));
		return (SEA * day - LAND * night) * clear * (1 - Curves.smooth(5, 7, flat));
	}
}
