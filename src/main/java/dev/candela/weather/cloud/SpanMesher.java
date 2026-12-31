package dev.candela.weather.cloud;

import java.nio.ByteBuffer;

/**
 * Turns paired spans into quads that morph between two keyframes. A vertex is 16 bytes, three floats holding whole
 * numbers and four data bytes:
 * <ul>
 * <li>x: cell east of the mesh corner, plus 1024 times cell south;
 * <li>y: height at the earlier key plus 4096 times the later, each in half blocks above -256, relative to the group's deck;
 * <li>z: opacity at the earlier key plus 256 times the later;
 * <li>r: face (low 3 bits) and rain (5); g: optical depth times 16; b: cloud above in blocks; a: height in the cloud.
 * </ul>
 * Columns are written ring by ring outwards, so a depth tested translucent draw blends the nearest surface. Pure.
 */
final class SpanMesher {
	private static final int BOTTOM = 0, TOP = 1, FIRST_SIDE = 2;
	private static final int[][] NEXT = {{0, -1}, {0, 1}, {-1, 0}, {1, 0}};
	/** Corners of each side, as cell offsets x and z, then 1 for a top corner; wound to face outwards. */
	private static final int[][][] SIDES = {
		{{0, 0, 0}, {0, 0, 1}, {1, 0, 1}, {1, 0, 0}},
		{{1, 1, 0}, {1, 1, 1}, {0, 1, 1}, {0, 1, 0}},
		{{0, 1, 0}, {0, 1, 1}, {0, 0, 1}, {0, 0, 0}},
		{{1, 0, 0}, {1, 0, 1}, {1, 1, 1}, {1, 1, 0}}};

	private final SpanColumns columns;
	private final float deck;
	private ByteBuffer bytes = CloudMesher.take();
	private int quads;
	private int column, row, slot, data;
	private final float[] low = new float[2], high = new float[2];

	private SpanMesher(SpanColumns columns, float deck) {
		this.columns = columns;
		this.deck = deck;
	}

	/** @param deck world height the vertex heights are relative to; {@code eye} orders spans within a column */
	static CloudMesher.Mesh mesh(SpanColumns columns, float deck, double eye) {
		SpanMesher out = new SpanMesher(columns, deck);
		int middle = columns.side / 2;
		for (int ring = 0; ring < middle; ring++) {
			for (int i = -ring; i <= ring; i++) {
				out.column(middle + i, middle - ring, eye);
				if (ring > 0) out.column(middle + i, middle + ring, eye);
			}
			for (int j = -ring + 1; j < ring; j++) {
				out.column(middle - ring, middle + j, eye);
				out.column(middle + ring, middle + j, eye);
			}
		}
		return new CloudMesher.Mesh(out.bytes.flip().order(java.nio.ByteOrder.nativeOrder()), out.quads);
	}

	private void column(int x, int z, double eye) {
		int at = z * columns.side + x, count = columns.count[at];
		if (count == 0) return;
		column = x;
		row = z;
		boolean fromTop = count > 1 && eye > columns.top[at * SpanColumns.MOST * 2 + 1];
		for (int i = 0; i < count; i++) span(at, fromTop ? count - 1 - i : i);
	}

	private void span(int at, int index) {
		slot = at * SpanColumns.MOST + index;
		data = Math.round(Math.clamp(columns.rain[slot], 0, 1) * 31) << 3;
		float b0 = columns.base[slot * 2], b1 = columns.base[slot * 2 + 1];
		float t0 = columns.top[slot * 2], t1 = columns.top[slot * 2 + 1];
		// Sides first: one facing the eye is nearer than its own underside, which must then not be blended behind it.
		for (int side = 0; side < 4; side++) side(side);
		flat(BOTTOM, b0, b1, 0);
		flat(TOP, t0, t1, 1);
	}

	private void flat(int face, float y0, float y1, float height) {
		int[][] corners = face == BOTTOM ? new int[][] {{1, 0}, {1, 1}, {0, 1}, {0, 0}} : new int[][] {{0, 0}, {0, 1}, {1, 1}, {1, 0}};
		room();
		for (int[] c : corners) vertex(face, c[0], c[1], y0, y1, height);
		quads++;
	}

	/** The parts of one side the neighbour's matching span does not cover, at either key. */
	private void side(int side) {
		int x = column + NEXT[side][0], z = row + NEXT[side][1];
		int other = x < 0 || z < 0 || x >= columns.side || z >= columns.side ? -1 : match(z * columns.side + x);
		for (int key = 0; key < 2; key++) {
			low[key] = columns.base[slot * 2 + key];
			high[key] = columns.top[slot * 2 + key];
		}
		if (other < 0) {
			part(side, low[0], low[1], high[0], high[1]);
			return;
		}
		float below0 = Math.clamp(columns.base[other * 2], low[0], high[0]);
		float below1 = Math.clamp(columns.base[other * 2 + 1], low[1], high[1]);
		part(side, low[0], low[1], below0, below1);
		part(side, Math.clamp(columns.top[other * 2], below0, high[0]), Math.clamp(columns.top[other * 2 + 1], below1, high[1]),
			high[0], high[1]);
	}

	private int match(int at) {
		float b0 = columns.base[slot * 2], t0 = columns.top[slot * 2], b1 = columns.base[slot * 2 + 1], t1 = columns.top[slot * 2 + 1];
		for (int i = 0; i < columns.count[at]; i++) {
			int other = at * SpanColumns.MOST + i;
			float over = Math.max(0, Math.min(t0, columns.top[other * 2]) - Math.max(b0, columns.base[other * 2]))
				+ Math.max(0, Math.min(t1, columns.top[other * 2 + 1]) - Math.max(b1, columns.base[other * 2 + 1]));
			if (over > 0) return other;
		}
		return -1;
	}

	private void part(int side, float b0, float b1, float t0, float t1) {
		if (t0 - b0 <= 0 && t1 - b1 <= 0) return;
		float base = columns.base[slot * 2 + 1], thick = Math.max(columns.thick[slot], 1);
		room();
		for (int[] c : SIDES[side]) {
			boolean top = c[2] == 1;
			vertex(FIRST_SIDE + side, c[0], c[1], top ? t0 : b0, top ? t1 : b1, ((top ? t1 : b1) - base) / thick);
		}
		quads++;
	}

	private void room() {
		if (bytes.remaining() >= CloudMesher.VERTEX_BYTES * 4) return;
		bytes = ByteBuffer.allocateDirect(bytes.capacity() * 2).order(java.nio.ByteOrder.nativeOrder()).put(bytes.flip());
	}

	private void vertex(int face, int east, int south, float y0, float y1, float height) {
		int a0 = Math.round(columns.alpha[slot * 2] * 255), a1 = Math.round(columns.alpha[slot * 2 + 1] * 255);
		bytes.putFloat(column + east + 1024 * (row + south))
			.putFloat(half(y0) + 4096 * half(y1))
			.putFloat(a0 + 256 * a1)
			.put((byte) (face | data))
			.put((byte) Math.min(255, Math.round(columns.tau[slot] * 16)))
			.put((byte) Math.min(255, Math.round(columns.above[slot])))
			.put((byte) Math.round(Math.clamp(height, 0, 1) * 255));
	}

	private int half(float y) {
		return Math.clamp(Math.round((y - deck + 256) * 2), 0, 4095);
	}
}
