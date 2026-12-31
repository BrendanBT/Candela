package dev.candela.distant.span;

import java.util.Arrays;

/**
 * Four columns into one cell of twice the width, by area. A height is solid where two of the four are. Leaves from
 * cells of 4 blocks on keep their share of the ground instead: a cell is filled as often as it is covered, in a fixed
 * pattern, so woods neither thicken nor vanish. A lone trunk stays up to cells of 4, at a quarter of the cell. Air that
 * is too thin, or thin and dim, to be seen from far away is filled.
 */
public final class SpanMerge {
	private final SpanColumn[] parts = new SpanColumn[4];
	private final ChunkData[] data = new ChunkData[4];
	private final SpanColumn out = new SpanColumn();
	private int[] edges = new int[64];
	private int thin;
	/** 0 to 3: how many parts of four leaves need in this cell. */
	private int share;


	public SpanMerge() {
		for (int i = 0; i < 4; i++) {
			this.parts[i] = new SpanColumn();
		}
	}

	/** Halves a chunk: 16x16 columns into 8x8, or 8x8 into 4x4. */
	public ChunkData halve(ChunkData fine, int cap) {
		int width = (int) Math.sqrt(fine.columns());
		// Air thinner than half the new cell is too small to see.
		this.thin = 16 / width;
		ChunkBuilder builder = new ChunkBuilder(width * width / 4);
		for (int z = 0; z < width; z += 2) {
			for (int x = 0; x < width; x += 2) {
				byte plant = 0;
				for (int i = 0; i < 4; i++) {
					int column = (z + (i >> 1)) * width + x + (i & 1);
					this.data[i] = fine;
					SpanColumn part = this.parts[i];
					part.count = 0;
					for (int n = 0; n < fine.count(column); n++) {
						part.add(fine.span(column, n));
					}
					plant |= fine.plants()[column];
				}
				// The ordered pattern 0, 2, 3, 1 over each 2x2 block of new cells.
				int right = x >> 1 & 1;
				int down = z >> 1 & 1;
				this.share = (right ^ down) * 2 + down;
				this.merge(builder, cap);
				builder.add(this.out.spans, this.out.count, plant);
			}
		}
		return builder.build(fine.legacy());
	}

	private void merge(ChunkBuilder builder, int cap) {
		int size = 0;
		for (SpanColumn part : this.parts) {
			for (int n = 0; n < part.count; n++) {
				if (size + 2 > this.edges.length) {
					this.edges = Arrays.copyOf(this.edges, size * 2);
				}
				this.edges[size++] = Span.bottom(part.spans[n]);
				this.edges[size++] = Span.top(part.spans[n]);
			}
		}
		Arrays.sort(this.edges, 0, size);
		this.out.count = 0;
		int[] at = new int[4];
		for (int e = 0; e + 1 < size; e++) {
			int low = this.edges[e];
			int high = this.edges[e + 1];
			if (low == high) {
				continue;
			}
			this.slice(builder, at, low, high);
		}
		this.out.cap(cap);
	}

	private void slice(ChunkBuilder builder, int[] at, int low, int high) {
		int solid = 0;
		int logs = 0;
		int highest = Integer.MIN_VALUE;
		long lead = 0L;
		int red = 0;
		int green = 0;
		int blue = 0;
		int sideRed = 0;
		int sideGreen = 0;
		int sideBlue = 0;
		for (int i = 0; i < 4; i++) {
			SpanColumn part = this.parts[i];
			while (at[i] < part.count && Span.top(part.spans[at[i]]) <= low) {
				at[i]++;
			}
			if (at[i] >= part.count || Span.bottom(part.spans[at[i]]) >= high) {
				continue;
			}
			long span = part.spans[at[i]];
			solid++;
			logs += Span.material(span) == Material.LOG ? 1 : 0;
			if (Span.top(span) > highest) {
				highest = Span.top(span);
				lead = span;
			}
			int color = Span.color(span);
			int side = this.data[i].sideColor(span);
			red += color >> 16 & 255;
			green += color >> 8 & 255;
			blue += color & 255;
			sideRed += side >> 16 & 255;
			sideGreen += side >> 8 & 255;
			sideBlue += side & 255;
		}
		if (solid == 0) {
			return;
		}
		boolean trunk = solid == 1 && logs == 1 && this.thin <= 2;
		boolean leaves = Span.material(lead) == Material.LEAVES && this.thin >= 2;
		if (!trunk && (leaves ? solid <= this.share : solid < 2)) {
			return;
		}
		int color = red / solid << 16 | green / solid << 8 | blue / solid;
		int side = builder.side(sideRed / solid << 16 | sideGreen / solid << 8 | sideBlue / solid);
		long span = Span.of(low, high, color, side, Span.material(lead), Span.sky(lead), Span.block(lead),
			trunk ? Span.QUARTER : Span.FULL);
		if (this.out.count > 0) {
			long last = this.out.spans[this.out.count - 1];
			if (low > Span.top(last) && this.unseen(last, low - Span.top(last))) {
				span = Span.withBottom(span, Span.top(last));
				low = Span.top(last);
			}
			if (Span.top(last) == low && Span.material(last) == Span.material(span) && Span.coverage(last) == Span.coverage(span)) {
				this.out.spans[this.out.count - 1] = Span.withBottom(span, Span.bottom(last));
				return;
			}
		}
		this.out.add(span);
	}

	/** Whether the air above this span cannot be made out. */
	private boolean unseen(long below, int gap) {
		return gap < this.thin || Span.sky(below) < 8 && gap < this.thin * 2;
	}
}
