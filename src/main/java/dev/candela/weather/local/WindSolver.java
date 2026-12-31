package dev.candela.weather.local;

import dev.candela.weather.WeatherCosts;
import dev.candela.weather.WeatherCosts.Part;

/** Works out a {@link WindField} from the columns, the large landforms and the global wind. Pure but for {@link WindKept}. */
final class WindSolver {
	/** What the global model says now, and whether the quality has mountain winds. */
	record Global(double windX, double windZ, double gust, double dayTicks, boolean mountains, double clear) {
		Global(double windX, double windZ, double gust, double dayTicks, boolean mountains) {
			this(windX, windZ, gust, dayTicks, mountains, 1);
		}
	}

	/** Cells between the points the large wind is worked out at, with mountain winds: the land behind it is coarser. */
	private static final int LARGE_STEP = 8;

	private WindSolver() {
	}

	/** {@code kept} may be null: then every cell is looked around anew. */
	static WindField solve(Columns columns, Landform land, Global global, int originX, int originZ, WindKept kept) {
		WindField field = new WindField(originX, originZ);
		long start = System.nanoTime();
		double[] winds = global.mountains() ? coarse(land, global, originX, originZ) : fine(land, global, originX, originZ);
		long between = System.nanoTime();
		Terrain terrain = new Terrain(columns);
		if (kept != null) kept.start(columns, global, originX, originZ);
		double[] around = new double[4];
		for (int z = originZ, at = 0; z < originZ + WindField.SIDE; z++) {
			for (int x = originX; x < originX + WindField.SIDE; x++, at += 2) {
				cell(columns, terrain, global, x, z, field, winds[at], winds[at + 1], kept, around);
			}
		}
		WeatherCosts.add(Part.LARGE, between - start);
		WeatherCosts.add(Part.SOLVE, System.nanoTime() - between);
		return field;
	}

	/** The large wind of every cell. */
	private static double[] fine(Landform land, Global global, int originX, int originZ) {
		double[] winds = new double[WindField.SIDE * WindField.SIDE * 2];
		double[] large = new double[2];
		for (int i = 0; i < winds.length; i += 2) {
			double x = (originX + i / 2 % WindField.SIDE) * 2 + 1, z = (originZ + i / 2 / WindField.SIDE) * 2 + 1;
			LargeWind.at(land, x, z, global.windX(), global.windZ(), global.dayTicks(), global.mountains(), global.clear(), large);
			winds[i] = large[0];
			winds[i + 1] = large[1];
		}
		return winds;
	}

	/** The same, bilinear between points fixed in the world, so that a window on the move changes nothing. */
	private static double[] coarse(Landform land, Global global, int originX, int originZ) {
		int fromX = Math.floorDiv(originX, LARGE_STEP), fromZ = Math.floorDiv(originZ, LARGE_STEP);
		int side = WindField.SIDE / LARGE_STEP + 2;
		double[] nodes = new double[side * side * 2];
		double[] large = new double[2];
		for (int i = 0; i < side * side; i++) {
			double x = (fromX + i % side) * LARGE_STEP * 2 + 1, z = (fromZ + i / side) * LARGE_STEP * 2 + 1;
			LargeWind.at(land, x, z, global.windX(), global.windZ(), global.dayTicks(), true, global.clear(), large);
			nodes[2 * i] = large[0];
			nodes[2 * i + 1] = large[1];
		}
		double[] winds = new double[WindField.SIDE * WindField.SIDE * 2];
		for (int row = 0, at = 0; row < WindField.SIDE; row++) {
			double v = (originZ + row) / (double) LARGE_STEP - fromZ;
			int z = (int) v;
			double fz = v - z;
			for (int column = 0; column < WindField.SIDE; column++) {
				double u = (originX + column) / (double) LARGE_STEP - fromX;
				int x = (int) u;
				double fx = u - x;
				int node = 2 * (z * side + x), down = node + 2 * side;
				for (int part = 0; part < 2; part++, at++) {
					double near = nodes[node + part] + (nodes[node + 2 + part] - nodes[node + part]) * fx;
					double far = nodes[down + part] + (nodes[down + 2 + part] - nodes[down + part]) * fx;
					winds[at] = near + (far - near) * fz;
				}
			}
		}
		return winds;
	}

	private static void cell(Columns columns, Terrain terrain, Global global, int cx, int cz, WindField field, double largeX,
			double largeZ, WindKept kept, double[] around) {
		float solid = columns.solid(cx, cz), leaf = columns.leaf(cx, cz);
		if (kept == null || !kept.read(cx, cz, around)) {
			look(columns, terrain, cx, cz, solid, largeX, largeZ, around);
			if (kept != null) kept.write(cx, cz, around);
		}
		double factor = around[0];
		int i = field.index(cx, cz);
		field.values[i + WindField.VX] = (float) (largeX * factor);
		field.values[i + WindField.VZ] = (float) (largeZ * factor);
		field.values[i + WindField.SOLID] = Float.isNaN(solid) ? WindField.OPEN : solid;
		field.values[i + WindField.LEAF] = Float.isNaN(leaf) ? WindField.OPEN : leaf;
		field.values[i + WindField.GUST] = (float) Math.min(global.gust() + (around[1] + around[2]), 1.2);
		field.values[i + WindField.FETCH] = (float) around[3];
	}

	/**
	 * What the columns around make of a wind along (largeX, largeZ): its factor, the gusts off cliffs
	 * and behind shelter, and the water.
	 */
	private static void look(Columns columns, Terrain terrain, int cx, int cz, float solid, double largeX, double largeZ,
			double[] out) {
		double x = cx * 2 + 1, z = cz * 2 + 1;
		double speed = Math.hypot(largeX, largeZ);
		double factor = 1, cliff = 0, lull = 0;
		if (!Float.isNaN(solid) && speed > 1.0e-6) {
			double dirX = largeX / speed, dirZ = largeZ / speed;
			double shelter = terrain.shelter(x, z, solid, dirX, dirZ);
			double ridge = Math.clamp(terrain.rise(x, z, solid, dirX, dirZ) * 0.04, 0.0, 0.5);
			factor = (1 - 0.85 * shelter) * (1 + 0.5 * terrain.gap(x, z, solid, dirX, dirZ)) * (1 + ridge)
				* (1 - 0.5 * terrain.woods(cx, cz));
			cliff = 0.6 * terrain.cliff(x, z, solid, dirX, dirZ);
			lull = 0.6 * shelter * (1 - shelter);
		}
		out[0] = factor;
		out[1] = cliff;
		out[2] = lull;
		out[3] = terrain.fetch(cx, cz);
	}
}
