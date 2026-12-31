package dev.candela.weather.model;

import dev.candela.weather.WeatherNoise;
import java.util.ArrayList;
import java.util.List;

/**
 * Lorenz's 1996 ring of 36 values: the chaos under the weather. One per band of the world, run in once and then stepped
 * from tick 0, so it never repeats, never jumps and is the same everywhere without a packet. Only + - x in its steps.
 * Its {@link Lows} step with it, behind the 36 values in the same state. The end of the run-in is kept as the
 * {@link #history} before tick 0.
 * Safe to ask from any thread.
 */
public final class Ring {
	public static final int PLACES = 36;
	/** Ticks a step: 0.01 of the model's unit, which is five game days. */
	public static final long STEP = 1200;
	private static final double DT = 0.01;
	private static final int RUN_IN = 4000;
	/** Steps before tick 0 that are kept. */
	public static final int HISTORY = 64;
	/** Steps between checkpoints: eight game days. */
	private static final int SEGMENT = 160;
	private static final int KEPT = 4;
	private static final double YEAR = 2304000;

	/** The state at step -m of the run-in by m, its lows with it; 0 is unused. */
	private final double[][] runIn = new double[HISTORY + 1][];
	private final List<double[]> checkpoints = new ArrayList<>();
	private final double[][][] segments = new double[KEPT][][];
	private final int[] numbers = new int[KEPT];
	private int oldest;
	private final double[][] k = new double[4][PLACES];
	private final double[] trial = new double[PLACES];
	private final double[] before = new double[PLACES];
	private final Lows lows = new Lows();

	/** {@code nudge} changes the start by that share: for checking that the weather depends on it. */
	public Ring(long seed, int band, double nudge) {
		double[] state = new double[PLACES + Lows.SIZE];
		for (int i = 0; i < PLACES; i++) {
			state[i] = 8 + 4 * ((WeatherNoise.hash(seed, band, i) >>> 11) * 0x1.0p-53 - 0.5);
		}
		double summer = forcing(0);
		for (int i = 0; i < RUN_IN; i++) {
			int left = RUN_IN - i;
			if (left <= HISTORY) runIn[left] = state.clone();
			step(state, summer);
		}
		state[0] *= 1 + nudge;
		checkpoints.add(state);
		java.util.Arrays.fill(numbers, -1);
	}

	/** 8 in summer to 10 in winter; the warmest time is that of the climate's year. */
	public static double forcing(double ticks) {
		return 9 - StrictMath.sin(Math.PI * 2 * (ticks % YEAR) / YEAR);
	}

	/** The value at a place (in places along the ring, periodic) and tick, cubic in both. */
	public synchronized double value(double ticks, double place) {
		double[] weights = new double[4];
		double at = Math.max(0, ticks) / STEP;
		int step = (int) at;
		cubic(at - step, weights);
		int i = (int) Math.floor(place);
		double f = place - i;
		double sum = 0;
		for (int n = 0; n < 4; n++) {
			double[] state = state(Math.max(0, step + n - 1));
			sum += weights[n] * along(state, i, f);
		}
		return sum;
	}

	/** All places at a tick, cubic in time, into {@code out}. */
	public synchronized void state(double ticks, double[] out) {
		double[] weights = new double[4];
		double at = Math.max(0, ticks) / STEP;
		int step = (int) at;
		cubic(at - step, weights);
		java.util.Arrays.fill(out, 0);
		for (int n = 0; n < 4; n++) {
			double[] state = state(Math.max(0, step + n - 1));
			for (int i = 0; i < PLACES; i++) out[i] += weights[n] * state[i];
		}
	}

	/** As {@link #state}, but before tick 0 the ring as it ran in, back to {@link #HISTORY} steps. For the sea alone. */
	public synchronized void history(double ticks, double[] out) {
		if (ticks >= 0) {
			state(ticks, out);
			return;
		}
		double[] weights = new double[4];
		double at = Math.max(-HISTORY, ticks / STEP);
		int step = (int) Math.floor(at);
		cubic(at - step, weights);
		java.util.Arrays.fill(out, 0);
		for (int n = 0; n < 4; n++) {
			double[] state = row(step + n - 1);
			for (int i = 0; i < PLACES; i++) out[i] += weights[n] * state[i];
		}
	}

