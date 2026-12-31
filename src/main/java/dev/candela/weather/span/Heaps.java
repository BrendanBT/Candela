package dev.candela.weather.span;

import dev.candela.weather.WeatherNoise;
import dev.candela.weather.model.Curves;
import java.util.Arrays;

/**
 * Heaps: each round a site of a jittered, widely bent grid, small and large, gathered in places, with gaps between them
 * that are wide when little is covered and shrink to nothing as the amount nears 1. The filled share is the amount. A
 * column's {@link #shape} holds at any amount; {@link #mask} thresholds it. The same place, time and seed give the same
 * heaps to the map and to the drawing. One per caller, one thread.
 */
public final class Heaps {
	/** The depth of no stored shape, and that shape. */
	static final int NONE_DEPTH = Short.MIN_VALUE;
	public static final int NONE = NONE_DEPTH << 3;
	/** Blocks between sites. */
	private static final int LOW_PITCH = 168, MID_PITCH = 132;
	/** The shapes' time runs this much slower than the game's. */
	private static final double PACE = 0.3;
	/** The shapes' time over which each site wanders to its next place, each at its own phase. */
	private static final double AGE = 3600;
	/** How far inside their heaps the sample places are, sorted; made once, at first use. */
	private static final float[] LOW = new Heaps().depths(true), MID = new Heaps().depths(false);
	private static final int SLOTS = 512;
	private static final int NOISES = 7;

	/** Where the last sites looked at stand, one slot by the site's place. */
	private final long[] keyI = new long[SLOTS], keyJ = new long[SLOTS], keySeed = new long[SLOTS];
	private final double[] keyTime = new double[SLOTS], siteX = new double[SLOTS], siteZ = new double[SLOTS];
	/** How far each site's heap reaches past an even share, in pitches: most little, a few much. */
	private final double[] siteSize = new double[SLOTS];
	/** The full height of each site's heap, in steps above the lowest. */
	private final int[] siteTop = new int[SLOTS];
	/** The nine sites round the last place looked at, which the next place mostly shares. */
	private final double[] x = new double[9], z = new double[9], size = new double[9];
	private final int[] top = new int[9];
	private long west, north, roundSeed;
	private double roundTime = Double.NaN;
	/** Low then middle: the two near warps, the roughness, the underside, the two wide warps and the gathering. */
	private final NoiseCursor[] cursors = new NoiseCursor[2 * NOISES];
	/** Of the last place looked at: the two nearest heaps' distances and the nearest one's {@link #siteTop}. */
	private double first, second;
	private int firstTop;

	public Heaps() {
		Arrays.fill(keyTime, Double.NaN);
		for (int i = 0; i < cursors.length; i++) cursors[i] = new NoiseCursor();
	}

	/** The cells from a map's column to its cell of the layer's drifting frame. */
	public static int shift(double drift) {
		return (int) Math.floor(0.5 - drift / SpanMap.CELL);
	}

	/**
	 * What one column is at any amount: how far inside its heap it lies in 16ths of a block, the heap's full height and
	 * whether its underside is raised at the rim. The place (a, b) is the centre of the cell in the layer's drifting frame.
	 */
	public int shape(boolean low, long worldSeed, double a, double b, long gameTime) {
		long seed = worldSeed + (low ? 0x10000 : 0x20000);
		double inside = inside(low, seed, a, b, gameTime * PACE);
		int depth = (int) Math.clamp(Math.round(16 * inside), NONE_DEPTH + 1, Short.MAX_VALUE);
		int top = firstTop;
		int raised = cursors[(low ? 0 : NOISES) + 3].value(seed + 4, a / 24, b / 24) > 0.5 ? 1 : 0;
		return depth << 3 | top << 1 | raised;
	}

	/** The steps of a column of a {@link #shape} as a mask, bit 0 the base step, 0 for none. */
	public static int mask(boolean low, int shape, float amount) {
		if (amount < 0.002F) return 0;
		double inside = (shape >> 3) / 16.0;
		// The share of places deeper inside than this one's threshold is the amount.
		double edge = amount >= 0.999F ? -1000 : (low ? LOW : MID)[Math.min(65535, (int) ((1 - amount) * 65536))];
		if (inside <= edge) return 0;
		double past = inside - Math.max(edge, 0);
		int top = 3 + (shape >> 1 & 3);
		int steps = 2 + (int) Math.round((top - 2) * Math.sqrt(Math.clamp(past / 48, 0, 1)));
		int mask = (1 << steps) - 1;
		// A flat base with a stepped rim: the outer ring sits a step higher in places.
		if (past < 16 && (shape & 1) != 0) mask &= mask << 1;
		return mask;
	}

