package dev.candela.weather.local;

/** What stands around one cell, for a wind blowing along (dirX, dirZ). Distances are in blocks. */
final class Terrain {
	private static final int MARCH = 24;
	private static final int SIDE_REACH = 8;
	private static final int RIDGE_REACH = 12;

	private final Columns columns;

	Terrain(Columns columns) {
		this.columns = columns;
	}

	/** A top at a block position, blended between cells; {@code fallback} where unknown. */
	double top(double x, double z, boolean leaves, double fallback) {
		double cx = x / 2 - 0.5, cz = z / 2 - 0.5;
		int ix = (int) Math.floor(cx), iz = (int) Math.floor(cz);
		double fx = cx - ix, fz = cz - iz;
		double near = mix(one(ix, iz, leaves, fallback), one(ix + 1, iz, leaves, fallback), fx);
		double far = mix(one(ix, iz + 1, leaves, fallback), one(ix + 1, iz + 1, leaves, fallback), fx);
		return mix(near, far, fz);
	}

	private double one(int x, int z, boolean leaves, double fallback) {
		float top = leaves ? columns.leaf(x, z) : columns.solid(x, z);
		return Float.isNaN(top) ? fallback : top;
	}

	/** 0 in the open to 1 right behind a wall, hill or wood. Leaves count half. */
	double shelter(double x, double z, double ground, double dirX, double dirZ) {
		double most = 0;
		for (int d = 2; d <= MARCH; d += 2) {
			double px = x - dirX * d, pz = z - dirZ * d;
			double solid = hides(top(px, pz, false, ground) - ground, d);
			double leafy = 0.5 * hides(top(px, pz, true, ground) - ground, d);
			most = Math.max(most, Math.max(solid, leafy) * (1 - d / (MARCH + 4.0)));
		}
		return most;
	}

	private static double hides(double rise, int distance) {
		return clamp(rise / (1 + 0.2 * distance));
	}

	/** 0 to 1: walls close on both sides of the wind, so it is squeezed. */
	double gap(double x, double z, double ground, double dirX, double dirZ) {
		return Math.min(wall(x, z, ground, -dirZ, dirX), wall(x, z, ground, dirZ, -dirX));
	}

	private double wall(double x, double z, double ground, double sideX, double sideZ) {
		double most = 0;
		for (int d = 2; d <= SIDE_REACH; d += 2) {
			most = Math.max(most, clamp((top(x + sideX * d, z + sideZ * d, false, ground) - ground - 1) / 2));
		}
		return most;
	}

	/** Blocks this cell stands above the ground before and behind it. */
	double rise(double x, double z, double ground, double dirX, double dirZ) {
		double before = top(x - dirX * RIDGE_REACH, z - dirZ * RIDGE_REACH, false, ground);
		double after = top(x + dirX * RIDGE_REACH, z + dirZ * RIDGE_REACH, false, ground);
		return ground - (before + after) / 2;
	}

	/** 0 to 1: a drop just upwind, off which gusts tumble. */
	double cliff(double x, double z, double ground, double dirX, double dirZ) {
		double most = 0;
		for (int d = 2; d <= RIDGE_REACH; d += 2) {
			most = Math.max(most, top(x - dirX * d, z - dirZ * d, false, ground) - ground);
		}
		return clamp((most - 4) / 8);
	}

	/** Share of the cells around that stand under leaves. */
	double woods(int cellX, int cellZ) {
		int leafy = 0;
		for (int dz = -4; dz <= 4; dz += 2) {
			for (int dx = -4; dx <= 4; dx += 2) {
				if (columns.leaf(cellX + dx, cellZ + dz) - columns.solid(cellX + dx, cellZ + dz) > 1) leafy++;
			}
		}
		return leafy / 25.0;
	}

	/** Share of water among the cells within twelve blocks, stretched so that ponds are near 0 and the sea is 1. */
	double fetch(int cellX, int cellZ) {
		int wet = 0, known = 0;
		for (int dz = -6; dz <= 6; dz += 2) {
			for (int dx = -6; dx <= 6; dx += 2) {
				if (Float.isNaN(columns.solid(cellX + dx, cellZ + dz))) continue;
				known++;
				if (columns.wet(cellX + dx, cellZ + dz)) wet++;
			}
		}
		return known == 0 ? 1 : clamp((wet / (double) known - 0.1) / 0.6);
	}

	static double clamp(double value) {
		return Math.clamp(value, 0.0, 1.0);
	}

	private static double mix(double a, double b, double share) {
		return a + (b - a) * share;
	}
}
