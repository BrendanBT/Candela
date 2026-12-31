package dev.candela.weather.span;

import dev.candela.weather.model.Kind;
import java.util.Arrays;

/**
 * One keyframe of the sky: a world aligned square of {@value #CELL} block cells, each with up to {@value #SPANS} spans
 * of cloud or fog from a base to a top, lowest first, and the rain under it. Written by one builder, then only read;
 * the builder may fill it again once no reader holds it.
 */
public final class SpanMap {
	public static final int CELL = 12;
	public static final int SPANS = 3;
	/** The game's cloud height. */
	private static final int CLASSIC = 192;
	/** The full window: 3 km. */
	public static final int SIDE = 256;
	/** Optical depth at which a span hides about two thirds of what is behind it. [A] */
	private static final double HIDING = 0.5;
	/** Per stored byte: optical depth, and the 0..1 density that goes with it. */
	private static final float[] TAU = new float[256], DENSITY = new float[256];

	static {
		for (int i = 0; i < 256; i++) {
			TAU[i] = i * i / 1600.0F;
			DENSITY[i] = (float) (1 - Math.exp(-TAU[i] / HIDING));
		}
	}

	private final int side;
	private final short[] bases;
	private final short[] tops;
	private final byte[] depths;
	private final byte[] kinds;
	private final byte[] counts;
	private final byte[] rain;
	/** Per cell: the share of the sky round it that the low and the middle heaps cover, in 255ths. */
	private final byte[] heapLow, heapMid;
	/** Per cell: the {@link Heaps#shape} of the low and the middle heaps, kept for the drawing. */
	private final short[] innerLow, innerMid;
	private final byte[] formLow, formMid;
	private int originX;
	private int originZ;
	private long time;

	public SpanMap(int side) {
		this.side = side;
		bases = new short[side * side * SPANS];
		tops = new short[side * side * SPANS];
		depths = new byte[side * side * SPANS];
		kinds = new byte[side * side * SPANS];
		counts = new byte[side * side];
		rain = new byte[side * side];
		heapLow = new byte[side * side];
		heapMid = new byte[side * side];
		innerLow = new short[side * side];
		innerMid = new short[side * side];
		formLow = new byte[side * side];
		formMid = new byte[side * side];
	}

	/** Empties the map and moves it; the origin is the lowest cell. */
	void reset(int originX, int originZ, long time) {
		this.originX = originX;
		this.originZ = originZ;
		this.time = time;
		Arrays.fill(counts, (byte) 0);
		Arrays.fill(rain, (byte) 0);
		Arrays.fill(heapLow, (byte) 0);
		Arrays.fill(heapMid, (byte) 0);
		Arrays.fill(innerLow, (short) Heaps.NONE_DEPTH);
		Arrays.fill(innerMid, (short) Heaps.NONE_DEPTH);
	}

	void heap(int cell, boolean low, double amount) {
		(low ? heapLow : heapMid)[cell] = (byte) Math.round(255 * Math.clamp(amount, 0, 1));
	}

	/** The share of the sky round a cell that the low, else the middle, heaps cover. */
	public float heap(int cell, boolean low) {
		return ((low ? heapLow : heapMid)[cell] & 255) / 255.0F;
	}

	void shape(int cell, boolean low, int shape) {
		(low ? innerLow : innerMid)[cell] = (short) (shape >> 3);
		(low ? formLow : formMid)[cell] = (byte) (shape & 7);
	}

	/** The shape stored for a cell's low, else middle, heaps, or {@link Heaps#NONE}. */
	public int shape(int cell, boolean low) {
		int inner = (low ? innerLow : innerMid)[cell];
		return inner == Heaps.NONE_DEPTH ? Heaps.NONE : inner << 3 | (low ? formLow : formMid)[cell];
	}

	public int side() {
		return side;
	}

	public int originX() {
		return originX;
	}

	public int originZ() {
		return originZ;
	}

	public long time() {
		return time;
	}

	/** The cell index of a block position, or -1 outside the window. */
	public int cell(double x, double z) {
		int column = (int) Math.floor(x / CELL) - originX;
		int row = (int) Math.floor(z / CELL) - originZ;
		return column < 0 || column >= side || row < 0 || row >= side ? -1 : row * side + column;
	}