	/** {@link #shape} and {@link #mask} of one column. */
	public int column(boolean low, long worldSeed, double a, double b, long gameTime, float amount) {
		return amount < 0.002F ? 0 : mask(low, shape(low, worldSeed, a, b, gameTime), amount);
	}

	public static double unit(long x, long z, long salt) {
		return (WeatherNoise.mix(WeatherNoise.mix(x * 0x9E3779B97F4A7C15L + z) + salt) >>> 11) * 0x1.0p-53;
	}

	/**
	 * Blocks inside its heap: how much nearer the nearest heap is than the next, roughened and gathered. Leaves the nearest
	 * heap's height in {@link #firstTop}.
	 */
	private double inside(boolean low, long seed, double a, double b, double time) {
		int pitch = low ? LOW_PITCH : MID_PITCH, c = low ? 0 : NOISES;
		double u = (a + 20 * (cursors[c].value(seed + 1, a / 40, b / 40) - 0.5)
				+ 180 * (cursors[c + 4].value(seed + 5, a / 400, b / 400) - 0.5)) / pitch;
		double v = (b + 20 * (cursors[c + 1].value(seed + 2, a / 40, b / 40) - 0.5)
				+ 180 * (cursors[c + 5].value(seed + 6, a / 400, b / 400) - 0.5)) / pitch;
		nearest(low, seed, u, v, time);
		return (second - first) * pitch + 16 * (cursors[c + 2].value(seed + 3, a / 30, b / 30) - 0.5)
				+ 40 * (cursors[c + 6].value(seed + 7, a / 330, b / 330) - 0.5);
	}

	/** The two nearest heaps of the nine sites round (u, v), in pitches: the distance to the site less its size. */
	private void nearest(boolean low, long seed, double u, double v, double time) {
		gather(low, seed, (long) Math.floor(u) - 1, (long) Math.floor(v) - 1, time);
		double near = Double.MAX_VALUE, next = Double.MAX_VALUE;
		for (int k = 0; k < 9; k++) {
			double east = x[k] - u, south = z[k] - v;
			double squared = east * east + south * south, reach = next + size[k];
			// Too far to be one of the two: no root needed.
			if (reach <= 0 || squared >= reach * reach) continue;
			double away = Math.sqrt(squared) - size[k];
			if (away < near) {
				next = near;
				near = away;
				firstTop = top[k];
			} else {
				next = away;
			}
		}
		first = near;
		second = next;
	}

	private void gather(boolean low, long seed, long fromI, long fromJ, double time) {
		if (fromI == west && fromJ == north && seed == roundSeed && time == roundTime) return;
		west = fromI;
		north = fromJ;
		roundSeed = seed;
		roundTime = time;
		for (int k = 0; k < 9; k++) {
			int slot = site(low, fromI + k / 3, fromJ + k % 3, seed, time);
			x[k] = siteX[slot];
			z[k] = siteZ[slot];
			size[k] = siteSize[slot];
			top[k] = siteTop[slot];
		}
	}

	/** The slot holding where the site of a grid cell stands now. */
	private int site(boolean low, long i, long j, long seed, double time) {
		int slot = (int) ((i & 31) << 3 | j & 7) | (low ? 0 : 256);
		if (keyI[slot] != i || keyJ[slot] != j || keySeed[slot] != seed || keyTime[slot] != time) {
			keyI[slot] = i;
			keyJ[slot] = j;
			keySeed[slot] = seed;
			keyTime[slot] = time;
			double size = unit(i, j, seed - 2);
			siteSize[slot] = 0.6 * size * size;
			siteTop[slot] = (int) (3 * unit(i, j, seed + 2));
			double t = time / AGE + unit(i, j, seed - 1);
			long slice = (long) Math.floor(t);
			double blend = Curves.smooth(0, 1, t - slice);
			siteX[slot] = i + 0.5 + 0.6 * (wandering(i, j, seed + slice * 8, blend) - 0.5);
			siteZ[slot] = j + 0.5 + 0.6 * (wandering(i, j, seed + slice * 8 + 1, blend) - 0.5);
		}
		return slot;
	}

	/** One coordinate of a site's jitter, on its way from one slice of time to the next. */
	private static double wandering(long i, long j, long salt, double blend) {
		double from = unit(i, j, salt);
		return from + (unit(i, j, salt + 8) - from) * blend;
	}

	/** {@link #inside} of the places of 64 by 64 sites at time 0, sorted. */
	private float[] depths(boolean low) {
		int pitch = low ? LOW_PITCH : MID_PITCH;
		float[] depths = new float[65536];
		for (int k = 0; k < depths.length; k++) {
			depths[k] = (float) inside(low, 17, (k & 255) * pitch / 4.0, (k >>> 8) * pitch / 4.0, 0);
		}
		Arrays.sort(depths);
		return depths;
	}
}
