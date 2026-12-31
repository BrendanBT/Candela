package dev.candela.distant;

import dev.candela.distant.span.ChunkData;
import dev.candela.distant.span.Material;
import dev.candela.distant.span.Span;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReferenceArray;
import org.jspecify.annotations.Nullable;

/**
 * The spans of 256x256 blocks, chunk by chunk, for every 2x2 blocks. Regions near the player also have them for every
 * single block. Written by the client and server threads and read by mesh workers; a chunk is replaced as a whole.
 */
public final class FarRegion {
	public static final int BLOCKS = 256;
	public static final int CELLS = 128;
	/** Heights of {@link #cell} are in eighths of a block, so water can sit slightly below its block. */
	public static final int HEIGHT_SCALE = 8;
	public static final short NO_HEIGHT = Short.MIN_VALUE;
	public static final int CHUNK_CELLS = 8;
	/** The cell size of {@link #cell} that means one block. */
	static final int FINE = -1;

	public final int x;
	public final int z;
	final AtomicReferenceArray<ChunkData> coarse = new AtomicReferenceArray<>(256);
	final AtomicReferenceArray<ChunkData> fine = new AtomicReferenceArray<>(256);
	/** Whether everything the file knows about single blocks is in memory. */
	volatile boolean fineLoaded;
	volatile boolean fineRequested;
	private volatile int version;
	/** False until whatever was saved earlier has been read, so missing chunks may still turn up. */
	volatile boolean loaded;
	volatile boolean unsaved;
	/** While the file is being written, which needs the single blocks in memory. */
	volatile boolean writing;
	private volatile boolean full;

	FarRegion(int x, int z) {
		this.x = x;
		this.z = z;
	}

	public int version() {
		return this.version;
	}

	synchronized void touch() {
		this.version++;
	}

	public boolean isFull() {
		return this.full;
	}

	static int index(int chunkX, int chunkZ) {
		return (chunkZ & 15) << 4 | chunkX & 15;
	}

	public boolean hasChunk(int chunkX, int chunkZ) {
		return this.coarse.get(index(chunkX, chunkZ)) != null;
	}

	/** Whether this chunk was seen or read from the world, and not only taken from an old file. */
	public boolean isReal(int chunkX, int chunkZ) {
		ChunkData data = this.coarse.get(index(chunkX, chunkZ));
		return data != null && !data.legacy();
	}

	/** Returns whether anything changed. */
	synchronized boolean put(int index, @Nullable ChunkData single, ChunkData pairs) {
		boolean changed = !same(this.coarse.get(index), pairs);
		if (single != null && !same(this.fine.get(index), single)) {
			this.fine.set(index, single);
			changed = true;
		}
		ChunkData kept = this.fine.get(index);
		if (single == null && kept != null && kept.legacy()) {
			// The guess from an old file must not be drawn in place of the cells just seen.
			this.fine.set(index, null);
			changed = true;
		}
		if (changed) {
			this.coarse.set(index, pairs);
			this.changed();
			this.unsaved = true;
		}
		return changed;
	}

	/** Adds what a file holds, keeping anything seen more recently. */
	synchronized void merge(boolean single, ChunkData[] saved) {
		AtomicReferenceArray<ChunkData> into = single ? this.fine : this.coarse;
		for (int i = 0; i < 256; i++) {
			ChunkData old = into.get(i);
			// Old files only guess at shapes (solid pillars under crowns): never over cells seen in the world.
			if (single && saved[i] != null && saved[i].legacy() && this.coarse.get(i) != null && !this.coarse.get(i).legacy()) {
				continue;
			}
			if (saved[i] != null && (old == null || old.legacy() && !saved[i].legacy())) {
				into.set(i, saved[i]);
			}
		}
		this.changed();
	}

	private void changed() {
		boolean all = true;
		for (int i = 0; all && i < 256; i++) {
			all = this.coarse.get(i) != null;
		}
		this.full = all;
		this.version++;
	}