	public int count(int cell) {
		return counts[cell];
	}

	public int base(int cell, int span) {
		return bases[cell * SPANS + span];
	}

	public int top(int cell, int span) {
		return tops[cell * SPANS + span];
	}

	/** 0..1 how much the span hides, from its optical depth. */
	public float density(int cell, int span) {
		return DENSITY[depths[cell * SPANS + span] & 255];
	}

	/** Optical depth of the span, straight down through it. */
	public float tau(int cell, int span) {
		return TAU[depths[cell * SPANS + span] & 255];
	}

	/** The optical depth that hides as much as a density. */
	static double tauOf(double density) {
		return -HIDING * Math.log(1 - Math.clamp(density, 0, 0.98));
	}

	public int kind(int cell, int span) {
		return kinds[cell * SPANS + span];
	}

	public float rain(int cell) {
		return (rain[cell] & 255) / 255.0F;
	}

	/** Cloud or fog density at a point; 0 in open air. */
	public float densityAt(double x, double y, double z) {
		int cell = cell(x, z);
		if (cell < 0) return 0;
		float most = 0;
		for (int span = 0; span < counts[cell]; span++) {
			if (y >= base(cell, span) && y < top(cell, span)) most = Math.max(most, density(cell, span));
		}
		return most;
	}

	void rain(int cell, double amount) {
		int value = (int) Math.round(Math.clamp(amount, 0, 1) * 255);
		if (value > (rain[cell] & 255)) rain[cell] = (byte) value;
	}

	/** Adds a span, joining it to any it overlaps. With no room left the two closest are joined. */
	void add(int cell, int base, int top, double tau, int kind) {
		if (kind == Kind.FOG) {
			put(cell, base, top, tau, kind);
			return;
		}
		int lifted = lift(base);
		put(cell, lifted, top + lifted - base, tau, kind);
	}

	/**
	 * Where a cloud base is drawn: air this damp condenses 40 blocks up, but clouds that low fill the sky. They keep their
	 * order and are pressed together below the game's own cloud height.
	 */
	static int lift(int base) {
		return base >= CLASSIC ? base : (int) Math.round(CLASSIC - (CLASSIC - base) * 0.25);
	}

	private void put(int cell, int base, int top, double tau, int kind) {
		int value = (int) Math.min(255, Math.round(40 * Math.sqrt(Math.max(0, tau))));
		if (value < 8 || top <= base) return;
		int first = cell * SPANS;
		int count = counts[cell];
		for (int i = count - 1; i >= 0; i--) {
			int at = first + i;
			if (base > tops[at] || top < bases[at]) continue;
			if (value <= (depths[at] & 255)) kind = kinds[at];
			base = Math.min(base, bases[at]);
			top = Math.max(top, tops[at]);
			value = Math.max(value, depths[at] & 255);
			remove(first, i, count--);
		}
		if (count == SPANS) {
			int at = first + closest(first, base, top);
			base = Math.min(base, bases[at]);
			top = Math.max(top, tops[at]);
			value = Math.max(value, depths[at] & 255);
			remove(first, at - first, count--);
			counts[cell] = (byte) count;
			put(cell, base, top, TAU[value], kind);
			return;
		}
		int i = count;
		for (; i > 0 && bases[first + i - 1] > base; i--) move(first + i - 1, first + i);
		bases[first + i] = (short) base;
		tops[first + i] = (short) top;
		depths[first + i] = (byte) value;
		kinds[first + i] = (byte) kind;
		counts[cell] = (byte) (count + 1);
	}

	private int closest(int first, int base, int top) {
		int best = 0, gap = Integer.MAX_VALUE;
		for (int i = 0; i < SPANS; i++) {
			int between = Math.max(bases[first + i] - top, base - tops[first + i]);
			if (between < gap) {
				gap = between;
				best = i;
			}
		}
		return best;
	}

	private void remove(int first, int index, int count) {
		for (int i = index + 1; i < count; i++) move(first + i, first + i - 1);
	}

	private void move(int from, int to) {
		bases[to] = bases[from];
		tops[to] = tops[from];
		depths[to] = depths[from];
		kinds[to] = kinds[from];
	}
}