	/**
	 * The lows at a tick: place along the ring (not wrapped), 0..1 depth and 0..1 closing of each into {@code out};
	 * returns how many, {@link Lows#SLOTS} at most.
	 */
	public synchronized int lows(double ticks, double[][] out) {
		return lowsAt(Math.max(0, ticks) / STEP + Lows.LEAD, out);
	}

	/** As {@link #lows}, but before tick 0 those of the {@link #history}. For the sea alone. */
	public synchronized int pastLows(double ticks, double[][] out) {
		return lowsAt(Math.max(-HISTORY, ticks / STEP) + Lows.LEAD, out);
	}

	/** The lows at a time in steps, linear between them. */
	private int lowsAt(double at, double[][] out) {
		int step = (int) Math.floor(at);
		double f = at - step;
		double[] from = row(step), to = row(step + 1);
		int count = 0;
		for (int i = PLACES; i < from.length; i += 3) {
			double depth = from[i + 1] + (to[i + 1] - from[i + 1]) * f;
			if (depth <= 0) continue;
			// A low just born has no place before.
			double[] old = from[i + 1] == 0 ? to : from, low = out[count++];
			low[0] = old[i] + (to[i] - old[i]) * f;
			low[1] = depth;
			low[2] = old[i + 2] + (to[i + 2] - old[i + 2]) * f;
		}
		return count;
	}

	/** A copy of place, depth and closing of every slot at a step: for checks. */
	public synchronized double[] slots(int step) {
		return java.util.Arrays.copyOfRange(state(step), PLACES, PLACES + Lows.SIZE);
	}

	/** Cubic between the places of a state. */
	static double along(double[] state, int i, double f) {
		double a = state[Math.floorMod(i - 1, PLACES)], b = state[Math.floorMod(i, PLACES)];
		double c = state[Math.floorMod(i + 1, PLACES)], d = state[Math.floorMod(i + 2, PLACES)];
		return b + 0.5 * f * (c - a + f * (2 * a - 5 * b + 4 * c - d + f * (3 * (b - c) + d - a)));
	}

	private static void cubic(double f, double[] weights) {
		weights[0] = f * (-0.5 + f * (1 - 0.5 * f));
		weights[1] = 1 + f * f * (-2.5 + 1.5 * f);
		weights[2] = f * (0.5 + f * (2 - 1.5 * f));
		weights[3] = f * f * (-0.5 + 0.5 * f);
	}

	/** The state at a step, of the run-in before step 0. */
	private double[] row(int step) {
		return step >= 0 ? state(step) : runIn[Math.min(HISTORY, -step)];
	}

	private double[] state(int step) {
		int number = step / SEGMENT;
		for (int i = 0; i < KEPT; i++) {
			if (numbers[i] == number) return segments[i][step % SEGMENT];
		}
		while (checkpoints.size() <= number) {
			int last = checkpoints.size() - 1;
			double[] state = checkpoints.get(last).clone();
			for (int i = 0; i < SEGMENT; i++) step(state, forcing((double) ((long) last * SEGMENT + i) * STEP));
			checkpoints.add(state);
		}
		double[][] segment = new double[SEGMENT][];
		segment[0] = checkpoints.get(number);
		for (int i = 1; i < SEGMENT; i++) {
			segment[i] = segment[i - 1].clone();
			step(segment[i], forcing((double) ((long) number * SEGMENT + i - 1) * STEP));
		}
		segments[oldest] = segment;
		numbers[oldest] = number;
		oldest = (oldest + 1) % KEPT;
		return segment[step % SEGMENT];
	}

	/** Runge-Kutta of the fourth order, then the lows. */
	private void step(double[] state, double force) {
		System.arraycopy(state, 0, before, 0, PLACES);
		for (int stage = 0; stage < 4; stage++) {
			double share = stage == 0 ? 0 : stage == 3 ? DT : DT / 2;
			for (int i = 0; i < PLACES; i++) trial[i] = stage == 0 ? state[i] : state[i] + share * k[stage - 1][i];
			for (int i = 0; i < PLACES; i++) {
				k[stage][i] = (trial[(i + 1) % PLACES] - trial[(i + PLACES - 2) % PLACES]) * trial[(i + PLACES - 1) % PLACES]
						- trial[i] + force;
			}
		}
		for (int i = 0; i < PLACES; i++) state[i] += DT / 6 * (k[0][i] + 2 * k[1][i] + 2 * k[2][i] + k[3][i]);
		lows.step(before, state);
	}
}
