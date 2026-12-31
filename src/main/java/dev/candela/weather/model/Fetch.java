package dev.candela.weather.model;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.DoubleBinaryOperator;

/** How far open water reaches from a node towards each of the eight headings, looked at anew each time. */
public final class Fetch {
	/** The reach where no land is met: the sea has no end. */
	public static final double OPEN = 1.0e6;
	/** Blocks out at which the water is looked at, and how much of the first of them may be land. */
	private static final int[] AT = {0, 32, 64, 128, 256, 512, 1024, 2048, 4096};
	private static final int SHORE = 256;
	private static final double HALF = Math.sqrt(0.5);
	/** The eight headings, from +X towards +Z. */
	static final double[][] WAYS = {{1, 0}, {HALF, HALF}, {0, 1}, {-HALF, HALF}, {-1, 0}, {-HALF, -HALF}, {0, -1},
			{HALF, -HALF}};

	private final DoubleBinaryOperator water;

	/** {@code water}: the share of water far off at a place in blocks. */
	public Fetch(DoubleBinaryOperator water) {
		this.water = water;
	}

	/** The eight reaches of node ({@code x}, {@code z}), {@link Sea#SPACING} blocks apart. */
	double[] at(int x, int z) {
		double[] reach = new double[WAYS.length];
		for (int i = 0; i < WAYS.length; i++) {
			reach[i] = reach(water, x * (double) Sea.SPACING, z * (double) Sea.SPACING, WAYS[i][0], WAYS[i][1]);
		}
		return reach;
	}

	/**
	 * Blocks of water from a place towards a unit direction: land near by is passed over, the water ends half way to the
	 * first look that finds land again. 0 where there is only land near by.
	 */
	public static double reach(DoubleBinaryOperator water, double x, double z, double east, double south) {
		int first = -1, before = 0;
		for (int away : AT) {
			boolean wet = water.applyAsDouble(x + east * away, z + south * away) >= 0.5;
			if (first < 0) {
				if (wet) first = away;
				else if (away >= SHORE) return 0;
			} else if (!wet) {
				return (before + away) * 0.5 - first;
			}
			before = away;
		}
		return OPEN;
	}

	/** A map that keeps the {@code most} entries last asked for. */
	static <K, V> Map<K, V> recent(int most) {
		return new LinkedHashMap<>(16, 0.75F, true) {
			@Override
			protected boolean removeEldestEntry(Map.Entry<K, V> eldest) {
				return size() > most;
			}
		};
	}
}
