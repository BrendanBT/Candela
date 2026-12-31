package dev.candela.weather.model;

import java.util.function.DoubleBinaryOperator;

/** How the shape of the land steers the low wind: valleys, blocked flow and the air on slopes. */
final class Relief {
	/** Half widths looked across for valley walls, and the unit vectors of the four ways across. */
	private static final double WALL = 128;
	private static final double[][] ACROSS = {{1, 0}, {0.7071, 0.7071}, {0, 1}, {-0.7071, 0.7071}};
	/** Fastest slope wind up by day and down by night, blocks per second. */
	private static final double UP = 2;
	private static final double DOWN = 3;

	private Relief() {
	}

	/**
	 * Turns {@code out} along a valley's axis and, where stable air is too slow to climb the hill ahead, along the
	 * hill. {@code flat} is the speed over flat land.
	 */
	static void turn(DoubleBinaryOperator height, double x, double z, double dirX, double dirZ, double flat, double dayTicks,
			double[] out) {
		double block = blocked(height, x, z, dirX, dirZ, flat, dayTicks);
		if (block > 0) {
			double aheadX = x + dirX * 128, aheadZ = z + dirZ * 128;
			double gx = height.applyAsDouble(aheadX + 64, aheadZ) - height.applyAsDouble(aheadX - 64, aheadZ);
			double gz = height.applyAsDouble(aheadX, aheadZ + 64) - height.applyAsDouble(aheadX, aheadZ - 64);
			double rise = Math.hypot(gx, gz);
			double into = rise > 1e-6 ? (out[0] * gx + out[1] * gz) / rise : 0;
			if (into > 0) {
				double cut = 0.85 * block * Curves.smooth(3, 12, rise) * into;
				double newX = out[0] - cut * gx / rise, newZ = out[1] - cut * gz / rise;
				double keep = Math.hypot(out[0], out[1]) / Math.max(1e-9, Math.hypot(newX, newZ));
				out[0] = newX * keep;
				out[1] = newZ * keep;
			}
		}
		valley(height, x, z, out);
	}

	/** 0..1: the hill ahead is taller than about 40 times the wind, in the stable air of night and morning. */
	static double blocked(DoubleBinaryOperator height, double x, double z, double dirX, double dirZ, double flat,
			double dayTicks) {
		double here = height.applyAsDouble(x, z);
		double tall = Math.max(height.applyAsDouble(x + dirX * 96, z + dirZ * 96),
				height.applyAsDouble(x + dirX * 256, z + dirZ * 256)) - here;
		if (tall <= 12) return 0;
		double stable = 1 - 0.5 * Curves.smooth(1000, 5000, dayTicks) * (1 - Curves.smooth(9000, 13000, dayTicks));
		return Curves.smooth(0.4, 1.0, tall / (40 * Math.max(0.5, flat))) * stable;
	}

	/** Takes most of the wind across a valley away, by how much higher both sides stand. */
	private static void valley(DoubleBinaryOperator height, double x, double z, double[] out) {
		double here = height.applyAsDouble(x, z);
		double c = 0, d = 0;
		for (double[] n : ACROSS) {
			double walls = Math.min(height.applyAsDouble(x + n[0] * WALL, z + n[1] * WALL),
					height.applyAsDouble(x - n[0] * WALL, z - n[1] * WALL)) - here;
			double w = Curves.smooth(12, 90, walls);
			c += w * (n[0] * n[0] - n[1] * n[1]);
			d += w * 2 * n[0] * n[1];
		}
		double much = Math.sqrt(c * c + d * d);
		if (much <= 0) return;
		double scale = 0.5 * 0.85 / Math.max(1, much);
		double vx = out[0], vz = out[1];
		out[0] -= scale * (much * vx + c * vx + d * vz);
		out[1] -= scale * (much * vz + d * vx - c * vz);
	}

	/**
	 * Slope wind, up positive: up from mid morning, down strongest in the evening and early night; off in a blowing wind
	 * and under cloud. {@code clear} is 0..1.
	 */
	static double draft(double dayTicks, double flat, double clear) {
		double up = UP * Curves.smooth(500, 6000, dayTicks) * (1 - Curves.smooth(8000, 11500, dayTicks));
		double down = DOWN * Curves.smooth(11000, 12500, dayTicks) * (1 - 0.2 * Curves.smooth(15000, 22000, dayTicks))
				* (1 - Curves.smooth(22500, 24000, dayTicks));
		return (up - down) * clear * (1 - Curves.smooth(1, 2.5, flat));
	}
}
