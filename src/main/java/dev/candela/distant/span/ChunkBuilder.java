package dev.candela.distant.span;

import java.util.Arrays;

/** Collects the columns of a chunk, in order, into a {@link ChunkData}. */
public final class ChunkBuilder {
	private final char[] start;
	private final byte[] plants;
	private long[] spans = new long[512];
	private int size;
	private final int[] palette = new int[256];
	private int colors = 1;
	private int column;

	public ChunkBuilder(int columns) {
		this.start = new char[columns + 1];
		this.plants = new byte[columns];
	}

	/** The palette index of a side colour: near colours share one. */
	public int side(int color) {
		int wanted = color & 0xF0F0F0;
		int best = 1;
		int off = Integer.MAX_VALUE;
		for (int i = 1; i < this.colors; i++) {
			int distance = distance(this.palette[i] & 0xF0F0F0, wanted);
			if (distance == 0) {
				return i;
			}
			if (distance < off) {
				off = distance;
				best = i;
			}
		}
		if (this.colors < this.palette.length) {
			this.palette[this.colors] = color & 0xFFFFFF;
			return this.colors++;
		}
		return best;
	}

	private static int distance(int a, int b) {
		return Math.abs((a >> 16) - (b >> 16)) + Math.abs((a >> 8 & 255) - (b >> 8 & 255)) + Math.abs((a & 255) - (b & 255));
	}

	/** Adds the next column; spans are lowest first. */
	public void add(long[] column, int count, byte plant) {
		if (this.size + count > this.spans.length) {
			this.spans = Arrays.copyOf(this.spans, Math.max(this.spans.length * 2, this.size + count));
		}
		System.arraycopy(column, 0, this.spans, this.size, count);
		this.size += count;
		this.plants[this.column] = plant;
		this.start[++this.column] = (char) this.size;
	}

	public ChunkData build(boolean legacy) {
		return new ChunkData(this.start, Arrays.copyOf(this.spans, this.size), Arrays.copyOf(this.palette, this.colors),
			this.plants, legacy);
	}
}
