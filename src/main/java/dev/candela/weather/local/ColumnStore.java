package dev.candela.weather.local;

import java.util.Arrays;

/** A wrapping window of columns, 256 blocks across. A cell that another has taken over reads as unknown. */
final class ColumnStore implements Columns {
	static final int SIDE = 128;
	private final long[] tags;
	private final float[] solid;
	private final float[] leaf;
	private final boolean[] wet;
	/** Slots written with something new since the last copy. */
	private final boolean[] changed;

	ColumnStore() {
		tags = new long[SIDE * SIDE];
		solid = new float[SIDE * SIDE];
		leaf = new float[SIDE * SIDE];
		wet = new boolean[SIDE * SIDE];
		changed = new boolean[SIDE * SIDE];
		Arrays.fill(tags, Long.MIN_VALUE);
	}

	private ColumnStore(ColumnStore other) {
		tags = other.tags.clone();
		solid = other.solid.clone();
		leaf = other.leaf.clone();
		wet = other.wet.clone();
		changed = other.changed.clone();
	}

	/** For the worker: nothing written later shows in it. */
	ColumnStore copy() {
		ColumnStore copy = new ColumnStore(this);
		Arrays.fill(changed, false);
		return copy;
	}

	private static int slot(int x, int z) {
		return (x & SIDE - 1) + (z & SIDE - 1) * SIDE;
	}

	private static long tag(int x, int z) {
		return (long) x << 32 | z & 0xFFFFFFFFL;
	}

	boolean known(int x, int z) {
		return tags[slot(x, z)] == tag(x, z);
	}

	void put(int x, int z, float solidTop, float leafTop, boolean water) {
		int slot = slot(x, z);
		if (tags[slot] != tag(x, z) || solid[slot] != solidTop || leaf[slot] != leafTop || wet[slot] != water) changed[slot] = true;
		tags[slot] = tag(x, z);
		solid[slot] = solidTop;
		leaf[slot] = leafTop;
		wet[slot] = water;
	}

	@Override
	public boolean changed(int x, int z) {
		return known(x, z) && changed[slot(x, z)];
	}

	@Override
	public float solid(int x, int z) {
		return known(x, z) ? solid[slot(x, z)] : Float.NaN;
	}

	@Override
	public float leaf(int x, int z) {
		return known(x, z) ? leaf[slot(x, z)] : Float.NaN;
	}

	@Override
	public boolean wet(int x, int z) {
		return known(x, z) && wet[slot(x, z)];
	}
}
