package dev.candela.weather;

import java.util.Arrays;

/**
 * A sliding, world-aligned window of climate tiles, built from one sample per probed chunk. Tiles live in a ring, so
 * a window that moves keeps what it already knew. Written by one thread; others read snapshots.
 */
public final class ClimateTiles {
	public static final int TILE = 64;
	/** Tiles to a side, and with far land, which reaches further. */
	public static final int SIDE = 48;
	public static final int FAR_SIDE = 72;
	private static final int CHUNKS = TILE / 16;
	private static final int PER_TILE = CHUNKS * CHUNKS;
	private static final int VALUES = 5;
	/** Of those, the last is a climate row: a tile takes the commonest, the others the mean. */
	private static final int ROW = 4;
	/** Unprobed tiles fade to neutral over this many tiles. */
	private static final int BLEND = 2;
	private static final int SNAPSHOT_TICKS = 20;
	/** Ten keyframes over which a newly probed tile comes into the climate; those of the first moments are there at once. */
	private static final int FADE_TICKS = 1000;
	private static final int SETTLING = 600;
	private static final int NONE = Integer.MIN_VALUE;

	final int side;
	private final int[] ownerX;
	private final int[] ownerZ;
	private final float[] samples;
	/** When each chunk was last probed, or NONE. */
	private final int[] probed;
	/** Whether a chunk's sample came from far land rather than the loaded chunk. */
	private final boolean[] far;
	/** Each tile's mean values and share of probed chunks, redone only for tiles that changed. */
	private final float[][] means;
	private final boolean[] stale;
	/** When each tile was first probed, or NONE; and the first tick a snapshot was asked for. */
	private final int[] born;
	private int first = NONE;
	private int originX, originZ;
	private boolean changed;
	private int snapshotTick;
	private volatile ClimateSnapshot snapshot;

	public ClimateTiles() {
		this(SIDE);
	}

	public ClimateTiles(int side) {
		this.side = side;
		ownerX = new int[side * side];
		ownerZ = new int[side * side];
		samples = new float[side * side * PER_TILE * VALUES];
		probed = new int[side * side * PER_TILE];
		far = new boolean[side * side * PER_TILE];
		means = new float[VALUES + 1][side * side];
		stale = new boolean[side * side];
		born = new int[side * side];
		clear();
	}

	public void clear() {
		Arrays.fill(ownerX, NONE);
		Arrays.fill(ownerZ, NONE);
		Arrays.fill(probed, NONE);
		Arrays.fill(stale, true);
		Arrays.fill(born, NONE);
		first = NONE;
		originX = originZ = 0;
		changed = true;
		snapshot = null;
	}

	/** Puts the window's lowest corner at these tile coordinates. Cheap when it has not moved. */
	public void moveTo(int tileX, int tileZ) {
		if (tileX == originX && tileZ == originZ && ownerX[slot(tileX, tileZ)] == tileX) return;
		originX = tileX;
		originZ = tileZ;
		for (int z = tileZ; z < tileZ + side; z++) {
			for (int x = tileX; x < tileX + side; x++) {
				int slot = slot(x, z);
				if (ownerX[slot] == x && ownerZ[slot] == z) continue;
				ownerX[slot] = x;
				ownerZ[slot] = z;
				Arrays.fill(probed, slot * PER_TILE, (slot + 1) * PER_TILE, NONE);
				born[slot] = NONE;
				stale[slot] = true;
				changed = true;
			}
		}
	}

	int originX() {
		return originX;
	}

	int originZ() {
		return originZ;
	}

	/** Whether nothing in the window has been probed: a join, another dimension, a jump past its width. */
	boolean empty() {
		for (int chunk = 0; chunk < probed.length; chunk++) {
			if (probed[chunk] != NONE) return false;
		}
		return true;
	}

	/** The window has been filled whole: all of it counts at once, and only later changes fade in. */
	void filled(int tick) {
		for (int slot = 0; slot < born.length; slot++) born[slot] = tick - FADE_TICKS;
		changed = true;
		snapshot = null;
	}

	/** Takes over what another window knew of the tiles both cover. */
	void keep(ClimateTiles from) {
		for (int old = 0; old < from.side * from.side; old++) {
			int x = from.ownerX[old], z = from.ownerZ[old];
			if (x == NONE) continue;
			int slot = slot(x, z);
			if (ownerX[slot] != x || ownerZ[slot] != z) continue;
			int to = slot * PER_TILE, at = old * PER_TILE;
			System.arraycopy(from.samples, at * VALUES, samples, to * VALUES, PER_TILE * VALUES);
			System.arraycopy(from.probed, at, probed, to, PER_TILE);
			System.arraycopy(from.far, at, far, to, PER_TILE);
			born[slot] = from.born[old];
			first = from.first;
			stale[slot] = true;
			changed = true;
		}
	}