	private static boolean same(@Nullable ChunkData a, ChunkData b) {
		return a != null && a.legacy() == b.legacy() && Arrays.equals(a.spans(), b.spans()) && Arrays.equals(a.start(), b.start())
			&& Arrays.equals(a.palette(), b.palette()) && Arrays.equals(a.plants(), b.plants());
	}

	/**
	 * The chunk at this place within the region, as single blocks or as 2x2 cells. Single blocks that are not in memory
	 * are null, as are chunks never seen.
	 */
	public @Nullable ChunkData chunk(boolean single, int chunkX, int chunkZ) {
		return (single ? this.fine : this.coarse).get(index(chunkX, chunkZ));
	}

	/**
	 * The surface of one cell: height in eighths above the colour, or {@link #NO_HEIGHT}. Level 0 cells are 2 blocks wide
	 * and twice as wide at every next one; {@link #FINE} is one block.
	 */
	long cell(int level, int x, int z) {
		if (level > 0) {
			return combine(this.cell(level - 1, 2 * x, 2 * z), this.cell(level - 1, 2 * x + 1, 2 * z),
				this.cell(level - 1, 2 * x, 2 * z + 1), this.cell(level - 1, 2 * x + 1, 2 * z + 1));
		}
		int width = level == FINE ? 16 : CHUNK_CELLS;
		int shift = level == FINE ? 4 : 3;
		ChunkData data = this.chunk(level == FINE, x >> shift, z >> shift);
		if (data == null) {
			return level == FINE ? this.cell(0, x >> 1, z >> 1) : (long) NO_HEIGHT << 32;
		}
		int column = (z & width - 1) * width + (x & width - 1);
		if (data.count(column) == 0) {
			return (long) NO_HEIGHT << 32;
		}
		long top = data.span(column, data.count(column) - 1);
		int height = Span.top(top) * HEIGHT_SCALE - (Span.material(top) == Material.WATER ? 1 : 0);
		return (long) height << 32 | Span.color(top);
	}

	/** Averages the colours and takes the second highest height, so hills do not grow with distance. */
	static long combine(long a, long b, long c, long d) {
		int best = NO_HEIGHT;
		int second = NO_HEIGHT;
		int red = 0;
		int green = 0;
		int blue = 0;
		int count = 0;
		for (int i = 0; i < 4; i++) {
			long cell = i == 0 ? a : i == 1 ? b : i == 2 ? c : d;
			int height = height(cell);
			if (height == NO_HEIGHT) {
				continue;
			}
			if (height >= best) {
				second = best;
				best = height;
			} else if (height > second) {
				second = height;
			}
			red += color(cell) >> 16 & 255;
			green += color(cell) >> 8 & 255;
			blue += color(cell) & 255;
			count++;
		}
		if (count == 0) {
			return (long) NO_HEIGHT << 32;
		}
		return (long) (second == NO_HEIGHT ? best : second) << 32 | red / count << 16 | green / count << 8 | blue / count;
	}

	static short height(long cell) {
		return (short) (cell >> 32);
	}

	static int color(long cell) {
		return (int) cell;
	}

	/** Bytes of memory taken by the spans. */
	synchronized long bytes() {
		long bytes = 0L;
		for (int i = 0; i < 256; i++) {
			ChunkData a = this.coarse.get(i);
			ChunkData b = this.fine.get(i);
			bytes += (a == null ? 0L : a.bytes()) + (b == null ? 0L : b.bytes());
		}
		return bytes;
	}

	/** Frees the single-block data. It is still in the file. */
	synchronized void dropFine() {
		if (!this.unsaved && !this.writing && this.fineLoaded) {
			for (int i = 0; i < 256; i++) {
				this.fine.set(i, null);
			}
			this.fineLoaded = false;
			this.fineRequested = false;
		}
	}
}
