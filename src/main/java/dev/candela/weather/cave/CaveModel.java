package dev.candela.weather.cave;

/** What the air needs from one solve, per roofed node; made on the worker and not changed afterwards. */
final class CaveModel {
	final CaveResult result;
	final int[] node;
	/** Node to its place in these arrays, -1 for none. */
	final int[] place;
	/** The next node toward the opening, -1 for none. */
	final int[] back;
	final float[] x, y, z, distance, depth, wet, lava, heat, plants, ice;
	final short[] biome;
	final BiomeAir[] biomes;
	/** Per region and 4 blocks of distance, the passage area in square blocks. */
	final float[][] passage;
	final double[] celsius;

	CaveModel(CaveGrid g, CaveResult result, BiomeAir[] biomes) {
		this.result = result;
		this.biomes = biomes;
		int count = 0;
		place = new int[result.region.length];
		for (int n = 0; n < place.length; n++) place[n] = result.roofed[n] != 0 && result.region[n] >= 0 ? count++ : -1;
		node = new int[count];
		back = new int[count];
		x = new float[count];
		y = new float[count];
		z = new float[count];
		distance = new float[count];
		depth = new float[count];
		wet = new float[count];
		lava = new float[count];
		heat = new float[count];
		plants = new float[count];
		ice = new float[count];
		biome = new short[count];
		int regions = result.all.size();
		passage = new float[regions][128];
		celsius = new double[regions];
		double[] volume = new double[regions];
		for (int n = 0; n < place.length; n++) {
			int i = place[n];
			if (i < 0) continue;
			int cell = n / CaveSolver.SLOTS, r = result.region[n];
			node[i] = n;
			centre(g, i, cell, result.roofed[n]);
			distance[i] = result.distance[n];
			depth[i] = g.depth[cell];
			biome[i] = g.biome[cell];
			sources(g, i, cell);
			back[i] = toward(i, n);
			int blocks = Long.bitCount(result.roofed[n]);
			if (distance[i] >= 0) passage[r][Math.min((int) distance[i] / 4, 127)] += blocks / 4F;
			celsius[r] += blocks * biomes[biome[i]].celsius();
			volume[r] += blocks;
		}
		for (int r = 0; r < regions; r++) celsius[r] /= Math.max(volume[r], 1);
	}

	private void centre(CaveGrid g, int i, int cell, long mask) {
		int sx = 0, sy = 0, sz = 0, blocks = Long.bitCount(mask);
		for (long m = mask; m != 0; m &= m - 1) {
			int b = Long.numberOfTrailingZeros(m);
			sx += b & 3;
			sy += b >> 4;
			sz += b >> 2 & 3;
		}
		x[i] = g.originX + cell % CaveGrid.SX * 4 + (float) sx / blocks + 0.5F;
		y[i] = g.originY + cell / (CaveGrid.SX * CaveGrid.SZ) * 4 + (float) sy / blocks + 0.5F;
		z[i] = g.originZ + cell / CaveGrid.SX % CaveGrid.SZ * 4 + (float) sz / blocks + 0.5F;
	}

	/** Water, lava, fire, plants and ice of this cell and the six beside it, as 0..1. */
	private void sources(CaveGrid g, int i, int cell) {
		int cx = cell % CaveGrid.SX, cz = cell / CaveGrid.SX % CaveGrid.SZ, cy = cell / (CaveGrid.SX * CaveGrid.SZ);
		int w = 0, l = 0, h = 0, p = 0, c = 0;
		for (int d = -1; d < 6; d++) {
			int ax = cx + (d == 0 ? -1 : d == 1 ? 1 : 0), ay = cy + (d == 2 ? -1 : d == 3 ? 1 : 0), az = cz + (d == 4 ? -1 : d == 5 ? 1 : 0);
			if (ax < 0 || ax >= CaveGrid.SX || ay < 0 || ay >= CaveGrid.SY || az < 0 || az >= CaveGrid.SZ) continue;
			int at = CaveGrid.index(ax, ay, az);
			w += g.water[at];
			l += g.lava[at];
			h += g.heat[at];
			p += g.plants[at];
			c += g.ice[at];
		}
		wet[i] = Math.min(1, w / 16F);
		lava[i] = Math.min(1, l / 16F);
		heat[i] = Math.min(1, h / 3F);
		plants[i] = Math.min(1, p / 32F);
		ice[i] = Math.min(1, c / 32F);
	}

	private int toward(int i, int n) {
		int d = result.back[n], cell = n / CaveSolver.SLOTS;
		if (d < 0 || d > 5) return -1;
		int x = cell % CaveGrid.SX + (d == 0 ? -1 : d == 1 ? 1 : 0), z = cell / CaveGrid.SX % CaveGrid.SZ + (d == 4 ? -1 : d == 5 ? 1 : 0);
		int y = cell / (CaveGrid.SX * CaveGrid.SZ) + (d == 2 ? -1 : d == 3 ? 1 : 0);
		if (x < 0 || x >= CaveGrid.SX || y < 0 || y >= CaveGrid.SY || z < 0 || z >= CaveGrid.SZ) return -1;
		for (int m = CaveSolver.SLOTS * CaveGrid.index(x, y, z), end = m + CaveSolver.SLOTS; m < end; m++) {
			if (result.region[m] == result.region[n] && result.distance[m] == result.distance[n] - 4) return place[m];
		}
		return -1;
	}

	/** The node holding a block, -1 for none. */
	int at(int bx, int by, int bz) {
		int cell = CaveResult.cellAt(result.originX, result.originY, result.originZ, bx, by, bz);
		if (cell < 0) return -1;
		long bit = 1L << CaveGrid.bit(bx - result.originX, by - result.originY, bz - result.originZ);
		for (int n = CaveSolver.SLOTS * cell, end = n + CaveSolver.SLOTS; n < end; n++) {
			if ((result.roofed[n] & bit) != 0) return place[n];
		}
		return -1;
	}

	/** A name for the node's place in the world that survives a move of the grid. */
	long key(int i) {
		int n = node[i], cell = n / CaveSolver.SLOTS;
		long cx = (result.originX >> 2) + cell % CaveGrid.SX, cz = (result.originZ >> 2) + cell / CaveGrid.SX % CaveGrid.SZ;
		long cy = (result.originY >> 2) + cell / (CaveGrid.SX * CaveGrid.SZ);
		return (cx & 0xFFFFFF) << 34 | (cz & 0xFFFFFF) << 10 | (cy & 0xFF) << 2 | n % CaveSolver.SLOTS;
	}
}
