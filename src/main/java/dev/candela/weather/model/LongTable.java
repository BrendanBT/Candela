package dev.candela.weather.model;

import java.util.Arrays;

/**
 * A long by a long key, open addressing, nothing boxed. {@link #age} starts a new round and drops what was not
 * asked for in the last {@value #KEPT} rounds. Not thread safe.
 */
final class LongTable {
	private static final int KEPT = 2;

	private long[] keys;
	/** The round each slot was last asked for, 0 where it is free. */
	private int[] asked;
	/** The value of each slot. */
	long[] values;
	private long[] spareKeys;
	private int[] spareAsked;
	private long[] spareValues;
	private int size;
	private int round = 1;

	LongTable() {
		allocate(1024);
	}

	private void allocate(int capacity) {
		keys = new long[capacity];
		asked = new int[capacity];
		values = new long[capacity];
		spareKeys = new long[capacity];
		spareAsked = new int[capacity];
		spareValues = new long[capacity];
	}

	/** The key's slot, or -1. */
	int find(long key) {
		int mask = keys.length - 1;
		for (int slot = home(key, mask); asked[slot] != 0; slot = slot + 1 & mask) {
			if (keys[slot] != key) continue;
			asked[slot] = round;
			return slot;
		}
		return -1;
	}

	/** A slot for a key not yet held. May move {@link #values}. */
	int add(long key) {
		if (2 * (size + 1) > keys.length) rebuild(keys.length * 2, 0);
		size++;
		return place(key, round);
	}

	void age() {
		round++;
		rebuild(keys.length, round - KEPT);
	}

	private int place(long key, int when) {
		int mask = keys.length - 1;
		int slot = home(key, mask);
		while (asked[slot] != 0) slot = slot + 1 & mask;
		keys[slot] = key;
		asked[slot] = when;
		return slot;
	}

	private void rebuild(int capacity, int oldest) {
		long[] oldKeys = keys, oldValues = values;
		int[] oldAsked = asked;
		if (capacity == oldKeys.length) {
			keys = spareKeys;
			asked = spareAsked;
			values = spareValues;
			spareKeys = oldKeys;
			spareAsked = oldAsked;
			spareValues = oldValues;
			Arrays.fill(asked, 0);
		} else {
			allocate(capacity);
		}
		size = 0;
		for (int from = 0; from < oldKeys.length; from++) {
			if (oldAsked[from] == 0 || oldAsked[from] < oldest) continue;
			values[place(oldKeys[from], oldAsked[from])] = oldValues[from];
			size++;
		}
	}

	private static int home(long key, int mask) {
		return (int) (key * 0x9E3779B97F4A7C15L >>> 32) & mask;
	}
}
