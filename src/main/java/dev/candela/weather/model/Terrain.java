package dev.candela.weather.model;

/** What the land upwind and around does to the air over one place. Reused. */
final class Terrain {
	private static final int[] UPWIND = {96, 256, 512};
	/** Where ridges casting a lee are looked for, upwind, and half the spans a windward rise is measured over. */
	private static final int[] RIDGES = {96, 136, 176, 216, 256, 312, 368, 440, 512, 640, 768, 960, 1152};
	private static final int[] RISES = {160, 288};
	private static final double SLOPE = 64;
	private static final int[][] AROUND = {{48, 0}, {-48, 0}, {0, 48}, {0, -48}, {64, 64}, {-64, 64}, {64, -64}, {-64, -64}};

	private final double[] upwind = new double[UPWIND.length];
	double height;
	/** The lower ground the air came up from. */
	double base;
	double water;
	double downfall;
	double temperature;
	double forest;
	double spray;
	double moisture;
	double lift;
	/** 0..1 lee dryness behind higher ground, and 0..1 windward wetness where land rises along the wind. */
	double shadow;
	double upslope;
	/** 0..1 how far below its surroundings the place lies. */
	double hollow;
	double across;
	/** Rise of the land per block east and south. */
	/** The same as {@link #hollow} and {@link #water} averaged over some tens of blocks, so fog has soft edges. */
	double softHollow;
	double softWater;
	double slopeX;
	double slopeZ;

	/** Water over a few tens of blocks: a shore must not show as a line in the air's moisture. */
	private static double around(Ground ground, double x, double z) {
		return 0.25 * (ground.water(x + 68, z + 68) + ground.water(x - 68, z + 68)
				+ ground.water(x + 68, z - 68) + ground.water(x - 68, z - 68));
	}

	/**
	 * A ridge dries the land behind it for about six times its height above the place. The samples are joined as a
	 * fourth power mean, so that one passing over a crest makes no step.
	 */
	private double lee(Ground ground, double x, double z, double dirX, double dirZ) {
		double sum = 0;
		for (int distance : RIDGES) {
			// The moisture samples already looked at some of these.
			double there = distance == UPWIND[0] ? upwind[0] : distance == UPWIND[1] ? upwind[1] : distance == UPWIND[2]
					? upwind[2] : ground.height(x - dirX * distance, z - dirZ * distance);
			double excess = there - height;
			if (excess <= 12) continue;
			double part = Curves.smooth(12, 100, excess) * (1 - Curves.smooth(0.5, 1.3, distance / (6 * excess)));
			sum += part * part * part * part;
		}
		return Math.min(1, Math.sqrt(Math.sqrt(sum)));
	}

	private static double windward(Ground ground, double x, double z, double dirX, double dirZ, double closeBy) {
		double near = Curves.smooth(12, 120, closeBy);
		double sum = near * near * near * near;
		for (int reach : RISES) {
			double rise = ground.height(x + dirX * reach, z + dirZ * reach) - ground.height(x - dirX * reach, z - dirZ * reach);
			double part = Curves.smooth(12, 120, rise);
			sum += part * part * part * part;
		}
		return Math.min(1, Math.sqrt(Math.sqrt(sum)));
	}

	/** Whether {@code climate} holds the measured climate here. */
	boolean measured;
	final float[] climate = new float[ClimateRows.VALUES];
	/** The same with the temperature and depression felt at this ground: {@link #climate} holds the sky's. */
	final float[] felt = new float[ClimateRows.VALUES];
	/** How far the climate leans to desert, deep moist and snow land, 0..1. */
	double arid;
	double lush;
	double snowy;

	void read(Ground ground, double x, double z, double windX, double windZ) {
		measured = ground.climate(x, z, climate);
		height = ground.height(x, z);
		if (measured) ClimateRows.ground(climate, height, felt);
		temperature = ground.temperature(x, z);
		downfall = ground.downfall(x, z);
		water = ground.water(x, z);
		forest = ground.forest(x, z);
		spray = ground.spray(x, z);
		double speed = Math.sqrt(windX * windX + windZ * windZ);
		double dirX = speed > 1e-6 ? windX / speed : 1, dirZ = speed > 1e-6 ? windZ / speed : 0;
		double wet = 0.5 * downfall + 0.5 * around(ground, x, z);
		double near = height, low = height;
		for (int i = 0; i < UPWIND.length; i++) {
			double px = x - dirX * UPWIND[i], pz = z - dirZ * UPWIND[i];
			double there = ground.height(px, pz);
			wet += 0.5 * ground.downfall(px, pz) + 0.5 * around(ground, px, pz);
			upwind[i] = there;
			low = Math.min(low, there);
			if (i == 0) near = there;
		}
		moisture = wet / (UPWIND.length + 1);
		double behind = ground.height(x - dirX * SLOPE, z - dirZ * SLOPE);
		double ahead = ground.height(x + dirX * SLOPE, z + dirZ * SLOPE);
		lift = Curves.smooth(0.03, 0.5, (ahead - behind) / (2 * SLOPE)) + 0.5 * Curves.smooth(10, 80, height - near);
		lift = Math.min(1, lift);
		shadow = lee(ground, x, z, dirX, dirZ);
		upslope = (1 - 0.6 * shadow) * windward(ground, x, z, dirX, dirZ, ahead - behind);
		base = Math.min(low, behind);
		double east = ground.height(x + 128, z), west = ground.height(x - 128, z);
		double south = ground.height(x, z + 128), north = ground.height(x, z - 128);
		across = 0.25 * (east + west + south + north);
		slopeX = (east - west) / 256;
		slopeZ = (south - north) / 256;
		hollow = Curves.smooth(2, 25, across - height);
		double level = 2 * height, wetness = 2 * water;
		for (int i = 0; i < 8; i++) {
			double px = x + AROUND[i][0], pz = z + AROUND[i][1];
			level += ground.height(px, pz);
			wetness += ground.water(px, pz);
		}
		softHollow = Curves.smooth(-4, 22, across - level / 10);
		// Water tells on the air some way beyond its shore.
		water = wetness / 10;
		softWater = Curves.smooth(0, 0.6, water);
		if (measured) {
			double apart = ClimateRows.depression(climate, 12), mean = climate[0] - 6.5 * Heights.metres(base) / 1000;
			arid = Curves.smooth(9, 20, apart);
			lush = Curves.smooth(8, 4, apart) * Curves.smooth(18, 23, mean);
			snowy = Curves.smooth(2, -8, mean);
		} else {
			arid = Biomes.arid(temperature, downfall);
			lush = Biomes.lush(temperature, downfall);
			snowy = Biomes.snowy(temperature);
		}
	}
}