	/** Records what one loaded chunk looks like. Ignored outside the window. */
	public void put(int chunkX, int chunkZ, float temperature, float downfall, float water, float height, int tick) {
		put(chunkX, chunkZ, temperature, downfall, water, height, -1, tick);
	}

	/** The same with the chunk's climate row, -1 where it has none of its own. */
	public void put(int chunkX, int chunkZ, float temperature, float downfall, float water, float height, int row,
						int tick) {
		int index = index(chunkX, chunkZ);
		if (index >= 0) store(index, false, temperature, downfall, water, height, row, tick);
	}

	/** The same from far land: it never replaces what a loaded chunk showed. */
	public void putFar(int chunkX, int chunkZ, float temperature, float downfall, float water, float height, int tick) {
		putFar(chunkX, chunkZ, temperature, downfall, water, height, -1, tick);
	}

	public void putFar(int chunkX, int chunkZ, float temperature, float downfall, float water, float height, int row,
							int tick) {
		int index = index(chunkX, chunkZ);
		if (index >= 0 && (probed[index] == NONE || far[index])) store(index, true, temperature, downfall, water, height, row, tick);
	}

	private void store(int index, boolean fromFar, float temperature, float downfall, float water, float height, int row, int tick) {
		int at = index * VALUES;
		if (probed[index] == NONE || samples[at] != temperature || samples[at + 1] != downfall
				|| samples[at + 2] != water || samples[at + 3] != height || samples[at + 4] != row) {
			samples[at] = temperature;
			samples[at + 1] = downfall;
			samples[at + 2] = water;
			samples[at + 3] = height;
			samples[at + 4] = row;
			stale[index / PER_TILE] = true;
			changed = true;
		}
		far[index] = fromFar;
		probed[index] = tick;
	}

	/** True for a chunk in the window never probed as loaded, or not for {@code age} ticks. */
	boolean due(int chunkX, int chunkZ, int tick, int age) {
		int index = index(chunkX, chunkZ);
		return index >= 0 && (probed[index] == NONE || far[index] || tick - probed[index] >= age);
	}

	/** True for a chunk in the window with no sample, or a far one {@code age} ticks old. */
	boolean wantsFar(int chunkX, int chunkZ, int tick, int age) {
		int index = index(chunkX, chunkZ);
		return index >= 0 && (probed[index] == NONE || far[index] && tick - probed[index] >= age);
	}

	/** The temperature and downfall of the probed tile nearest a chunk, or null with none. */
	float[] nearest(int chunkX, int chunkZ) {
		int column = Math.floorDiv(chunkX, CHUNKS) - originX, row = Math.floorDiv(chunkZ, CHUNKS) - originZ;
		float[] found = null;
		int best = Integer.MAX_VALUE;
		for (int z = 0; z < side; z++) {
			for (int x = 0; x < side; x++) {
				int slot = slot(originX + x, originZ + z);
				int distance = (x - column) * (x - column) + (z - row) * (z - row);
				if (distance >= best || means[VALUES][slot] == 0) continue;
				best = distance;
				found = new float[] {means[0][slot], means[1][slot]};
			}
		}
		return found;
	}

	/** The latest snapshot, rebuilt only if something changed and the last one is a second old. */
	public ClimateSnapshot snapshot(int tick) {
		if (snapshot == null || changed && tick - snapshotTick >= SNAPSHOT_TICKS) {
			changed = false;
			snapshotTick = tick;
			if (first == NONE) first = tick;
			snapshot = build(tick);
		}
		return snapshot;
	}

