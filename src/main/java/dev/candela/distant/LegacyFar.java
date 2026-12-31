package dev.candela.distant;

import dev.candela.distant.span.ChunkData;
import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.InflaterInputStream;

/** Reads files of formats 3 and 4, which are never written or deleted. */
final class LegacyFar {
	private static final int MAGIC = 0x43464152;

	private LegacyFar() {
	}

	/** One square of an old file: heights in eighths, colours with flags, and since format 4 sides and one gap. */
	static final class Grid {
		final int width;
		final long[] present = new long[4];
		final short[] heights;
		final int[] colors;
		final int[] sides;
		final short[] under;
		final short[] floor;
		final int[] floorColors;

		Grid(int width) {
			this.width = width;
			this.heights = new short[width * width];
			this.colors = new int[width * width];
			this.sides = new int[width * width];
			this.under = new short[width * width];
			this.floor = new short[width * width];
			this.floorColors = new int[width * width];
			java.util.Arrays.fill(this.under, FarRegion.NO_HEIGHT);
		}

		boolean present(int x, int z) {
			int chunk = this.width / 16;
			int bit = z / chunk << 4 | x / chunk;
			return (this.present[bit >> 6] >>> bit & 1L) != 0L;
		}
	}

	static void read(Path file, FarRegion region, boolean single) throws IOException {
		if (!Files.exists(file)) {
			return;
		}
		try (DataInputStream in = new DataInputStream(new BufferedInputStream(new InflaterInputStream(Files.newInputStream(file))))) {
			int format = in.readInt() == MAGIC ? in.readInt() : 0;
			if (format != 3 && format != 4) {
				throw new IOException("Not a distant terrain file of this version");
			}
			Grid pairs = grid(in, FarRegion.CELLS, format);
			region.merge(false, chunks(pairs));
			if (single && in.readBoolean()) {
				region.merge(true, chunks(grid(in, FarRegion.BLOCKS, format)));
			}
		}
	}

	private static ChunkData[] chunks(Grid grid) {
		return LegacyShapes.chunks(grid);
	}

	private static Grid grid(DataInputStream in, int width, int format) throws IOException {
		Grid grid = new Grid(width);
		for (int i = 0; i < 4; i++) {
			grid.present[i] = in.readLong();
		}
		int cells = width * width;
		shorts(in, grid.heights);
		byte[] bytes = new byte[cells];
		for (int shift = 24; shift >= 0; shift -= 8) {
			in.readFully(bytes);
			for (int i = 0; i < cells; i++) {
				grid.colors[i] |= (bytes[i] & 255) << shift;
			}
		}
		if (format == 4 && in.readBoolean()) {
			short[] sides = new short[cells];
			shorts(in, sides);
			for (int i = 0; i < cells; i++) {
				grid.sides[i] = expand(sides[i]);
			}
			if (in.readBoolean()) {
				shorts(in, grid.under);
				shorts(in, grid.floor);
				for (int i = 0; i < cells; i++) {
					grid.floorColors[i] = in.readInt();
				}
			}
		}
		return grid;
	}

	private static int expand(short side) {
		if (side == 0) {
			return 0;
		}
		int red = side >> 11 & 31;
		int green = side >> 5 & 63;
		int blue = side & 31;
		return (red << 3 | red >> 2) << 16 | (green << 2 | green >> 4) << 8 | blue << 3 | blue >> 2;
	}

	private static void shorts(DataInputStream in, short[] into) throws IOException {
		byte[] bytes = new byte[into.length * 2];
		in.readFully(bytes);
		for (int i = 0; i < into.length; i++) {
			into[i] = (short) (bytes[2 * i] << 8 | bytes[2 * i + 1] & 255);
		}
	}
}
