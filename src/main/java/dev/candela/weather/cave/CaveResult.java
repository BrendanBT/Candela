package dev.candela.weather.cave;

import java.util.List;
import org.jetbrains.annotations.Nullable;

/** One solve, not changed afterwards: the regions, and per roofed block its way to the open. */
public final class CaveResult {
	/**
	 * A roofed block. {@code region} indexes {@link #regions()} (-1: not among them), {@code distance} is the path to the
	 * opening in blocks (-1: no way found), {@code back} the step toward it (-x +x -y +y -z +z, 6 within this cell),
	 * {@code opening} indexes the region's openings.
	 */
	public record Point(int region, int distance, int back, int opening, float openness) {
	}

	final int originX, originY, originZ;
	final long[] roofed;
	final short[] region;
	final byte[] back, via;
	final short[] distance;
	private final byte[][] clear;
	/** Every space; {@code listed} of them, from the front, are {@link #regions()}. */
	final List<CaveRegion> all;
	private final int listed;

	CaveResult(int originX, int originY, int originZ, long[] roofed, short[] region, short[] distance, byte[] back, byte[] via,
		byte[][] clear, List<CaveRegion> all, int listed) {
		this.originX = originX;
		this.originY = originY;
		this.originZ = originZ;
		this.roofed = roofed;
		this.region = region;
		this.distance = distance;
		this.back = back;
		this.via = via;
		this.clear = clear;
		this.all = all;
		this.listed = listed;
	}

	public List<CaveRegion> regions() {
		return all.subList(0, listed);
	}

	/** Floor-to-roof air of a block column within a region, 0 where the region does not reach. */
	public int clearHeight(int region, int x, int z) {
		int dx = x - originX, dz = z - originZ, across = CaveGrid.SX * 4;
		if (dx < 0 || dx >= across || dz < 0 || dz >= CaveGrid.SZ * 4) return 0;
		return clear[region][dx + across * dz];
	}

	static double openness(int area, double distance) {
		return area / (area + 16.0) * Math.exp(-distance / 32);
	}

	static int cellAt(int originX, int originY, int originZ, int x, int y, int z) {
		int cx = Math.floorDiv(x - originX, 4), cy = Math.floorDiv(y - originY, 4), cz = Math.floorDiv(z - originZ, 4);
		if (cx < 0 || cx >= CaveGrid.SX || cy < 0 || cy >= CaveGrid.SY || cz < 0 || cz >= CaveGrid.SZ) return -1;
		return CaveGrid.index(cx, cy, cz);
	}

	/** Null for outdoor air, solid, unread, ignored side passages and outside the grid. */
	public @Nullable Point at(int x, int y, int z) {
		int cell = cellAt(originX, originY, originZ, x, y, z);
		if (cell < 0) return null;
		long b = 1L << CaveGrid.bit(x - originX, y - originY, z - originZ);
		for (int n = CaveSolver.SLOTS * cell, end = n + CaveSolver.SLOTS; n < end; n++) {
			if ((roofed[n] & b) == 0) continue;
			int r = region[n];
			float open = r < 0 || via[n] < 0 ? 0 : (float) openness(all.get(r).openings().get(via[n]).area(), distance[n]);
			return new Point(r < listed ? r : -1, distance[n], back[n], via[n], open);
		}
		return null;
	}
}
