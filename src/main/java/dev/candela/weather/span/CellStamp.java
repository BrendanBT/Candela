package dev.candela.weather.span;

import dev.candela.weather.WeatherNoise;
import dev.candela.weather.model.CellState;
import dev.candela.weather.model.Cells;
import dev.candela.weather.model.Curves;
import dev.candela.weather.model.Heights;
import dev.candela.weather.model.Kind;
import dev.candela.weather.model.Water;

/** Writes thermal cells into a span map: domed or flat topped bodies with ragged edges, leaning with the shear. */
final class CellStamp implements Cells.Visitor {
	private SpanMap map;
	private short[] ground;
	private ColumnField field;
	/** The heaps that make up one cloud: offsets and sizes as shares of its radius. */
	private final double[] lobeX = new double[3];
	private final double[] lobeZ = new double[3];
	private final double[] lobeSize = new double[3];
	/** The heaps of the body being drawn, in blocks: offsets and squared sizes. */
	private final double[] heapX = new double[3];
	private final double[] heapZ = new double[3];
	private final double[] heapSquare = new double[3];
	/** The cloud's water at the middle, every {@link #STEP} blocks above its base: worked out once a cloud. */
	private final double[] water = new double[66];
	private static final int STEP = 8;
	/** A heap is as wide as it is deep: seen into, its low rim is at least this many blocks of cloud. [A] */
	private static final int PUFF = 8;
	private final NoiseCursor lumpNoise = new NoiseCursor();
	private final NoiseCursor fineNoise = new NoiseCursor();
	private final NoiseCursor breakNoise = new NoiseCursor();
	private final NoiseCursor anvilNoise = new NoiseCursor();

	void target(SpanMap map, short[] ground, ColumnField field) {
		this.map = map;
		this.ground = ground;
		this.field = field;
	}

	private long nanos;
	private final Runnable pause;
	private int rows;

	CellStamp(Runnable pause) {
		this.pause = pause;
	}

	@Override
	public void row() {
		if (++rows % 4 == 0) pause.run();
	}

	/** Time spent writing cells since the last call. */
	long takeNanos() {
		long spent = nanos;
		nanos = 0;
		return spent;
	}

	@Override
	public void cell(CellState cell) {
		long start = System.nanoTime();
		lobes(cell.id);
		double least = cell.waterAt(Water.MIXED_UP, 0), baseMetres = Heights.metres(cell.baseY);
		for (int i = 0; i < water.length && (i - 1) * STEP <= cell.topY - cell.baseY; i++) {
			double above = Heights.metres(cell.baseY + i * STEP) - baseMetres;
			water[i] = Math.max(cell.waterAt(above, 0), least);
		}
		double height = cell.topY - cell.baseY;
		double reachX = cell.leanX * height, reachZ = cell.leanZ * height;
		// A strongly sheared tower is drawn in two parts, the upper one carried further.
		if (reachX * reachX + reachZ * reachZ > 0.36 * cell.radius * cell.radius) {
			double middle = cell.baseY + 0.5 * height;
			body(cell, cell.x + 0.2 * reachX, cell.z + 0.2 * reachZ, cell.baseY, middle + 4, true);
			body(cell, cell.x + 0.75 * reachX, cell.z + 0.75 * reachZ, middle, cell.topY, false);
		} else {
			body(cell, cell.x + 0.5 * reachX, cell.z + 0.5 * reachZ, cell.baseY, cell.topY, false);
		}
		if (cell.anvilDensity > 0.02) anvil(cell);
		nanos += System.nanoTime() - start;
	}

	private void lobes(long id) {
		lobeX[0] = 0;
		lobeZ[0] = 0;
		lobeSize[0] = 1;
		for (int i = 1; i < lobeSize.length; i++) {
			long bits = WeatherNoise.mix(id + i);
			lobeX[i] = 1.4 * ((bits & 1023) / 1023.0 - 0.5);
			lobeZ[i] = 1.4 * ((bits >>> 10 & 1023) / 1023.0 - 0.5);
			lobeSize[i] = 0.45 + 0.4 * ((bits >>> 20 & 1023) / 1023.0);
		}
	}

	private void heaps(double radius) {
		for (int i = 0; i < lobeSize.length; i++) {
			heapX[i] = lobeX[i] * radius;
			heapZ[i] = lobeZ[i] * radius;
			double size = radius * lobeSize[i];
			heapSquare[i] = size * size;
		}
	}

