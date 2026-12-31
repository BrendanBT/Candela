package dev.candela.distant.mesh;

import dev.candela.distant.FarRegion;
import dev.candela.distant.FarStore;
import dev.candela.distant.span.ChunkData;
import dev.candela.distant.span.SpanMerge;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.world.level.ChunkPos;
import org.jspecify.annotations.Nullable;

/** The columns of a tile and one cell around it. */
final class Grid {
	static final int CELLS = SpanMesher.CELLS;
	static final int STRIDE = CELLS + 2;
	/** Spans per column left at cells of 4 and of 8 blocks. */
	private static final int[] CAPS = {6, 4};

	private final ChunkData[] data = new ChunkData[STRIDE * STRIDE];
	private final char[] column = new char[STRIDE * STRIDE];
	/** The columns again, without the air nobody can see from outside. */
	private final OpenColumns spans;

	static int index(int x, int z) {
		return (z + 1) * STRIDE + x + 1;
	}

	Grid(FarStore store, int level, int tileX, int tileZ) {
		Long2ObjectOpenHashMap<ChunkData[]> chunks = new Long2ObjectOpenHashMap<>();
		SpanMerge merge = new SpanMerge();
		int across = 16 >> level;
		for (int z = -1; z <= CELLS; z++) {
			for (int x = -1; x <= CELLS; x++) {
				int cellX = tileX * CELLS + x;
				int cellZ = tileZ * CELLS + z;
				int chunkX = Math.floorDiv(cellX, across);
				int chunkZ = Math.floorDiv(cellZ, across);
				ChunkData[] found = chunks.computeIfAbsent(ChunkPos.pack(chunkX, chunkZ), key -> chunk(store, merge, level, chunkX, chunkZ));
				int inX = Math.floorMod(cellX, across);
				int inZ = Math.floorMod(cellZ, across);
				int i = index(x, z);
				// Level 0 without single blocks in memory shows each 2x2 cell four times.
				int shift = level == 0 && found[0] != null && found[0].columns() == 64 ? 1 : 0;
				this.data[i] = found[0];
				this.column[i] = (char) ((inZ >> shift) * (across >> shift) + (inX >> shift));
			}
		}
		this.spans = OpenColumns.of(this.data, this.column);
	}

	private static ChunkData[] chunk(FarStore store, SpanMerge merge, int level, int chunkX, int chunkZ) {
		FarRegion region = store.existing(chunkX >> 4, chunkZ >> 4);
		if (region == null) {
			return new ChunkData[1];
		}
		ChunkData data = level == 0 ? region.chunk(true, chunkX, chunkZ) : null;
		if (data == null) {
			data = region.chunk(false, chunkX, chunkZ);
		}
		for (int halved = 2; data != null && halved <= level; halved++) {
			data = merge.halve(data, CAPS[halved - 2]);
		}
		return new ChunkData[] {data};
	}

	boolean known(int i) {
		return this.data[i] != null;
	}

	int count(int i) {
		return this.spans.count(i);
	}

	long span(int i, int n) {
		return this.spans.span(i, n);
	}

	int sideColor(int i, long span) {
		return this.data[i].sideColor(span);
	}

	byte plants(int i) {
		ChunkData found = this.data[i];
		return found == null ? 0 : found.plants()[this.column[i]];
	}
}