	private ClimateSnapshot build(int tick) {
		float[][] fields = new float[ClimateSnapshot.FIELDS][side * side];
		float[] known = fields[ClimateSnapshot.KNOWN];
		// Only High and Extreme, which keep the wider window, go by the measured climate.
		byte[] rows = side == SIDE ? null : new byte[side * side];
		for (int row = 0; row < side; row++) {
			for (int column = 0; column < side; column++) {
				int tile = row * side + column, slot = slot(originX + column, originZ + row);
				if (stale[slot]) mean(slot);
				for (int value = 0; value < ROW; value++) fields[value][tile] = means[value][slot];
				if (rows != null) rows[tile] = (byte) means[ROW][slot];
				known[tile] = means[VALUES][slot];
				float age = 1;
				if (known[tile] > 0) {
					if (born[slot] == NONE) born[slot] = tick - first < SETTLING ? tick - FADE_TICKS : tick;
					age = Math.min(1, (tick - born[slot]) / (float) FADE_TICKS);
					changed |= age < 1;
				}
				fields[ClimateSnapshot.AGE][tile] = age;
			}
		}
		for (int row = 0; row < side; row++) {
			for (int column = 0; column < side; column++) {
				int tile = row * side + column;
				float trust = trust(known, column, row);
				blend(fields[ClimateSnapshot.TEMPERATURE], tile, ClimateSnapshot.NEUTRAL_TEMPERATURE, trust);
				blend(fields[ClimateSnapshot.DOWNFALL], tile, ClimateSnapshot.NEUTRAL_DOWNFALL, trust);
				blend(fields[ClimateSnapshot.WATER], tile, ClimateSnapshot.NEUTRAL_WATER, trust);
				blend(fields[ClimateSnapshot.HEIGHT], tile, ClimateSnapshot.NEUTRAL_HEIGHT, trust);
			}
		}
		slopes(fields);
		return new ClimateSnapshot(originX, originZ, side, fields, rows);
	}

	private void mean(int slot) {
		int count = 0;
		for (int value = 0; value < VALUES; value++) means[value][slot] = 0;
		for (int chunk = slot * PER_TILE; chunk < (slot + 1) * PER_TILE; chunk++) {
			if (probed[chunk] == NONE) continue;
			count++;
			for (int value = 0; value < VALUES; value++) means[value][slot] += samples[chunk * VALUES + value];
		}
		for (int value = 0; value < ROW && count > 0; value++) means[value][slot] /= count;
		means[ROW][slot] = commonest(slot);
		means[VALUES][slot] = (float) count / PER_TILE;
		stale[slot] = false;
	}

	/** The climate row most of a tile's chunks have, or -1. */
	private int commonest(int slot) {
		int found = -1, most = 0;
		for (int chunk = slot * PER_TILE; chunk < (slot + 1) * PER_TILE; chunk++) {
			if (probed[chunk] == NONE) continue;
			int row = (int) samples[chunk * VALUES + ROW], times = 0;
			if (row < 0) continue;
			for (int other = slot * PER_TILE; other < (slot + 1) * PER_TILE; other++) {
				if (probed[other] != NONE && (int) samples[other * VALUES + ROW] == row) times++;
			}
			if (times > most) {
				most = times;
				found = row;
			}
		}
		return found;
	}

	/** A tile is trusted no more than its neighbours allow, so values change gradually towards unknown land. */
	private float trust(float[] known, int column, int row) {
		float trust = known[row * side + column];
		for (int dz = -BLEND; dz <= BLEND && trust > 0; dz++) {
			for (int dx = -BLEND; dx <= BLEND; dx++) {
				int x = column + dx, z = row + dz;
				float other = x < 0 || x >= side || z < 0 || z >= side ? 0 : known[z * side + x];
				trust = Math.min(trust, other + (float) Math.max(Math.abs(dx), Math.abs(dz)) / BLEND);
			}
		}
		return trust;
	}

	private static void blend(float[] field, int tile, float neutral, float trust) {
		field[tile] = neutral + (field[tile] - neutral) * trust;
	}

	private void slopes(float[][] fields) {
		float[] height = fields[ClimateSnapshot.HEIGHT];
		for (int row = 0; row < side; row++) {
			for (int column = 0; column < side; column++) {
				int tile = row * side + column;
				float west = column > 0 ? height[tile - 1] : ClimateSnapshot.NEUTRAL_HEIGHT;
				float east = column < side - 1 ? height[tile + 1] : ClimateSnapshot.NEUTRAL_HEIGHT;
				float north = row > 0 ? height[tile - side] : ClimateSnapshot.NEUTRAL_HEIGHT;
				float south = row < side - 1 ? height[tile + side] : ClimateSnapshot.NEUTRAL_HEIGHT;
				fields[ClimateSnapshot.SLOPE_X][tile] = (east - west) / (2 * TILE);
				fields[ClimateSnapshot.SLOPE_Z][tile] = (south - north) / (2 * TILE);
			}
		}
	}

	/** Index of a chunk's sample, or -1 outside the window. */
	private int index(int chunkX, int chunkZ) {
		int x = Math.floorDiv(chunkX, CHUNKS), z = Math.floorDiv(chunkZ, CHUNKS);
		int slot = slot(x, z);
		if (ownerX[slot] != x || ownerZ[slot] != z) return -1;
		return slot * PER_TILE + Math.floorMod(chunkZ, CHUNKS) * CHUNKS + Math.floorMod(chunkX, CHUNKS);
	}

	private int slot(int tileX, int tileZ) {
		return Math.floorMod(tileZ, side) * side + Math.floorMod(tileX, side);
	}
}
