package dev.candela.weather.model;

/** The daily course of heating. Day time 0 is sunrise, 6000 noon. */
public final class DayCycle {
	private static final int DAY = 24000;
	private static final int COLDEST = 23000;
	private static final int WARMEST = 8000;
	// Day time, mixed layer depth in metres: grows late in the morning, holds, collapses at dusk.
	private static final int[] TIMES = {0, 1000, 4000, 6500, 10000, 11500, 13000, 24000};
	private static final double[] DEPTHS = {150, 200, 800, 1500, 1600, 1300, 160, 150};

	private DayCycle() {
	}

	/** -1 just before sunrise, 1 in mid afternoon. */
	public static double warmth(long dayTime) {
		double since = Math.floorMod(dayTime - COLDEST, (long) DAY);
		double rise = Math.floorMod(WARMEST - COLDEST, DAY);
		double phase = since < rise ? since / rise : 1 + (since - rise) / (DAY - rise);
		return -Math.cos(Math.PI * phase);
	}

	/** 0 at night, 1 at noon: how strongly the sun heats the ground. */
	public static double sun(long dayTime) {
		double time = Math.floorMod(dayTime, (long) DAY);
		return Math.max(0, Math.sin(Math.PI * time / 12000));
	}

	public static double mixedDepth(long dayTime) {
		double time = Math.floorMod(dayTime, (long) DAY);
		int i = 0;
		while (time > TIMES[i + 1]) i++;
		return Curves.lerp(DEPTHS[i], DEPTHS[i + 1], (time - TIMES[i]) / (TIMES[i + 1] - TIMES[i]));
	}
}
