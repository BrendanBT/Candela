package dev.candela.distant.span;

/**
 * The columns of one chunk at one cell size, row by row. Never changed once built, so any thread may read it.
 * Column i has the spans from start[i] to start[i + 1], lowest first. The palette holds side colours; index 0 is unused.
 *
 * @param plants per column: {@link #SHORT_PLANT} or {@link #TALL_PLANT}
 * @param legacy made from a file of an older format, so anything seen since replaces it
 */
public record ChunkData(char[] start, long[] spans, int[] palette, byte[] plants, boolean legacy) {
	public static final byte SHORT_PLANT = 1;
	public static final byte TALL_PLANT = 2;

	public int columns() {
		return this.plants.length;
	}

	public int count(int column) {
		return this.start[column + 1] - this.start[column];
	}

	public long span(int column, int index) {
		return this.spans[this.start[column] + index];
	}

	public int sideColor(long span) {
		return this.palette[Span.side(span)];
	}

	public long bytes() {
		return this.start.length * 2L + this.spans.length * 8L + this.palette.length * 4L + this.plants.length;
	}
}
