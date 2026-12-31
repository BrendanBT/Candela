package dev.candela.perf;

import java.util.Arrays;

/**
 * What F3 and the benchmark read. The rates are of the last second; frame times, lows and stutters are of all drawn
 * frames in the log. A value without enough frames is not available: NaN, or -1 for the stutters.
 */
public record FrameNumbers(int frames, double drawnFps, double shownFps, double generatedFps, double meanMs, double p95Ms,
		double p99Ms, double worstMs, double low1Fps, double low01Fps, int stutters) {
	private static final long WINDOW_NS = 1_000_000_000L;

	public static FrameNumbers of(FrameLog log) {
		long[] times = new long[log.size()];
		int n = 0;
		long sum = 0, recent = 0, recentShown = 0;
		int recentDrawn = 0;
		for (int back = 0; back + 1 < log.size(); back++) {
			long interval = log.interval(back);
			if (interval <= 0L) continue;
			times[n++] = interval;
			sum += interval;
			if (log.age(back) < WINDOW_NS) {
				recent += interval;
				recentDrawn++;
				recentShown += log.shownFor(back);
			}
		}
		Arrays.sort(times, 0, n);
		double second = recent > 0 ? 1.0E9 / recent : Double.NaN;
		int stutters = -1;
		if (n >= 20) {
			long twice = 2 * times[n / 2];
			stutters = 0;
			while (stutters < n && times[n - 1 - stutters] > twice) stutters++;
		}
		return new FrameNumbers(n, recentDrawn * second, recentShown * second, Math.max(0, recentShown - recentDrawn) * second,
			n > 0 ? sum / 1.0E6 / n : Double.NaN,
			n >= 20 ? FrameTimes.percentileMs(times, 0, n, 0.95) : Double.NaN,
			n >= 100 ? FrameTimes.percentileMs(times, 0, n, 0.99) : Double.NaN,
			n > 0 ? times[n - 1] / 1.0E6 : Double.NaN,
			FrameTimes.low(times, 0, n, 100), FrameTimes.low(times, 0, n, 1000), stutters);
	}
}
