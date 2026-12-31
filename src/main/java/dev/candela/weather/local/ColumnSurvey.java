package dev.candela.weather.local;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;

/** Reads column tops of the loaded world into the store, a few each tick. Never asks for a chunk. */
final class ColumnSurvey {
	/** Cells not yet known that are filled in a tick, and known ones looked at again. */
	private static final int NEW = 4096, AGAIN = 512;

	final ColumnStore store = new ColumnStore();
	private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
	private int next;

	void tick(ClientLevel level, int cameraCellX, int cameraCellZ) {
		int originX = cameraCellX - ColumnStore.SIDE / 2, originZ = cameraCellZ - ColumnStore.SIDE / 2;
		int fresh = 0;
		for (int i = 0; i < ColumnStore.SIDE * ColumnStore.SIDE && fresh < NEW; i++) {
			int x = originX + i % ColumnStore.SIDE, z = originZ + i / ColumnStore.SIDE;
			if (!store.known(x, z)) {
				fresh++;
				read(level, x, z);
			}
		}
		for (int i = 0; i < AGAIN; i++) {
			next = (next + 1) % (ColumnStore.SIDE * ColumnStore.SIDE);
			read(level, originX + next % ColumnStore.SIDE, originZ + next / ColumnStore.SIDE);
		}
	}

	/** The highest of the cell's four columns, so that a wall one block thick counts. */
	private void read(ClientLevel level, int cellX, int cellZ) {
		int bx = cellX * 2, bz = cellZ * 2;
		if (!(level.getChunkSource().getChunk(bx >> 4, bz >> 4, ChunkStatus.FULL, false) instanceof LevelChunk chunk)) return;
		int solid = Integer.MIN_VALUE, leaf = Integer.MIN_VALUE;
		for (int i = 0; i < 4; i++) {
			int x = bx + (i & 1) & 15, z = bz + (i >> 1) & 15;
			solid = Math.max(solid, chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) + 1);
			leaf = Math.max(leaf, chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z) + 1);
		}
		int top = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, bx & 15, bz & 15);
		boolean wet = chunk.getFluidState(pos.set(bx, top, bz)).is(FluidTags.WATER);
		store.put(cellX, cellZ, solid, leaf, wet);
	}
}
