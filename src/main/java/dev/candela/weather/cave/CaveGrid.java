package dev.candela.weather.cave;

import java.util.Arrays;

/**
 * The blocks round the player as 4-block cells: which of the 64 blocks are air, which of those see the sky, how many
 * hold water, and whether the cell has been read at all. A cell not read (or in an unloaded chunk) has no air.
 * Bit of a block inside its cell: x + 4 z + 16 y. Plain arrays, no Minecraft.
 */
public final class CaveGrid {
	public static final int CELL = 4, SX = 32, SY = 24, SZ = 32, CELLS = SX * SY * SZ;

	private static final int ROWS = SY * SZ, SLICE = 16;

	private int dx, dy, dz, moved = ROWS;

	/** Block position of the lowest corner, a multiple of 16 in the game. */
	public int originX, originY, originZ;
	final long[] air = new long[CELLS], sky = new long[CELLS];
	final byte[] water = new byte[CELLS];
	final boolean[] known = new boolean[CELLS];
	/** Blocks of each source in the cell, its biome's number and the blocks of land or roof above it. */
	final byte[] lava = new byte[CELLS], heat = new byte[CELLS], plants = new byte[CELLS], ice = new byte[CELLS];
	final short[] biome = new short[CELLS], depth = new short[CELLS];

	public static int index(int cx, int cy, int cz) {
		return cx + SX * (cz + SZ * cy);
	}

	public static int bit(int x, int y, int z) {
		return (x & 3) + 4 * (z & 3) + 16 * (y & 3);
	}

	/** Stores a read cell; true if anything differs from before. */
	public boolean set(int cell, long airMask, long skyMask, int waterBlocks) {
		skyMask &= airMask;
		if (known[cell] && air[cell] == airMask && sky[cell] == skyMask && water[cell] == waterBlocks) return false;
		known[cell] = true;
		air[cell] = airMask;
		sky[cell] = skyMask;
		water[cell] = (byte) waterBlocks;
		return true;
	}

	/** What the air takes from a read cell; true if anything differs. */
	boolean setSources(int cell, int lavaBlocks, int heatBlocks, int plantBlocks, int iceBlocks, short biomeId, int above) {
		if (lava[cell] == lavaBlocks && heat[cell] == heatBlocks && plants[cell] == plantBlocks && ice[cell] == iceBlocks
			&& biome[cell] == biomeId && depth[cell] == above) return false;
		lava[cell] = (byte) lavaBlocks;
		heat[cell] = (byte) heatBlocks;
		plants[cell] = (byte) plantBlocks;
		ice[cell] = (byte) iceBlocks;
		biome[cell] = biomeId;
		depth[cell] = (short) above;
		return true;
	}

	/** Back to unknown; true if it was known. */
	public boolean forget(int cell) {
		if (!known[cell]) return false;
		known[cell] = false;
		air[cell] = sky[cell] = 0;
		water[cell] = 0;
		setSources(cell, 0, 0, 0, 0, (short) 0, 0);
		return true;
	}

	public boolean known(int cell) {
		return known[cell];
	}

	/** Water blocks in the cell. */
	public int water(int cell) {
		return water[cell];
	}

	/** Moves the corner by whole cells, keeping what both places cover. In place: nothing is allocated. */
	public void move(int x, int y, int z) {
		startMove(x, y, z);
		stepMove(System.nanoTime() + Long.MAX_VALUE / 2);
	}

	/** Takes the new corner; until {@link #stepMove} returns true the cells are partly moved. */
	void startMove(int x, int y, int z) {
		dx = Math.floorDiv(x - originX, CELL);
		dy = Math.floorDiv(y - originY, CELL);
		dz = Math.floorDiv(z - originZ, CELL);
		moved = dx == 0 && dy == 0 && dz == 0 ? ROWS : 0;
		originX = x;
		originY = y;
		originZ = z;
	}

	/** Moves rows until done or the deadline ({@link System#nanoTime}) has passed; true when done. */
	boolean stepMove(long deadline) {
		// Row by row, each from a fixed index step away; walking toward that side reads before it writes.
		boolean up = index(dx, dy, dz) > 0;
		int width = Math.max(SX - Math.abs(dx), 0), head = Math.max(-dx, 0);
		while (moved < ROWS) {
			int row = up ? moved : ROWS - 1 - moved, oz = row % SZ + dz, oy = row / SZ + dy;
			int to = row * SX, kept = oz >= 0 && oz < SZ && oy >= 0 && oy < SY ? width : 0;
			if (kept > 0) copyCells(this, index(head + dx, oy, oz), to + head, kept);
			// What has nothing to take from is unread.
			int at = kept > 0 ? head : 0;
			unread(to, to + at);
			unread(to + at + kept, to + SX);
			if (++moved % SLICE == 0 && System.nanoTime() - deadline >= 0) break;
		}
		return moved == ROWS;
	}

	private void copyCells(CaveGrid into, int from, int to, int count) {
		System.arraycopy(known, from, into.known, to, count);
		System.arraycopy(air, from, into.air, to, count);
		System.arraycopy(sky, from, into.sky, to, count);
		System.arraycopy(water, from, into.water, to, count);
		System.arraycopy(lava, from, into.lava, to, count);
		System.arraycopy(heat, from, into.heat, to, count);
		System.arraycopy(plants, from, into.plants, to, count);
		System.arraycopy(ice, from, into.ice, to, count);
		System.arraycopy(biome, from, into.biome, to, count);
		System.arraycopy(depth, from, into.depth, to, count);
	}

	private void unread(int from, int to) {
		Arrays.fill(known, from, to, false);
		Arrays.fill(air, from, to, 0);
		Arrays.fill(sky, from, to, 0);
		Arrays.fill(water, from, to, (byte) 0);
		for (byte[] bytes : new byte[][] {lava, heat, plants, ice}) Arrays.fill(bytes, from, to, (byte) 0);
		Arrays.fill(biome, from, to, (short) 0);
		Arrays.fill(depth, from, to, (short) 0);
	}

	public CaveGrid copy() {
		CaveGrid c = new CaveGrid();
		copyRows(c, 0, System.nanoTime() + Long.MAX_VALUE / 2);
		return c;
	}

	/** Copies rows into another grid from the given one until done or past the deadline; returns the next row, or -1. */
	int copyRows(CaveGrid into, int row, long deadline) {
		into.originX = originX;
		into.originY = originY;
		into.originZ = originZ;
		while (row < ROWS) {
			copyCells(into, row * SX, row * SX, SX);
			if (++row % SLICE == 0 && row < ROWS && System.nanoTime() - deadline >= 0) return row;
		}
		return -1;
	}
}