	/** Distance from the nearest heap: 1 at its rim. */
	private double rim(double dx, double dz) {
		double nearest = 81;
		for (int i = 0; i < lobeSize.length; i++) {
			double x = dx - heapX[i], z = dz - heapZ[i];
			nearest = Math.min(nearest, (x * x + z * z) / heapSquare[i]);
		}
		return Math.sqrt(nearest);
	}

	private void body(CellState cell, double cx, double cz, double baseY, double topY, boolean lower) {
		double radius = cell.radius;
		double extent = radius * 1.7;
		heaps(radius);
		for (int row = first(cz - extent, map.originZ()); row <= last(cz + extent, map.originZ()); row++) {
			double dz = (map.originZ() + row + 0.5) * SpanMap.CELL - cz;
			for (int column = first(cx - extent, map.originX()); column <= last(cx + extent, map.originX()); column++) {
				double dx = (map.originX() + column + 0.5) * SpanMap.CELL - cx;
				int index = row * map.side() + column;
				double near = rim(dx, dz);
				// The ragged rim moves the edge by less than this.
				if (near >= 1.45) continue;
				// Noise in the cloud's own frame: it travels with the cloud.
				double lumps = lumpNoise.value(cell.id, dx / 34, dz / 34);
				double fine = fineNoise.value(cell.id + 1, dx / 17, dz / 17);
				double edge = near + 0.9 * (0.6 * lumps + 0.4 * fine - 0.5);
				if (edge >= 1) continue;
				double breaking = 0.65 * breakNoise.value(cell.id + 2, dx / 44, dz / 44) + 0.35 * fine - 0.25 * edge;
				double keep = breaking - 0.75 * cell.erosion + 0.3;
				if (keep <= 0) continue;
				double dome = lower || cell.flat ? 1 - 0.15 * edge * edge : Math.sqrt(Math.max(0, 1 - edge * Math.abs(edge)));
				double top = baseY + (topY - baseY) * dome * (lower ? 1 : 0.75 + 0.5 * lumps);
				int bottom = Math.max((int) baseY, ground[index]);
				int above = (int) top + 2;
				// Water half way up this column of blocks; broken and ragged parts hold less.
				double solid = 0.25 + 0.75 * Curves.smooth(0, 0.3, Math.min(keep, 1 - edge));
				double condensed = waterAt(cell, 0.5 * (bottom + above)) * cell.dry(Math.max(0, edge));
				double tau = Water.extinction(condensed, cell.water.drop) * Math.max(PUFF, above - bottom) * solid * Water.CLOUD_BLOCK;
				map.add(index, bottom, above, tau, cell.kind);
			}
		}
	}

	/** The table read at a world height, none above the cloud's own top. */
	private double waterAt(CellState cell, double y) {
		double at = Math.clamp((Math.min(y, cell.topY) - cell.baseY) / STEP, 0, water.length - 1.001);
		int i = (int) at;
		return water[i] + (water[i + 1] - water[i]) * (at - i);
	}

	private void anvil(CellState cell) {
		double radius = cell.anvilRadius;
		int base = (int) cell.anvilBaseY, top = (int) cell.anvilTopY;
		double thickest = Water.extinction(cell.anvilWater(), 1);
		for (int row = first(cell.anvilZ - radius, map.originZ()); row <= last(cell.anvilZ + radius, map.originZ()); row++) {
			double dz = (map.originZ() + row + 0.5) * SpanMap.CELL - cell.anvilZ;
			for (int column = first(cell.anvilX - radius, map.originX()); column <= last(cell.anvilX + radius, map.originX()); column++) {
				double dx = (map.originX() + column + 0.5) * SpanMap.CELL - cell.anvilX;
				double edge = Math.sqrt(dx * dx + dz * dz) / radius
						+ 0.5 * (anvilNoise.value(cell.id + 3, dx / 60, dz / 60) - 0.5);
				int index = row * map.side() + column;
				if (edge >= 1) continue;
				double thin = Curves.smooth(1, 0.5, edge);
				int low = (int) Curves.lerp(top - 6, base, thin);
				double tau = thickest * (top - low) * (0.3 + 0.7 * thin);
				map.add(index, low, top, tau, Kind.ANVIL);
			}
		}
	}

	private static int first(double block, int origin) {
		return Math.max(0, (int) Math.floor(block / SpanMap.CELL) - origin);
	}

	private int last(double block, int origin) {
		return Math.min(map.side() - 1, (int) Math.floor(block / SpanMap.CELL) - origin);
	}
}
