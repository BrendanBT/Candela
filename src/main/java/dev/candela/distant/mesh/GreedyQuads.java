package dev.candela.distant.mesh;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.util.Arrays;

/** Flat faces gathered by height, then joined into as large rectangles of one colour as can be found. */
final class GreedyQuads {
	private static final int CELLS = SpanMesher.CELLS;
	/** Colour and detail per cell of one plane; 0 is empty. */
	private final Int2ObjectOpenHashMap<long[]> planes = new Int2ObjectOpenHashMap<>();

	void add(int direction, int y, int x, int z, int color, int detail) {
		long[] plane = this.planes.computeIfAbsent(y << 3 | direction, key -> new long[CELLS * CELLS]);
		plane[z * CELLS + x] = 1L << 40 | (long) detail << 24 | color;
	}

	void emit(QuadBuffer out, int step) {
		int longest = SpanMesher.longest(step);
		for (Int2ObjectMap.Entry<long[]> entry : this.planes.int2ObjectEntrySet()) {
			long[] plane = entry.getValue();
			int y = entry.getIntKey() >> 3;
			int direction = entry.getIntKey() & 7;
			for (int z = 0; z < CELLS; z++) {
				for (int x = 0; x < CELLS; x++) {
					long face = plane[z * CELLS + x];
					if (face == 0L) {
						continue;
					}
					int width = 1;
					while (width < longest && x + width < CELLS && plane[z * CELLS + x + width] == face) {
						width++;
					}
					int depth = 1;
					while (depth < longest && z + depth < CELLS && row(plane, face, x, z + depth, width)) {
						depth++;
					}
					for (int dz = 0; dz < depth; dz++) {
						Arrays.fill(plane, (z + dz) * CELLS + x, (z + dz) * CELLS + x + width, 0L);
					}
					out.flat(direction, (int) face & 0xFFFFFF, (int) (face >> 24) & 255, y, x * step, z * step,
						(x + width) * step, (z + depth) * step);
				}
			}
		}
	}

	private static boolean row(long[] plane, long face, int x, int z, int width) {
		for (int dx = 0; dx < width; dx++) {
			if (plane[z * CELLS + x + dx] != face) {
				return false;
			}
		}
		return true;
	}
}
