package dev.candela.render.water;

import java.util.Arrays;

/**
 * The signed distance to the waterline on a square grid, by two chamfer sweeps: positive on water (blocks to the
 * nearest land), negative on land (blocks to the nearest water). Land also learns the level of that nearest water.
 * Pure, for the worker and for tests.
 */
public final class ShoreDistance {
	/** Level of a column without water. */
	public static final int DRY = -2048;
	public static final float FAR = 32.0F;
	private static final float DIAGONAL = 1.4142F;
	private static final int TILE = 8;

	private ShoreDistance() {
	}

	/**
	 * {@code level} holds the water's block height or {@link #DRY}, {@code open} how open each water cell is. Dry cells
	 * take both from their nearest water. Water without room for waves, as a pond or a ditch, is closed.
	 */
	public static float[] solve(int side, short[] level, byte[] open) {
		float[] toLand = new float[level.length], toWater = new float[level.length];
		int[] from = new int[level.length];
		for (int i = 0; i < level.length; i++) {
			boolean wet = level[i] != DRY;
			toLand[i] = wet ? FAR : 0.0F;
			toWater[i] = wet ? 0.0F : FAR;
			from[i] = i;
		}
		sweep(side, toLand, null);
		sweep(side, toWater, from);
		float[] signed = new float[level.length];
		for (int i = 0; i < level.length; i++) {
			// Half a cell off: the waterline runs between the cells.
			signed[i] = level[i] != DRY ? toLand[i] - 0.5F : 0.5F - toWater[i];
		}
		close(side, signed, open);
		for (int i = 0; i < level.length; i++) {
			if (level[i] != DRY) continue;
			level[i] = level[from[i]];
			open[i] = level[i] == DRY ? 0 : open[from[i]];
		}
		return signed;
	}

	private static void sweep(int side, float[] distance, int[] carried) {
		for (int pass = 0; pass < 2; pass++) {
			int step = pass == 0 ? 1 : -1;
			for (int n = 0; n < distance.length; n++) {
				int i = pass == 0 ? n : distance.length - 1 - n;
				int x = i % side, z = i / side;
				take(side, distance, carried, i, x - step, z, 1.0F);
				take(side, distance, carried, i, x, z - step, 1.0F);
				take(side, distance, carried, i, x - step, z - step, DIAGONAL);
				take(side, distance, carried, i, x + step, z - step, DIAGONAL);
			}
		}
	}

	private static void take(int side, float[] distance, int[] carried, int i, int x, int z, float length) {
		if (x < 0 || z < 0 || x >= side || z >= side) return;
		int other = x + z * side;
		if (distance[other] + length >= distance[i]) return;
		distance[i] = distance[other] + length;
		if (carried != null) carried[i] = carried[other];
	}

	/** Closes water that has no spot well away from land within a tile or two. */
	private static void close(int side, float[] signed, byte[] open) {
		int tiles = (side + TILE - 1) / TILE;
		float[] widest = new float[tiles * tiles];
		for (int i = 0; i < signed.length; i++) {
			int tile = i % side / TILE + i / side / TILE * tiles;
			widest[tile] = Math.max(widest[tile], signed[i]);
		}
		for (int i = 0; i < signed.length; i++) {
			float room = 0.0F;
			int x = i % side / TILE, z = i / side / TILE;
			for (int n = 0; n < 9; n++) {
				int tx = x + n % 3 - 1, tz = z + n / 3 - 1;
				if (tx >= 0 && tz >= 0 && tx < tiles && tz < tiles) room = Math.max(room, widest[tx + tz * tiles]);
			}
			float share = Math.clamp((room - 3.5F) / 4.0F, 0.0F, 1.0F);
			open[i] = (byte) Math.round((open[i] & 255) * share);
		}
	}

	/** For tests: a flat array of one level. */
	public static short[] filled(int side, int level) {
		short[] values = new short[side * side];
		Arrays.fill(values, (short) level);
		return values;
	}
}
