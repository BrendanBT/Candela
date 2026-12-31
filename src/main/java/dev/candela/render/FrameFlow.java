package dev.candela.render;

import java.util.Arrays;

/** Paces the start of simulation. Only completed rendering work enters the estimate, never our own sleep. */
final class FrameFlow {
	private final long[] samples = new long[120];
	private final long[] sorted = new long[samples.length];
	private int cursor, count;
	private long desired, period;

	void reset() {
		cursor = count = 0;
		desired = period = 0;
	}

	/** Leave margin for ordinary fluctuations. Do not chase a shader compile or loading pause. */
	long update(long work) {
		if (work <= 0 || work >= 100_000_000L) return period;
		samples[cursor] = work;
		cursor = (cursor + 1) % samples.length;
		count = Math.min(count + 1, samples.length);
		if (count >= 30 && cursor % 10 == 0) {
			System.arraycopy(samples, 0, sorted, 0, count);
			Arrays.sort(sorted, 0, count);
			long typical = sorted[count / 2];
			long tail = sorted[(count - 1) * 95 / 100];
			desired = Math.min(50_000_000L, Math.min(typical * 3 / 2, tail * 106 / 100));
			if (period == 0) period = typical;
		}
		// Relax the pace quickly under load and return to faster delivery more gradually.
		if (desired > period) period += Math.min(desired - period, period / 40);
		else if (desired < period * 0.97) period -= Math.min(period - desired, period / 160);
		return period;
	}

	/** Absorb small wake-up errors over several frames. Discard schedule debt after a hitch. */
	static long next(long scheduled, long now, long period) {
		long late = Math.max(0, now - scheduled);
		long correction = late > period / 8 ? 0 : Math.min(late / 4, period / 100);
		return now + period - correction;
	}
}
