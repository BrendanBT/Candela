package dev.candela.distant;

import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.jspecify.annotations.Nullable;

/** Records the chunks the client receives, which also covers multiplayer and blocks changed by players. */
public final class ChunkWatcher {
	private static final long BUDGET_NANOS = 1_000_000L;
	private static final int EDIT_DELAY_TICKS = 40;
	private static final int SAVE_TICKS = 30 * 20;

	private static final LongLinkedOpenHashSet NEW = new LongLinkedOpenHashSet();
	private static final LongLinkedOpenHashSet EDITED = new LongLinkedOpenHashSet();
	private static @Nullable ClientLevel level;
	private static int ticks;

	private ChunkWatcher() {
	}

	public static void loaded(ClientLevel level, ChunkPos pos) {
		follow(level);
		NEW.add(pos.pack());
	}

	public static void unloaded(ClientLevel level, LevelChunk chunk) {
		if (level != ChunkWatcher.level) {
			return;
		}
		long key = chunk.getPos().pack();
		if (NEW.remove(key) | EDITED.remove(key)) {
			store(chunk);
		}
	}

	public static void edited(ClientLevel level, BlockPos pos) {
		if (level == ChunkWatcher.level) {
			EDITED.add(ChunkPos.pack(pos.getX() >> 4, pos.getZ() >> 4));
		}
	}

	/** Lets go of the world that was left. */
	public static void clear() {
		level = null;
		NEW.clear();
		EDITED.clear();
	}

	public static void tick(@Nullable ClientLevel current) {
		if (current == null) {
			return;
		}
		follow(current);
		ticks++;
		if (ticks % EDIT_DELAY_TICKS == 0) {
			NEW.addAll(EDITED);
			EDITED.clear();
		}
		if (ticks % SAVE_TICKS == 0) {
			FarStore.saveAll();
		}
		long end = System.nanoTime() + BUDGET_NANOS;
		for (LongIterator keys = NEW.iterator(); keys.hasNext() && System.nanoTime() < end; ) {
			long key = keys.nextLong();
			keys.remove();
			LevelChunk chunk = current.getChunkSource().getChunk(ChunkPos.getX(key), ChunkPos.getZ(key), ChunkStatus.FULL, false);
			if (chunk != null) {
				store(chunk);
			}
		}
	}

	private static void follow(ClientLevel current) {
		if (current != level) {
			level = current;
			NEW.clear();
			EDITED.clear();
		}
	}

	private static void store(LevelChunk chunk) {
		if (FarTerrain.supported(level)) {
			ChunkSummary.store(chunk, FarStore.of(level.dimension()));
		}
	}
}
