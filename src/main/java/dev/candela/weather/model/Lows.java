package dev.candela.weather.model;

/**
 * The lows of one ring, stepped with it: its peaks only say where a low is drawn to and how strong it would be. Place,
 * strength and closing follow with delays, so no low jumps or appears at once. Not safe to share between threads.
 */
final class Lows {
	static final int SLOTS = 18;
	/** Numbers of the slots in a state: place (in places, not wrapped), strength and closing of each. Alive while strength > 0. */
	static final int SIZE = 3 * SLOTS;
	/** Steps ahead at which lows are read: about the delay of the following of their place. */
	static final int LEAD = 5;
	/** The most a strength can change a step, over its whole range: 6 to 7 hPa an hour. */
	private static final double FASTEST = 0.2;
	/** Shares a step: delays of 8000 and 12000 ticks. */
	private static final double MOVE = 0.15;
	private static final double CLOSE = 0.1;
	/** Places: a peak further off is another trough, and a trough pulls only within {@link #WAVE}. */
	private static final double REACH = 1.5;
	private static final double WAVE = 2.25;
	/** What a fading low loses a step besides its share, so that it ends. */
	private static final double SPENT = 0.002;
	/** The ring's value at the peak of a low of full strength. */
	private static final double FULL = 8;

	/** Place, strength and closing each peak asks for. */
	private final double[] place = new double[Ring.PLACES];
	private final double[] deep = new double[Ring.PLACES];
	private final double[] shut = new double[Ring.PLACES];
	private int peaks;
	/** The nearest low of each peak and the nearest peak of each low, or -1. */
	private final int[] low = new int[Ring.PLACES];
	private final int[] peak = new int[SLOTS];
	private final boolean[] free = new boolean[SLOTS];

	/** Steps the slots of {@code state}, whose ring is already new; {@code before} is the ring one step ago. */
	void step(double[] before, double[] state) {
		find(before, state);
		pair(state);
		for (int m = 0; m < SLOTS; m++) {
			int at = Ring.PLACES + 3 * m, n = peak[m];
			double a = state[at + 1];
			free[m] = a == 0;
			if (free[m]) continue;
			if (n >= 0 && low[n] == m) {
				double d = apart(place[n], state[at]);
				state[at] += MOVE * d * (1 - d / WAVE * (d / WAVE));
				state[at + 1] += pace(deep[n] - a);
				state[at + 2] += CLOSE * (shut[n] - state[at + 2]);
			} else {
				state[at + 1] = Math.max(0, a - pace(a) - SPENT);
				// A low that fills closes its warm sector.
				state[at + 2] += CLOSE * (1 - state[at + 2]);
			}
		}
		int next = 0;
		for (int n = 0; n < peaks; n++) {
			if (low[n] >= 0 && peak[low[n]] == n) continue;
			while (next < SLOTS && !free[next]) next++;
			if (next == SLOTS) return;
			int at = Ring.PLACES + 3 * next++;
			state[at] = place[n];
			state[at + 1] = pace(deep[n]);
			state[at + 2] = shut[n];
		}
	}

	/** The troughs of pressure: peaks of the ring. */
	private void find(double[] before, double[] x) {
		peaks = 0;
		for (int i = 0; i < Ring.PLACES; i++) {
			double here = x[i], left = x[(i + Ring.PLACES - 1) % Ring.PLACES], right = x[(i + 1) % Ring.PLACES];
			if (here <= left || here < right) continue;
			double bend = left - 2 * here + right;
			double offset = bend < 0 ? 0.5 * (left - right) / bend : 0;
			// Height and standing out are taken at the peak itself, which moves smoothly from one place to the next.
			int at = offset < 0 ? i - 1 : i;
			double part = offset < 0 ? 1 + offset : offset;
			double top = Ring.along(x, at, part);
			double out = top - Math.max(Ring.along(x, at - 2, part), Ring.along(x, at + 2, part));
			double depth = Curves.smooth(3.5, FULL, top) * Curves.smooth(0, 3, out);
			if (depth <= 0) continue;
			place[peaks] = i + offset;
			deep[peaks] = depth;
			shut[peaks++] = Curves.smooth(0, 0.72, Ring.along(before, at, part) - top);
		}
	}

	/** Finds the nearest of each other among the living lows and the peaks. */
	private void pair(double[] state) {
		java.util.Arrays.fill(low, 0, peaks, -1);
		for (int m = 0; m < SLOTS; m++) {
			peak[m] = -1;
			int at = Ring.PLACES + 3 * m;
			if (state[at + 1] <= 0) continue;
			double best = REACH;
			for (int n = 0; n < peaks; n++) {
				double far = Math.abs(apart(place[n], state[at]));
				if (far < best) {
					best = far;
					peak[m] = n;
				}
				if (far < REACH && (low[n] < 0 || far < Math.abs(apart(place[n], state[Ring.PLACES + 3 * low[n]])))) low[n] = m;
			}
		}
	}

	/** Strength won in a step towards one {@code gap} away: small gaps close within the step, a gap of 1 at the top pace. */
	private static double pace(double gap) {
		return gap / (1 + (1 / FASTEST - 1) * Math.abs(gap));
	}

	/** Places from {@code from} to {@code to}, the short way round the ring. */
	private static double apart(double to, double from) {
		double d = to - from;
		return d - Ring.PLACES * Math.floor(d / Ring.PLACES + 0.5);
	}
}
