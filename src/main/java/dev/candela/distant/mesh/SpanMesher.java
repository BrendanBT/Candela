package dev.candela.distant.mesh;

import dev.candela.Settings;
import dev.candela.distant.FarStore;
import dev.candela.distant.span.Material;
import dev.candela.distant.span.Span;
import java.nio.ByteBuffer;
import org.jspecify.annotations.Nullable;

/**
 * Turns a square of land into quads: a top and an underside for every span that shows one, and the walls its
 * neighbours leave open. Every square has the same number of cells, so coarser ones simply cover more land. Runs on
 * worker threads.
 */
public final class SpanMesher {
	public static final int CELLS = 64;

	/** Cells one quad may span. The curved horizon bends only corners, so no quad is longer than 128 blocks. */
	static int longest(int step) {
		return Math.min(CELLS, 128 / step);
	}
	public static final int VERTEX_BYTES = 12;
	public static final int QUAD_BYTES = 4 * VERTEX_BYTES;
	/** The bottom of the world, which nobody sees from below. */
	private static final int BOTTOM = -64;

	/** Owns native memory: free the buffers with memFree. Heights are in eighths of a block. */
	public record Mesh(@Nullable ByteBuffer vertices, @Nullable ByteBuffer grassVertices, int minHeight, int maxHeight) {
	}

	private SpanMesher() {
	}

	/** @param level cells are 1 &lt;&lt; level blocks wide */
	public static Mesh mesh(FarStore store, int level, int tileX, int tileZ) {
		Grid grid = new Grid(store, level, tileX, tileZ);
		int step = 1 << level;
		QuadBuffer out = new QuadBuffer();
		Tufts tufts = new Tufts(grid, level, tileX, tileZ);
		boolean done = false;
		try {
			GreedyQuads flats = new GreedyQuads();
			for (int z = 0; z < CELLS; z++) {
				for (int x = 0; x < CELLS; x++) {
					column(grid, flats, out, step, x, z);
				}
			}
			flats.emit(out, step);
			new WallClipper(grid, out, step).emit();
			ByteBuffer grass = level == 0 || level == 1 && !Settings.fineDistant() ? tufts.build() : null;
			int low = Math.min(out.lowest, tufts.lowest);
			int high = Math.max(out.highest, tufts.highest);
			ByteBuffer vertices = out.finish();
			done = true;
			boolean empty = vertices == null && grass == null;
			return new Mesh(vertices, grass, empty ? 0 : low, empty ? 0 : high);
		} finally {
			if (!done) {
				out.free();
				tufts.free();
			}
		}
	}

	private static void column(Grid grid, GreedyQuads flats, QuadBuffer out, int step, int x, int z) {
		int i = Grid.index(x, z);
		int count = grid.count(i);
		for (int n = 0; n < count; n++) {
			long span = grid.span(i, n);
			boolean water = Span.material(span) == Material.WATER;
			int color = Paint.snap(Span.color(span), step, Paint.TOP_MASK);
			boolean above = n + 1 < count && covers(grid.span(i, n + 1), span, Span.bottom(grid.span(i, n + 1)), Span.top(span));
			boolean below = n > 0 ? covers(grid.span(i, n - 1), span, Span.top(grid.span(i, n - 1)), Span.bottom(span))
				: Span.bottom(span) <= BOTTOM;
			int under = Span.material(span) == Material.LEAVES ? color : Paint.snap(grid.sideColor(i, span), step, Paint.TOP_MASK);
			below |= step > 1 && n > 0 && slit(span, Span.bottom(span) - Span.top(grid.span(i, n - 1)), step);
			if (Span.coverage(span) != Span.FULL) {
				trunk(out, span, step, x * step, z * step, above, below);
				continue;
			}
			if (!above) {
				flats.add(QuadBuffer.UP, WallClipper.top(span), x, z, water ? Paint.deep(color) : color, water ? 0 : 255);
			}
			if (!below) {
				flats.add(QuadBuffer.DOWN, Span.bottom(span) * 8, x, z, under, 255);
			}
		}
	}

	/** Whether the neighbour in the column hides the face where the two meet. */
	private static boolean covers(long other, long span, int edge, int own) {
		return edge == own && (Span.coverage(other) == Span.FULL || Span.coverage(span) != Span.FULL);
	}

	/** From far away: the underside of a crown close over the ground, or of anything over a gap thinner than a cell. */
	private static boolean slit(long span, int gap, int step) {
		return gap < step || step >= 4 && Span.material(span) == Material.LEAVES && gap <= 8;
	}

	/** A span that fills a quarter of its cell, as a narrow box. */
	private static void trunk(QuadBuffer out, long span, int step, int x, int z, boolean above, boolean below) {
		int width = Math.max(step / 2, 1);
		int top = WallClipper.top(span);
		int bottom = Span.bottom(span) * 8;
		int color = Span.material(span) == Material.LOG ? Paint.BARK : Span.color(span) & Paint.TOP_MASK;
		if (!above) {
			out.flat(QuadBuffer.UP, color, 255, top, x, z, x + width, z + width);
		}
		if (!below) {
			out.flat(QuadBuffer.DOWN, color, 255, bottom, x, z, x + width, z + width);
		}
		out.wall(QuadBuffer.NORTH, color, x, x + width, z, top, bottom);
		out.wall(QuadBuffer.SOUTH, color, x, x + width, z + width, top, bottom);
		out.wall(QuadBuffer.WEST, color, z, z + width, x, top, bottom);
		out.wall(QuadBuffer.EAST, color, z, z + width, x + width, top, bottom);
	}
}
