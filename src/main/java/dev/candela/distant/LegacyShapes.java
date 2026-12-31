package dev.candela.distant;

import dev.candela.distant.span.ChunkBuilder;
import dev.candela.distant.span.ChunkData;
import dev.candela.distant.span.Material;
import dev.candela.distant.span.Span;
import java.util.BitSet;

/**
 * Turns the single heights of old files into spans. Where nothing is known about what lies under a column, one that
 * drops far to a neighbour, and all of a piece of land that drops far on every side, is only a shell: a solid column
 * would hang as a curtain under every floating island.
 */
final class LegacyShapes {
	private static final int BOTTOM = -64;
	private static final int DROP = 24;
	private static final int SHELL = 8;
	private static final int LEAVES = 1 << 25;
	private static final int GRASSY = 1 << 24;
	private static final int TRUNK = 1 << 28;

	private LegacyShapes() {
	}

	static ChunkData[] chunks(LegacyFar.Grid grid) {
		BitSet shell = shells(grid);
		ChunkData[] chunks = new ChunkData[256];
		int size = grid.width / 16;
		for (int chunk = 0; chunk < 256; chunk++) {
			int originX = (chunk & 15) * size;
			int originZ = (chunk >> 4) * size;
			if (!grid.present(originX, originZ)) {
				continue;
			}
			ChunkBuilder builder = new ChunkBuilder(size * size);
			long[] spans = new long[3];
			for (int i = 0; i < size * size; i++) {
				int at = (originZ + i / size) * grid.width + originX + i % size;
				int count = column(grid, at, shell.get(at), builder, spans);
				int color = grid.colors[at];
				byte plant = (color & LEAVES) != 0 ? 0 : (color & 1 << 27) != 0 ? ChunkData.TALL_PLANT
					: (color & 1 << 26) != 0 ? ChunkData.SHORT_PLANT : 0;
				builder.add(spans, count, plant);
			}
			chunks[chunk] = builder.build(true);
		}
		return chunks;
	}

	private static int top(int height) {
		return Math.floorDiv(height + FarRegion.HEIGHT_SCALE - 1, FarRegion.HEIGHT_SCALE);
	}

	private static int column(LegacyFar.Grid grid, int at, boolean shell, ChunkBuilder builder, long[] spans) {
		int height = grid.heights[at];
		if (height == FarRegion.NO_HEIGHT) {
			return 0;
		}
		int flags = grid.colors[at];
		int color = flags & 0xFFFFFF;
		int side = builder.side(grid.sides[at] != 0 ? grid.sides[at] : color);
		int top = top(height);
		int count = 0;
		int low = shell ? Math.max(top - SHELL, BOTTOM) : BOTTOM;
		if (grid.under[at] != FarRegion.NO_HEIGHT) {
			int floor = top(grid.floor[at]);
			int under = Math.floorDiv(grid.under[at], FarRegion.HEIGHT_SCALE);
			if (floor > BOTTOM && under > floor) {
				int ground = grid.floorColors[at] & 0xFFFFFF;
				spans[count++] = span(BOTTOM, floor, ground, builder.side(ground),
					(grid.floorColors[at] & GRASSY) != 0 ? Material.GRASS : Material.STONE);
			}
			low = Math.min(under, top - 1);
		}
		if ((flags & LEAVES) != 0) {
			// The top six bits were the blocks between the top of a tree and the ground, 0 above a trunk.
			int depth = flags >>> 26;
			int crown = Math.max(top - (depth == 0 ? 4 : Math.min(depth, 4)), low);
			if (crown > low) {
				int ground = depth == 0 ? crown : Math.max(top - depth, low + 1);
				spans[count++] = span(low, Math.min(ground, crown), depth == 0 ? 0x5E4A30 : 0x56703A, side,
					depth == 0 ? Material.LOG : Material.GRASS);
			}
			spans[count++] = span(crown, top, color, builder.side(color), Material.LEAVES);
			return count;
		}
		Material material = (height & FarRegion.HEIGHT_SCALE - 1) == FarRegion.HEIGHT_SCALE - 1 ? Material.WATER
			: (flags & GRASSY) != 0 ? Material.GRASS : (flags & TRUNK) != 0 ? Material.LOG : Material.STONE;
		spans[count++] = span(Math.min(low, top - 1), top, color, side, material);
		return count;
	}

	private static long span(int bottom, int top, int color, int side, Material material) {
		return Span.of(bottom, top, color, side, material, 15, 0, Span.FULL);
	}

	private static BitSet shells(LegacyFar.Grid grid) {
		int width = grid.width;
		BitSet shell = new BitSet(width * width);
		BitSet visited = new BitSet(width * width);
		int[] queue = new int[width * width];
		int drop = DROP * FarRegion.HEIGHT_SCALE;
		for (int start = 0; start < width * width; start++) {
			if (visited.get(start) || grid.heights[start] == FarRegion.NO_HEIGHT) {
				continue;
			}
			visited.set(start);
			queue[0] = start;
			int size = 1;
			boolean drops = false;
			boolean rises = false;
			for (int head = 0; head < size; head++) {
				int at = queue[head];
				for (int side = 0; side < 4; side++) {
					int x = at % width + (side == 0 ? -1 : side == 1 ? 1 : 0);
					int z = at / width + (side == 2 ? -1 : side == 3 ? 1 : 0);
					if (x < 0 || z < 0 || x >= width || z >= width || grid.heights[z * width + x] == FarRegion.NO_HEIGHT) {
						continue;
					}
					int n = z * width + x;
					int step = grid.heights[at] - grid.heights[n];
					if (step > drop) {
						drops = true;
						shell.set(at);
					} else if (step < -drop) {
						rises = true;
					} else if (!visited.get(n)) {
						visited.set(n);
						queue[size++] = n;
					}
				}
			}
			for (int i = 0; drops && !rises && i < size; i++) {
				shell.set(queue[i]);
			}
		}
		return shell;
	}
}
