package dev.candela.weather.model;

/**
 * The air that has come from far off at three levels, taking on each surface it passes. Only departures from the air of
 * this place come out, so a land all of one climate keeps its measured means. Reused.
 */
final class AirMass {
	private static final double[] REACH = {1500, 4000, 8000};
	private static final int SAMPLES = 8;
	/** The air comes as a wide body: each place along its way is taken this share of the distance to both sides too. */
	private static final double WIDE = 0.2;
	/** Seconds in which the air takes on the warmth of the ground under it, at each level; the damp takes three times. */
	private static final double[] MEMORY = {470, 750, 1500};

	/** Numbers that {@link #store} writes. */
	static final int VALUES = 12;

	/** How much warmer and drier than here the air is, at each level. */
	final double[] warmer = new double[3];
	final double[] drier = new double[3];
	/** How much the source strengths of the free and the upper air differ where it came from. */
	final double[] source = new double[2];
	/** 0..1 lid of hot dry air from a desert or high plain upwind, and the share of it that is a desert's. */
	double lid;
	double dust;
	/** 0..1 warm sea far up the low air's way, more than here. */
	double sea;
	/** A large range upwind with wind enough to stand a low behind it, over what is usual here: -1..1. */
	double lee;

	private final float[] there = new float[ClimateRows.VALUES];

	void clear() {
		for (int i = 0; i < 3; i++) warmer[i] = drier[i] = 0;
		source[0] = source[1] = lid = dust = sea = lee = 0;
	}

	void store(float[] out, int from) {
		for (int i = 0; i < 3; i++) {
			out[from + i] = (float) warmer[i];
			out[from + 3 + i] = (float) drier[i];
		}
		out[from + 6] = (float) lid;
		out[from + 7] = (float) dust;
		out[from + 8] = (float) sea;
		out[from + 9] = (float) lee;
		out[from + 10] = (float) source[0];
		out[from + 11] = (float) source[1];
	}

	/** Takes what {@link #store} wrote, or a mix of it. */
	void load(double[] in, int from) {
		for (int i = 0; i < 3; i++) {
			warmer[i] = in[from + i];
			drier[i] = in[from + 3 + i];
		}
		lid = in[from + 6];
		dust = in[from + 7];
		sea = in[from + 8];
		lee = in[from + 9];
		source[0] = in[from + 10];
		source[1] = in[from + 11];
	}

	void at(Ground ground, Drift drift, long time, double hour, double x, double z, float[] here, double usualX,
			double usualZ) {
		clear();
		double temperature = ClimateRows.temperature(here, time, hour);
		double spread = ClimateRows.depression(here, hour);
		double height = ground.farHeight(x, z);
		double water = ground.farWater(x, z);
		for (int level = 0; level < 3; level++) {
			double windX = drift.velocityX[level], windZ = drift.velocityZ[level];
			double speed = Math.max(0.2, Math.sqrt(windX * windX + windZ * windZ));
			double step = REACH[level] / SAMPLES;
			double seconds = step / speed;
			double warmth = StrictMath.exp(-seconds / MEMORY[level]);
			double damp = StrictMath.exp(-seconds / (1.5 * MEMORY[level]));
			double air = 0, dry = 0, dome = 0, desert = 0, strength = 0;
			// The free air's source strength, then the upper air's.
			int row = level == 1 ? ClimateRows.AIR_U1 : ClimateRows.AIR_U2;
			// From usual air far off: every stretch of the way, the first too, has only its own time to act.
			for (int i = SAMPLES; i >= 1; i--) {
				double t = 0, d = 0, s = 0;
				for (int side = -1; side <= 1; side++) {
					double back = step * i, aside = WIDE * back * side;
					double px = x - (windX * back + windZ * aside) / speed, pz = z - (windZ * back - windX * aside) / speed;
					double known = ground.farKnown(px, pz);
					if (known <= 0 || !ground.farClimate(px, pz, there)) continue;
					double surface = ClimateRows.temperature(there, time, hour);
					double depression = ClimateRows.depression(there, hour);
					t += (surface - temperature) * known / 3;
					d += (depression - spread) * known / 3;
					if (level > 0) s += (there[row] - here[row]) * known / 3;
					if (level != 1) continue;
					// Dry and hot, and drier than the air it rides over.
					double sand = Curves.smooth(7, 13, depression) * Curves.smooth(18, 27, surface)
							* Curves.smooth(1, 5, depression - spread) * known;
					double plain = Curves.smooth(40, 110, ground.farHeight(px, pz) - height) * known;
					desert += sand / (3 * SAMPLES);
					dome += Math.max(sand, plain) / (3 * SAMPLES);
				}
				air = t + (air - t) * warmth;
				dry = d + (dry - d) * damp;
				strength = s + (strength - s) * damp;
			}
			// The last stretch is over this place, which has no departure.
			warmer[level] = air * warmth;
			drier[level] = dry * damp;
			if (level > 0) source[level - 1] = strength * damp;
			if (level == 1) {
				lid = Curves.smooth(0.05, 0.6, dome);
				dust = Curves.smooth(0.05, 0.6, desert);
			}
		}
		double windX = drift.velocityX[0], windZ = drift.velocityZ[0];
		double speed = Math.max(0.2, Math.sqrt(windX * windX + windZ * windZ));
		// A stream is long: its far end lies thousands of blocks up the low wind.
		for (int distance = 2000; distance <= 6000; distance += 2000) {
			double px = x - windX / speed * distance, pz = z - windZ / speed * distance;
			double known = ground.farKnown(px, pz);
			if (known <= 0 || !ground.farClimate(px, pz, there)) continue;
			double warm = Curves.smooth(9, 18, ClimateRows.temperature(there, time, hour));
			sea += known * warm * Math.max(0, ground.farWater(px, pz) - water) / 3;
		}
		sea = Curves.smooth(0, 0.6, sea);
		// What is always there is this place's climate already: only the excess over the usual winds counts.
		double usual = 0;
		for (int turn = -4; turn <= 4; turn++) {
			double cos = StrictMath.cos(Math.toRadians(10 * turn)), sin = StrictMath.sin(Math.toRadians(10 * turn));
			usual += range(ground, x, z, usualX * cos - usualZ * sin, usualX * sin + usualZ * cos, height) / 9;
		}
		lee = (range(ground, x, z, windX / speed, windZ / speed, height) - usual) * Curves.smooth(2, 6, speed);
	}

	/** 0..1 land that rises and falls again before the wind from one direction reaches here. */
	private static double range(Ground ground, double x, double z, double dirX, double dirZ, double height) {
		double beyond = ground.farHeight(x - dirX * 6000, z - dirZ * 6000);
		double sides = Math.max(height, beyond), sum = 0;
		for (int distance = 1500; distance <= 4500; distance += 1500) {
			double px = x - dirX * distance, pz = z - dirZ * distance;
			sum += Curves.smooth(40, 130, ground.farHeight(px, pz) - sides) * ground.farKnown(px, pz) / 3;
		}
		return Curves.smooth(0, 0.5, sum);
	}
}
