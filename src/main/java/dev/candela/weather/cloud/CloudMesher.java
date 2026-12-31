package dev.candela.weather.cloud;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * Turns a grid of columns into quads of position (3 floats) and 4 data bytes, relative to the origin cell's corner; y is
 * blocks above the deck. The bytes are what the shader lights by: face (low 3 bits), opacity (3) and cover above (2);
 * height within the cloud (0 base, 255 top); thickness of the column (high 4 bits, {@link #THICKEST} blocks is 15) with
 * density (low 4); and how steeply cloud rises towards east (high 4) and west (low 4), 15 being straight up. The sun only
 * travels east to west, so the shader can shade a cloud by itself at any time of day without a new mesh. Only surfaces
 * between cloud and air are made. Columns are written ring by ring outwards, so a depth tested translucent draw blends
 * only the nearest surface. Pure: any thread.
 */
public final class CloudMesher {
	public static final int VERTEX_BYTES = 16;
	public static final int THICKEST = 80;
	private static final int BOTTOM = 0, TOP = 1, FIRST_SIDE = 2, FLAT = 6;

	public record Mesh(ByteBuffer vertices, int quads) {
		/** Gives the buffer back for a later mesh. Call once, when nothing reads it any more. */
		void recycle() {
			give(vertices);
		}
	}

	/** Spare buffers: meshes upload while others are built. Shared by the worker and the render thread. */
	private static final List<ByteBuffer> SPARE = new ArrayList<>();

	static ByteBuffer take() {
		synchronized (SPARE) {
			if (!SPARE.isEmpty()) return SPARE.removeLast();
		}
		return ByteBuffer.allocateDirect(1 << 16).order(ByteOrder.nativeOrder());
	}

	private static void give(ByteBuffer buffer) {
		buffer.clear().order(ByteOrder.nativeOrder());
		synchronized (SPARE) {
			SPARE.add(buffer);
			// Largest last.
			SPARE.sort(Comparator.comparingInt(ByteBuffer::capacity));
			while (SPARE.size() > 8) SPARE.removeFirst();
		}
	}

	private static final class Out {
		/** Direct: the upload copies from its address, which a heap buffer does not have. */
		ByteBuffer bytes = take();
		int quads;
		private final int samples;
		private int first, shape, dx, dz, under;
		private float base, thick, x0;
		private CloudPattern.Grid grid;
		/** The column's rises already worked out, by edge and step, plus one; most corners are shared. */
		private final int[] rises = new int[2 * 66];

		Out(int samples) {
			this.samples = samples;
		}

		/** The column whose quads come next. */
		void column(CloudPattern.Grid grid, int dx, int dz, int at) {
			Arrays.fill(rises, 0);
			this.grid = grid;
			this.dx = dx;
			this.dz = dz;
			this.x0 = (float) dx * grid.cell();
			this.base = grid.base()[at];
			this.thick = Math.max(grid.top()[at] - base, 0.001F);
			this.shape = Math.round(Math.clamp((grid.top()[at] - base) / THICKEST, 0, 1) * 15) << 4 | grid.density()[at] & 15;
			int style = grid.style()[at];
			this.first = (style & 7) << 3 | (style >> 4 & 3) << 6;
		}

		void quad(int face, float x0, float y0, float z0, float x1, float y1, float z1, float x2, float y2, float z2, float x3, float y3,
				float z3) {
			if (bytes.remaining() < VERTEX_BYTES * 4) {
				bytes = ByteBuffer.allocateDirect(bytes.capacity() * 2).order(ByteOrder.nativeOrder()).put(bytes.flip());
			}
			// An underside takes the rises at its middle. Taken at its corners they shade every block of a closed deck
			// from one edge to the other, which under a low sun reads as ruled lines.
			under = face == BOTTOM ? (rise((x0 + x2) / 2, y0, 1) << 4 | rise((x0 + x2) / 2, y0, -1)) : -1;
			vertex(face, x0, y0, z0);
			vertex(face, x1, y1, z1);
			vertex(face, x2, y2, z2);
			vertex(face, x3, y3, z3);
			quads++;
		}

		private void vertex(int face, float x, float y, float z) {
			bytes.putFloat(x).putFloat(y).putFloat(z)
				.put((byte) (face | first))
				.put((byte) Math.round(Math.clamp((y - base) / thick, 0, 1) * 255))
				.put((byte) shape)
				.put((byte) (under >= 0 ? under : rises(x, y)));
		}

		private int rises(float x, float y) {
			int at = (x > x0 ? 66 : 0) + Math.round(y / CloudPattern.STEP) + CloudPattern.FLOOR;
			if (rises[at] == 0) rises[at] = (rise(x, y, 1) << 4 | rise(x, y, -1)) + 1;
			return rises[at] - 1;
		}

		/** The steepest angle from a point up to the columns towards one side, 0..15. */
		private int rise(float x, float y, int way) {
			float cell = grid.cell(), steepest = 0;
			for (int k = 1; k <= samples; k++) {
				int at = grid.index(dx + way * k, dz);
				// A sheet casts no shadow along itself.
				if (!grid.filled(at) || (grid.style()[at] & 8) != 0 || grid.top()[at] <= y) continue;
				float away = way > 0 ? x0 + k * cell - x : x - (x0 - (k - 1) * cell);
				steepest = Math.max(steepest, (grid.top()[at] - y) / Math.max(away, cell * 0.5F));
			}
			return steepest == 0 ? 0 : (int) Math.round(Math.atan(steepest) / (Math.PI / 2) * 15);
		}
	}

	private CloudMesher() {
	}

	/** The grids in the order given, nearest first. Positions are relative to each grid's own origin, which must coincide. */
	public static Mesh mesh(CloudPattern.Grid... grids) {
		return mesh(CloudQuality.HIGH.shade(), grids);
	}

	/** @param samples columns looked through towards the sun */
	static Mesh mesh(int samples, CloudPattern.Grid... grids) {
		Out out = new Out(samples);
		for (CloudPattern.Grid grid : grids) rings(out, grid);
		return new Mesh(out.bytes.flip().order(ByteOrder.nativeOrder()), out.quads);
	}

	private static void rings(Out out, CloudPattern.Grid grid) {
		for (int ring = 0; ring <= grid.radius(); ring++) {
			for (int i = -ring; i <= ring; i++) {
				column(out, grid, i, -ring);
				if (ring > 0) column(out, grid, i, ring);
			}
			for (int j = -ring + 1; j < ring; j++) {
				column(out, grid, -ring, j);
				column(out, grid, ring, j);
			}
		}
	}

	private static void column(Out out, CloudPattern.Grid grid, int dx, int dz) {
		int at = grid.index(dx, dz);
		if (!grid.filled(at)) return;
		float x0 = (float) dx * grid.cell(), x1 = x0 + grid.cell();
		float z0 = (float) dz * grid.cell(), z1 = z0 + grid.cell();
		out.column(grid, dx, dz, at);
		if (grid.flat() || (grid.style()[at] & 8) != 0) {
			float b = grid.base()[at];
			out.quad(FLAT, x1, b, z0, x1, b, z1, x0, b, z1, x0, b, z0);
			return;
		}
		long mask = grid.mask()[at];
		for (long bits = mask & ~(mask << 1); bits != 0; bits &= bits - 1) {
			float y = height(Long.numberOfTrailingZeros(bits));
			out.quad(BOTTOM, x1, y, z0, x1, y, z1, x0, y, z1, x0, y, z0);
		}
		for (long bits = mask & ~(mask >>> 1); bits != 0; bits &= bits - 1) {
			float y = height(Long.numberOfTrailingZeros(bits) + 1);
			out.quad(TOP, x0, y, z0, x0, y, z1, x1, y, z1, x1, y, z0);
		}
		for (int side = 0; side < 4; side++) {
			int next = grid.index(dx + (side == 2 ? -1 : side == 3 ? 1 : 0), dz + (side == 0 ? -1 : side == 1 ? 1 : 0));
			// The parts of this side the neighbour does not cover, one quad per unbroken run.
			long bits = mask;
			if (grid.filled(next) && (grid.style()[next] & 8) == 0) bits &= ~grid.mask()[next];
			while (bits != 0) {
				int start = Long.numberOfTrailingZeros(bits);
				int length = Long.numberOfTrailingZeros(~(bits >>> start));
				face(out, side, x0, x1, z0, z1, height(start), height(start + length));
				bits = start + length >= 64 ? 0 : bits & -1L << start + length;
			}
		}
	}

	private static float height(int bit) {
		return (bit - CloudPattern.FLOOR) * CloudPattern.STEP;
	}

	/** Sides 0..3 are north, south, west, east, wound to face outwards. */
	private static void face(Out out, int side, float x0, float x1, float z0, float z1, float b, float t) {
		int face = FIRST_SIDE + side;
		switch (side) {
			case 0 -> out.quad(face, x0, b, z0, x0, t, z0, x1, t, z0, x1, b, z0);
			case 1 -> out.quad(face, x1, b, z1, x1, t, z1, x0, t, z1, x0, b, z1);
			case 2 -> out.quad(face, x0, b, z1, x0, t, z1, x0, t, z0, x0, b, z0);
			default -> out.quad(face, x1, b, z0, x1, t, z0, x1, t, z1, x1, b, z1);
		}
	}
}
