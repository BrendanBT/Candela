package dev.candela.weather.local;

import java.util.Arrays;

/**
 * What {@link WindSolver} saw around each cell of the world, kept from solve to solve in a window that wraps. Looked at
 * again: a quarter of the rows each solve, every row once the wind has turned at all, cells that are new or whose
 * surroundings were surveyed anew. Used by one solve at a time.
 */
final class WindKept {
	private static final int SIDE = WindField.SIDE;
	private static final int ROUNDS = 4;
	/** Cells to each side a surveyed column can tell on, and as far down the wind as shelter reaches. */
	private static final int NEAR = 7, SHELTERED = 13;

	private final long[] tags = new long[SIDE * SIDE];
	private final double[] factor = new double[SIDE * SIDE];
	private final double[] cliff = new double[SIDE * SIDE];
	private final double[] lull = new double[SIDE * SIDE];
	private final double[] fetch = new double[SIDE * SIDE];
	/** The direction of the global wind when each row was last looked at. */
	private final double[] madeX = new double[SIDE];
	private final double[] madeZ = new double[SIDE];
	private final boolean[] rowDue = new boolean[SIDE];
	private final boolean[] due = new boolean[SIDE * SIDE];
	private int round;
	private int windowX;
	private int windowZ;

	WindKept() {
		Arrays.fill(tags, Long.MIN_VALUE);
	}

	void start(Columns columns, WindSolver.Global global, int originX, int originZ) {
		double speed = Math.hypot(global.windX(), global.windZ());
		double dirX = speed > 1.0e-6 ? global.windX() / speed : 1, dirZ = speed > 1.0e-6 ? global.windZ() / speed : 0;
		round++;
		for (int row = 0; row < SIDE; row++) {
			rowDue[row] = (row & ROUNDS - 1) == (round & ROUNDS - 1) || madeX[row] != dirX || madeZ[row] != dirZ;
			if (!rowDue[row]) continue;
			madeX[row] = dirX;
			madeZ[row] = dirZ;
		}
		Arrays.fill(due, false);
		windowX = originX;
		windowZ = originZ;
		// Columns past the window's edge tell on the cells inside it too.
		for (int z = originZ - SHELTERED; z < originZ + SIDE + SHELTERED; z++) {
			for (int x = originX - SHELTERED; x < originX + SIDE + SHELTERED; x++) {
				if (!columns.changed(x, z)) continue;
				mark(x, z, NEAR);
				for (int d = NEAR + 1; d <= SHELTERED; d += 2) {
					mark(x + (int) Math.round(dirX * d), z + (int) Math.round(dirZ * d), 2);
				}
			}
		}
	}

	private void mark(int cellX, int cellZ, int reach) {
		for (int z = Math.max(windowZ, cellZ - reach); z <= Math.min(windowZ + SIDE - 1, cellZ + reach); z++) {
			for (int x = Math.max(windowX, cellX - reach); x <= Math.min(windowX + SIDE - 1, cellX + reach); x++) due[slot(x, z)] = true;
		}
	}

	/** Factor, cliff gust, shelter gust and water of a cell into {@code out}; false where they must be looked up. */
	boolean read(int cellX, int cellZ, double[] out) {
		int slot = slot(cellX, cellZ);
		if (tags[slot] != tag(cellX, cellZ) || due[slot] || rowDue[cellZ & SIDE - 1]) return false;
		out[0] = factor[slot];
		out[1] = cliff[slot];
		out[2] = lull[slot];
		out[3] = fetch[slot];
		return true;
	}

	void write(int cellX, int cellZ, double[] values) {
		int slot = slot(cellX, cellZ);
		tags[slot] = tag(cellX, cellZ);
		factor[slot] = values[0];
		cliff[slot] = values[1];
		lull[slot] = values[2];
		fetch[slot] = values[3];
	}

	private static int slot(int x, int z) {
		return (x & SIDE - 1) + (z & SIDE - 1) * SIDE;
	}

	private static long tag(int x, int z) {
		return (long) x << 32 | z & 0xFFFFFFFFL;
	}
}
