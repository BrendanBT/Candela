package dev.candela.distant.mesh;

import dev.candela.distant.span.ChunkData;
import dev.candela.distant.span.Span;
import java.util.BitSet;

/**
 * The spans of a tile's columns with sealed air filled in, so that caves are not meshed. A gap is seen if sky light
 * reaches it or a neighbouring column ends below its ceiling. From there the view carries into overlapping gaps beside:
 * without limit where the air is high, as under a floating island, and only a few cells into low passages.
 */
final class OpenColumns {
	private static final int STRIDE = Grid.STRIDE;
	private static final int CELLS = STRIDE * STRIDE;
	private static final int HIGH = 8;
	private static final int REACH = 2;
	private static final int SEA = 63;

	private final ChunkData[] data;
	private final char[] column;
	/** Index of each column's first span. */
	private final int[] first = new int[CELLS + 1];
	private final long[] spans;
	private final char[] count = new char[CELLS];

	private OpenColumns(ChunkData[] data, char[] column) {
		this.data = data;
		this.column = column;
		for (int i = 0; i < CELLS; i++) {
			this.first[i + 1] = this.first[i] + this.raw(i);
		}
		this.spans = new long[this.first[CELLS]];
	}

	static OpenColumns of(ChunkData[] data, char[] column) {
		OpenColumns columns = new OpenColumns(data, column);
		columns.copy(columns.flood());
		return columns;
	}

	int count(int i) {
		return this.count[i];
	}

	long span(int i, int n) {
		return this.spans[this.first[i] + n];
	}

	private int raw(int i) {
		return this.data[i] == null ? 0 : this.data[i].count(this.column[i]);
	}

	private long source(int i, int n) {
		return this.data[i].span(this.column[i], n);
	}

	/** Bit first[i] + n: the air above span n of column i is seen. */
	private BitSet flood() {
		int total = this.first[CELLS];
		BitSet open = new BitSet(total);
		int[] queue = new int[total];
		int[] owner = new int[total];
		byte[] left = new byte[total];
		int size = 0;
		for (int i = 0; i < CELLS; i++) {
			for (int n = 0; n + 1 < this.raw(i); n++) {
				int g = this.first[i] + n;
				owner[g] = i;
				if (this.seen(i, n)) {
					open.set(g);
					left[g] = REACH;
					queue[size++] = g;
				}
			}
		}
		for (int head = 0; head < size; head++) {
			int from = queue[head];
			int i = owner[from];
			int low = Span.top(this.source(i, from - this.first[i]));
			int high = Span.bottom(this.source(i, from - this.first[i] + 1));
			for (int side = 0; side < 4; side++) {
				int other = beside(i, side);
				for (int n = 0; other >= 0 && n + 1 < this.raw(other); n++) {
					int g = this.first[other] + n;
					int bottom = Span.top(this.source(other, n));
					int top = Span.bottom(this.source(other, n + 1));
					boolean tall = top - bottom > HIGH;
					if (!open.get(g) && bottom < high && top > low && (tall || left[from] > 0)) {
						open.set(g);
						left[g] = (byte) (tall ? REACH : left[from] - 1);
						queue[size++] = g;
					}
				}
			}
		}
		return open;
	}

	private boolean seen(int i, int n) {
		long below = this.source(i, n);
		int high = Span.bottom(this.source(i, n + 1));
		if (Span.sky(below) > 0) {
			return true;
		}
		for (int side = 0; side < 4; side++) {
			int other = beside(i, side);
			if (other < 0) {
				// The tile's surroundings end here. High air above the sea may well lie under an island.
				if (high > SEA && high - Span.top(below) > HIGH) {
					return true;
				}
			} else if (this.data[other] != null && (this.raw(other) == 0 || Span.top(this.source(other, this.raw(other) - 1)) < high)) {
				return true;
			}
		}
		return false;
	}

	private void copy(BitSet open) {
		for (int i = 0; i < CELLS; i++) {
			int at = this.first[i];
			int kept = 0;
			for (int n = 0; n < this.raw(i); n++) {
				long span = this.source(i, n);
				if (n > 0 && !open.get(this.first[i] + n - 1)) {
					span = Span.withBottom(span, Span.bottom(this.spans[at + --kept]));
				}
				this.spans[at + kept++] = span;
			}
			this.count[i] = (char) kept;
		}
	}

	private static int beside(int i, int side) {
		int x = i % STRIDE + (side == 0 ? -1 : side == 1 ? 1 : 0);
		int z = i / STRIDE + (side == 2 ? -1 : side == 3 ? 1 : 0);
		return x < 0 || x >= STRIDE || z < 0 || z >= STRIDE ? -1 : z * STRIDE + x;
	}
}
