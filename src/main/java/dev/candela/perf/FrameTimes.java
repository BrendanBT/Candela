package dev.candela.perf;

/** Calculations over frame intervals in nanoseconds, sorted from fastest to slowest in {@code sorted[from, to)}. */
public final class FrameTimes {
	private FrameTimes() {
	}

	/** Frames per second over the mean of the slowest one in {@code part} frames, or NaN with fewer than {@code part}. */
	public static double low(long[] sorted, int from, int to, int part) {
		int n = to - from;
		if (n < part) return Double.NaN;
		int tail = (n + part - 1) / part;
		long sum = 0;
		for (int i = to - tail; i < to; i++) sum += sorted[i];
		return 1.0E9 * tail / sum;
	}

	public static double percentileMs(long[] sorted, int from, int to, double percentile) {
		return sorted[from + (int) Math.round((to - from - 1) * percentile)] / 1.0E6;
	}
}
