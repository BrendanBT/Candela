package dev.candela.weather.model;

import dev.candela.weather.Steering;
import java.util.Arrays;

/**
 * The far air and the jet, worked out at nodes of {@value #SPACE} blocks and {@value #STEP} ticks and linear between
 * them, so that columns close together share it. A node is made of its own place and tick only, and kept while columns
 * of one moment are asked: the land may have changed by the next. One per builder.
 */
final class AirCells {
	private static final int SPACE = 512;
	private static final long STEP = 1200;
	private static final int VALUES = AirMass.VALUES + Jet.VALUES;
	/** Eight nodes each way and four times. */
	private static final int SLOTS = 256;

	private final float[] values = new float[SLOTS * VALUES];
	private final int[] nodeX = new int[SLOTS];
	private final int[] nodeZ = new int[SLOTS];
	private final long[] nodeTime = new long[SLOTS];
	private final boolean[] made = new boolean[SLOTS];
	/** The moment and land the slots were made for. */
	private Ground land;
	private long moment;
	private long momentDay;

	/** What makes a node, one set for even and one for odd times: the two around a moment keep their rings. */
	private final AirMass[] air = {new AirMass(), new AirMass()};
	private final Jet[] jet = {new Jet(), new Jet()};
	private final Drift[] drift = {new Drift(), new Drift()};
	private final float[] climate = new float[ClimateRows.VALUES];
	private final double[] mix = new double[VALUES];

	void at(Remote into, Ground ground, Steering steering, long time, long dayTime, double x, double z) {
		if (ground != land || time != moment || dayTime != momentDay) {
			land = ground;
			moment = time;
			momentDay = dayTime;
			Arrays.fill(made, false);
		}
		double u = x / SPACE, v = z / SPACE;
		int i = (int) Math.floor(u), j = (int) Math.floor(v);
		long k = Math.floorDiv(time, STEP);
		double fx = u - i, fz = v - j, ft = (time - k * STEP) / (double) STEP;
		for (int value = 0; value < VALUES; value++) mix[value] = 0;
		for (int corner = 0; corner < 8; corner++) {
			int east = corner & 1, south = corner >> 1 & 1, later = corner >> 2;
			double weight = (east == 0 ? 1 - fx : fx) * (south == 0 ? 1 - fz : fz) * (later == 0 ? 1 - ft : ft);
			int from = node(steering, i + east, j + south, k + later) * VALUES;
			for (int value = 0; value < VALUES; value++) mix[value] += weight * values[from + value];
		}
		into.air.load(mix, 0);
		into.jet.load(mix, AirMass.VALUES);
	}

	/** The slot that holds a node, made now where it is not there. */
	private int node(Steering steering, int i, int j, long k) {
		int slot = (i & 7) | (j & 7) << 3 | (int) (k & 3) << 6;
		if (made[slot] && nodeX[slot] == i && nodeZ[slot] == j && nodeTime[slot] == k) return slot;
		made[slot] = true;
		nodeX[slot] = i;
		nodeZ[slot] = j;
		nodeTime[slot] = k;
		int set = (int) (k & 1);
		long time = k * STEP;
		double x = (double) i * SPACE, z = (double) j * SPACE;
		drift[set].at(steering, time);
		if (land.climate(x, z, climate)) {
			air[set].at(land, drift[set], time, ClimateRows.hour(time + momentDay - moment), x, z, climate, steering.alongX,
					steering.alongZ);
			jet[set].at(steering, land, drift[set], time, x, z, climate);
		} else {
			air[set].clear();
			jet[set].calm(drift[set]);
		}
		air[set].store(values, slot * VALUES);
		jet[set].store(values, slot * VALUES + AirMass.VALUES);
		return slot;
	}
}
