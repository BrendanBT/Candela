package dev.candela.distant.mesh;

import dev.candela.distant.span.Material;
import dev.candela.distant.span.Span;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;

/**
 * Side walls: what of each span the column next door does not cover. Equal pieces of neighbouring cells along a line
 * become one quad.
 */
final class WallClipper {
	private static final int CELLS = SpanMesher.CELLS;
	private final Grid grid;
	private final QuadBuffer out;
	private final int step;
	/** Pieces still growing, by top, bottom and colour, with the cell where each began. */
	private final Long2ObjectLinkedOpenHashMap<Run> open = new Long2ObjectLinkedOpenHashMap<>();

	/** A wall being grown along its line. */
	private static final class Run {
		private final int start;
		private int bottom;
		private int limit;

		private Run(int start, int bottom, int limit) {
			this.start = start;
			this.bottom = bottom;
			this.limit = limit;
		}
	}
	private final LongArrayList pieces = new LongArrayList();
	private final IntArrayList bottoms = new IntArrayList();
	private final IntArrayList limits = new IntArrayList();

	WallClipper(Grid grid, QuadBuffer out, int step) {
		this.grid = grid;
		this.out = out;
		this.step = step;
	}

	void emit() {
		this.walls(QuadBuffer.NORTH, 0, -1);
		this.walls(QuadBuffer.SOUTH, 0, 1);
		this.walls(QuadBuffer.WEST, -1, 0);
		this.walls(QuadBuffer.EAST, 1, 0);
	}

	private void walls(int direction, int dx, int dz) {
		// Walls facing north or south run along x, the others along z.
		boolean alongX = dz != 0;
		int beside = dz * Grid.STRIDE + dx;
		for (int line = 0; line < CELLS; line++) {
			int plane = (line + (dx + dz > 0 ? 1 : 0)) * this.step;
			for (int at = 0; at <= CELLS; at++) {
				this.pieces.clear();
				this.bottoms.clear();
				this.limits.clear();
				if (at < CELLS) {
					this.cell(alongX ? Grid.index(at, line) : Grid.index(line, at), beside);
				}
				this.advance(direction, plane, at);
			}
		}
	}

	/**
	 * Ends the runs that this cell does not continue and starts those it begins. Walls with the same top and colour
	 * join even when their lower edges differ: the longer wall ends behind the solid neighbour, where nobody sees it.
	 */
	private void advance(int direction, int plane, int at) {
		for (var runs = this.open.long2ObjectEntrySet().fastIterator(); runs.hasNext(); ) {
			var run = runs.next();
			long key = run.getLongKey();
			Run wall = run.getValue();
			int i = this.pieces.indexOf(key);
			if (i >= 0 && at - wall.start < SpanMesher.longest(this.step)) {
				int bottom = Math.min(wall.bottom, this.bottoms.getInt(i));
				int limit = Math.max(wall.limit, this.limits.getInt(i));
				if (bottom >= limit) {
					wall.bottom = bottom;
					wall.limit = limit;
					continue;
				}
			}
			this.out.wall(direction, (int) (key & 0xFFFFFF), wall.start * this.step, at * this.step, plane,
				(short) (key >> 24), wall.bottom);
			runs.remove();
		}
		for (int i = 0; i < this.pieces.size(); i++) {
			if (!this.open.containsKey(this.pieces.getLong(i))) {
				this.open.put(this.pieces.getLong(i), new Run(at, this.bottoms.getInt(i), this.limits.getInt(i)));
			}
		}
	}

	private void cell(int i, int beside) {
		int n = i + beside;
		// Nothing is known next door.
		if (!this.grid.known(n)) {
			return;
		}
		int others = this.grid.count(n);
		for (int s = 0; s < this.grid.count(i); s++) {
			long span = this.grid.span(i, s);
			if (Span.coverage(span) != Span.FULL) {
				continue;
			}
			int low = Span.bottom(span) * 8;
			int top = top(span);
			// How far down a wall may reach from here: through the solid neighbour under it.
			int limit = low;
			for (int o = 0; o < others && low < top; o++) {
				long other = this.grid.span(n, o);
				int from = Span.bottom(other) * 8;
				int to = top(other);
				if (Span.coverage(other) != Span.FULL || from >= top) {
					continue;
				}
				if (to <= low) {
					limit = to == low ? from : limit;
					continue;
				}
				if (from > low) {
					this.paint(i, span, from, low, limit);
				}
				low = to;
				limit = from;
			}
			if (low < top) {
				this.paint(i, span, top, low, limit);
			}
		}
	}

	/** Water ends just below the top of its block. */
	static int top(long span) {
		return Span.top(span) * 8 - (Span.material(span) == Material.WATER ? 1 : 0);
	}

	private void piece(int top, int bottom, int limit, int color) {
		if (top > bottom) {
			this.pieces.add((long) (top & 0xFFFF) << 24 | Paint.snap(color, this.step, Paint.SIDE_MASK));
			this.bottoms.add(bottom);
			this.limits.add(limit);
		}
	}

	private void paint(int i, long span, int top, int bottom, int limit) {
		Material material = Span.material(span);
		int color = Span.color(span);
		int surface = top(span);
		if (material == Material.LOG) {
			this.piece(top, bottom, limit, Paint.BARK);
		} else if (material == Material.LEAVES) {
			this.piece(top, bottom, limit, color);
		} else if (material == Material.WATER) {
			this.piece(top, bottom, limit, Paint.deep(color));
		} else if (material == Material.GRASS && this.step < 4) {
			int rim = Math.max(bottom, surface - 3 * 8);
			int height = this.step == 1 ? Math.min(top, surface) - rim : 3 * 8;
			this.piece(top, rim, rim == bottom ? limit : rim, Paint.rim(color, height));
			// Darkened into the corner like the rim above it.
			this.piece(Math.min(top, rim), bottom, limit, Paint.mix(0, this.side(i, span), 0.9F));
		} else if (material == Material.GRASS) {
			// One face is enough where the rim would be thinner than a cell.
			this.piece(top, bottom, limit, Paint.rim(color, 3 * 8));
		} else {
			// Short steps look like the surface; anything taller shows what is under it.
			this.piece(top, bottom, limit, top - bottom > 2 * 8 ? this.side(i, span) : color);
		}
	}

	/** Averaged with the columns around: one block's colour down a whole wall reads as a stripe. */
	private int side(int i, long span) {
		int middle = (Span.bottom(span) + Span.top(span)) >> 1;
		int red = 0;
		int green = 0;
		int blue = 0;
		int count = 0;
		int x = i % Grid.STRIDE;
		int z = i / Grid.STRIDE;
		for (int cz = Math.max(z - 1, 0); cz <= Math.min(z + 1, Grid.STRIDE - 1); cz++) {
			for (int cx = Math.max(x - 1, 0); cx <= Math.min(x + 1, Grid.STRIDE - 1); cx++) {
				int n = cz * Grid.STRIDE + cx;
				for (int s = 0; s < this.grid.count(n); s++) {
					long other = this.grid.span(n, s);
					if (Span.material(other) != Span.material(span) || Span.bottom(other) > middle || Span.top(other) <= middle) {
						continue;
					}
					int side = this.grid.sideColor(n, other);
					red += side >> 16 & 255;
					green += side >> 8 & 255;
					blue += side & 255;
					count++;
				}
			}
		}
		if (count == 0) {
			return Span.color(span) & Paint.SIDE_MASK;
		}
		return (red / count << 16 | green / count << 8 | blue / count) & Paint.SIDE_MASK;
	}
}
