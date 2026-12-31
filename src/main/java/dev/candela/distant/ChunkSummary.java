package dev.candela.distant;

import dev.candela.distant.span.ChunkSpans;
import net.minecraft.world.level.chunk.ChunkAccess;

/** Records a chunk in the distant store. Must run on the thread that owns the chunk. */
final class ChunkSummary {
	private ChunkSummary() {
	}

	static void store(ChunkAccess chunk, FarStore store) {
		store.put(chunk.getPos().x(), chunk.getPos().z(), ChunkSpans.of(chunk));
	}
}
