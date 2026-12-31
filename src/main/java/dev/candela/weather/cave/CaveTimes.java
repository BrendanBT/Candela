package dev.candela.weather.cave;

import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.Locale;

/** Client thread time per tick. The CPU clock moves in coarse steps on Windows, so only its mean over many ticks counts. */
final class CaveTimes {
	/** The last ticks' wall times. */
	private final long[] samples = new long[1 << 14];
	private int sampled;
	private long wall, cpu, ticks;

	static long cpu() {
		return ManagementFactory.getThreadMXBean().getCurrentThreadCpuTime();
	}

	void add(long wallNanos, long cpuNanos) {
		samples[sampled++ & samples.length - 1] = wallNanos;
		wall += wallNanos;
		cpu += cpuNanos;
		ticks++;
	}

	String percentiles() {
		long[] all = Arrays.copyOf(samples, Math.min(sampled, samples.length));
		Arrays.sort(all);
		if (all.length == 0) return "no ticks";
		return String.format(Locale.ROOT, "%d ticks, wall 99.9th %.3f ms, worst %.3f ms", all.length,
			all[(int) Math.ceil(all.length * 0.999) - 1] / 1e6, all[all.length - 1] / 1e6);
	}

	String means() {
		return String.format(Locale.ROOT, "mean of %d ticks: CPU %.3f ms, wall %.3f ms", ticks, cpu / 1e6 / Math.max(ticks, 1),
			wall / 1e6 / Math.max(ticks, 1));
	}
}
