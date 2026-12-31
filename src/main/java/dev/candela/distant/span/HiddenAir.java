package dev.candela.distant.span;

import java.util.BitSet;

/**
 * Fills in caves nothing can look into, which then cost nothing. A gap stays open if light reaches it, if open air can
 * be reached from it sideways within the chunk, or if it is above the sea and reaches the edge of the chunk. Geometry
 * comes first because the middle of the underside of a wide floating island is pitch dark too.
 */
final class HiddenAir {
	private static final int SEA = 63;
	/** Lower dark gaps at a chunk's edge are crevices, not the space under an island. */
	private static final int TALL = 12;

	private HiddenAir() {
	}

	static void fill(SpanColumn[] columns, ChunkInput chunk) {
		int[] first = new int[257];
		for (int i = 0; i < 256; i++) {
			first[i + 1] = first[i] + Math.max(columns[i].count - 1, 0);
		}
		BitSet open = new BitSet(first[256]);
		int[] queue = new int[first[256]];
		int[] owner = new int[first[256]];
		int size = 0;
		for (int i = 0; i < 256; i++) {
			for (int g = first[i]; g < first[i + 1]; g++) {
				owner[g] = i;
				if (seen(columns, i, g - first[i], chunk)) {
					open.set(g);
					queue[size++] = g;
				}
			}
		}
		// Open air spreads to gaps beside that overlap.
		for (int head = 0; head < size; head++) {
			int column = owner[queue[head]];
			int n = queue[head] - first[column];
			int low = Span.top(columns[column].spans[n]);
			int high = Span.bottom(columns[column].spans[n + 1]);
			for (int side = 0; side < 4; side++) {
				int other = beside(column, side);
				if (other < 0) {
					continue;
				}
				for (int g = first[other]; g < first[other + 1]; g++) {
					int m = g - first[other];
					if (!open.get(g) && Span.top(columns[other].spans[m]) < high && Span.bottom(columns[other].spans[m + 1]) > low) {
						open.set(g);
						queue[size++] = g;
					}
				}
			}
		}
		for (int i = 0; i < 256; i++) {
			SpanColumn column = columns[i];
			for (int n = column.count - 2; n >= 0; n--) {
				if (!open.get(first[i] + n) && Span.top(column.spans[n]) < Span.bottom(column.spans[n + 1])) {
					column.spans[n] = Span.withBottom(column.spans[n + 1], Span.bottom(column.spans[n]));
					System.arraycopy(column.spans, n + 2, column.spans, n + 1, column.count - n - 2);
					column.count--;
				}
			}
		}
	}

	private static boolean seen(SpanColumn[] columns, int i, int n, ChunkInput chunk) {
		int low = Span.top(columns[i].spans[n]);
		int high = Span.bottom(columns[i].spans[n + 1]);
		if (low >= high) {
			return false;
		}
		// Light over the lower span, which is what fills the gap.
		if (Span.sky(columns[i].spans[n]) > 0 || Span.block(columns[i].spans[n]) > 0 || chunk.light(i & 15, high - 1, i >> 4) != 0) {
			return true;
		}
		for (int side = 0; side < 4; side++) {
			int other = beside(i, side);
			if (other < 0) {
				if (high > SEA && high - low > TALL) {
					return true;
				}
			} else if (columns[other].count == 0 || Span.top(columns[other].spans[columns[other].count - 1]) < high) {
				return true;
			}
		}
		return false;
	}

	private static int beside(int column, int side) {
		int x = (column & 15) + (side == 0 ? -1 : side == 1 ? 1 : 0);
		int z = (column >> 4) + (side == 2 ? -1 : side == 3 ? 1 : 0);
		return x < 0 || x > 15 || z < 0 || z > 15 ? -1 : z << 4 | x;
	}
}
