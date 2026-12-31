package dev.candela.weather.cloud;

import dev.candela.weather.model.Kind;
import dev.candela.weather.span.SpanMap;

/**
 * One group's spans over a square of cells, each paired across two keyframes: a base, top and opacity at both. A span
 * with no partner grows from nothing at its own middle, or shrinks to it. Cells are those of the earlier keyframe; the
 * later one is read a whole number of cells downwind. Pure, filled and read by the cloud worker.
 */
final class SpanColumns {
	static final int MOST = SpanMap.SPANS;
	/** Below this density a span is a thin wisp. */
	private static final float WISP = 0.35F;
	private static final int STRIDE = 4;

	final int side;
	/** World cell of the lowest corner, in the earlier keyframe. */
	final int originX, originZ;
	final byte[] count;
	/** Per span and key: base and top in blocks, and opacity 0..1. */
	final float[] base, top, alpha;
	/** Per span: thickness and cloud above in blocks, rain 0..1 and optical depth, of the later keyframe. */
	final float[] thick, above, rain, tau;
	/** For the pictures' test: the low deck alone, every span drawn solid and lit as this optical depth. NaN in play. */
	static volatile float testTau = Float.NaN;
	/** For the same test: the sky as it is but nothing see-through, to read the clouds' own colour. */
	static volatile boolean testSolid;

	private final float[][] read = new float[2][MOST * STRIDE];
	private final int[] found = new int[2];

	private SpanColumns(int side, int originX, int originZ) {
		this.side = side;
		this.originX = originX;
		this.originZ = originZ;
		count = new byte[side * side];
		base = new float[side * side * MOST * 2];
		top = new float[base.length];
		alpha = new float[base.length];
		thick = new float[side * side * MOST];
		above = new float[thick.length];
		rain = new float[thick.length];
		tau = new float[thick.length];
	}

	static SpanColumns of(SpanMap from, SpanMap to, SpanGroup group, int radius, int moveX, int moveZ) {
		int originX = to.originX() + to.side() / 2 - radius - moveX;
		int originZ = to.originZ() + to.side() / 2 - radius - moveZ;
		SpanColumns out = new SpanColumns(radius * 2, originX, originZ);
		for (int row = 0; row < out.side; row++) {
			for (int column = 0; column < out.side; column++) {
				out.pair(row * out.side + column, from, to, group, originX + column, originZ + row, moveX, moveZ);
			}
		}
		return out;
	}

	private void pair(int at, SpanMap from, SpanMap to, SpanGroup group, int x, int z, int moveX, int moveZ) {
		int later = index(to, x + moveX, z + moveZ);
		int earlier = index(from, x, z);
		found[1] = read(to, later, group, read[1]);
		// Outside the older window nothing is known: take it that nothing changed.
		if (earlier < 0) {
			found[0] = found[1];
			System.arraycopy(read[1], 0, read[0], 0, read[1].length);
		} else {
			found[0] = read(from, earlier, group, read[0]);
		}
		if (found[0] == 0 && found[1] == 0) return;
		int used = 0;
		for (int b = 0; b < found[1]; b++) {
			int a = partner(b);
			used = put(at, used, later, to, a, b);
			if (a >= 0) read[0][a * STRIDE + 2] = -1;
		}
		for (int a = 0; a < found[0] && used < MOST; a++) {
			if (read[0][a * STRIDE + 2] >= 0) used = put(at, used, later, to, a, -1);
		}
		count[at] = (byte) used;
	}

	/** The earlier span that overlaps a later one and is not yet taken, or -1. */
	private int partner(int b) {
		for (int a = 0; a < found[0]; a++) {
			if (read[0][a * STRIDE + 2] < 0) continue;
			if (read[0][a * STRIDE] <= read[1][b * STRIDE + 1] + 16 && read[0][a * STRIDE + 1] >= read[1][b * STRIDE] - 16) return a;
		}
		return -1;
	}

	private int put(int at, int used, int later, SpanMap to, int a, int b) {
		int slot = at * MOST + used;
		for (int key = 0; key < 2; key++) {
			int own = key == 0 ? a : b;
			float[] values = read[own >= 0 ? key : 1 - key];
			int i = (own >= 0 ? own : key == 0 ? b : a) * STRIDE;
			float low = values[i], high = values[i + 1];
			if (own < 0) low = high = (low + high) / 2;
			base[slot * 2 + key] = low;
			top[slot * 2 + key] = high;
			alpha[slot * 2 + key] = own < 0 ? 0 : values[i + 2];
		}
		float low = base[slot * 2 + 1], high = top[slot * 2 + 1];
		thick[slot] = high - low;
		tau[slot] = read[b >= 0 ? 1 : 0][(b >= 0 ? b : a) * STRIDE + 3];
		float over = 0;
		for (int span = 0; later >= 0 && span < to.count(later); span++) {
			if (to.base(later, span) >= high) over += (to.top(later, span) - to.base(later, span)) * to.density(later, span);
		}
		above[slot] = over;
		rain[slot] = later >= 0 && b >= 0 ? to.rain(later) : 0;
		return used + 1;
	}

	private static int index(SpanMap map, int x, int z) {
		int column = x - map.originX(), row = z - map.originZ();
		return column < 0 || column >= map.side() || row < 0 || row >= map.side() ? -1 : row * map.side() + column;
	}

	/** The group's spans in a cell as base, top and opacity, in blocks of four. */
	private static int read(SpanMap map, int cell, SpanGroup group, float[] out) {
		int n = 0;
		for (int span = 0; cell >= 0 && span < map.count(cell); span++) {
			int kind = map.kind(cell, span);
			// Fog is the air's to draw: as a span it is a glassy box.
			if (kind == Kind.FOG || SpanGroup.of(kind) != group || !Float.isNaN(testTau) && group != SpanGroup.LOW) continue;
			float density = map.density(cell, span);
			float low = Math.round(map.base(cell, span) / 4.0F) * 4;
			float high = Math.max(low + 4, Math.round(map.top(cell, span) / 4.0F) * 4);
			if (density < WISP) high = low + Math.max(2, (high - low) * 0.35F);
			out[n * STRIDE] = low;
			out[n * STRIDE + 1] = high;
			out[n * STRIDE + 2] = opacity(kind, density);
			out[n * STRIDE + 3] = map.tau(cell, span);
			if (testSolid) out[n * STRIDE + 2] = 1; // the shader then fades nothing either
			if (!Float.isNaN(testTau)) {
				out[n * STRIDE + 2] = 1;
				out[n * STRIDE + 3] = testTau;
			}
			n++;
		}
		return n;
	}

	static float opacity(int kind, float density) {
		// Water drops hide much more than the same optical depth of thin high ice.
		if (kind != Kind.CIRRUS && kind != Kind.CIRROSTRATUS && kind != Kind.FOG) density = 1 - (1 - density) * (1 - density);
		float solid = density < WISP ? density * 1.1F : Math.min(1, 0.45F + 0.7F * (density - WISP) + 0.2F);
		if (kind == Kind.FOG) return 0.45F * density;
		return kind == Kind.CIRRUS || kind == Kind.CIRROSTRATUS ? solid * 0.8F : solid;
	}
}
