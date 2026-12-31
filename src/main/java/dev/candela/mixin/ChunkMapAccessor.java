package dev.candela.mixin;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ChunkMap.class)
public interface ChunkMapAccessor {
	@Accessor("activeChunkWrites")
	AtomicInteger candela$activeWrites();

	@Accessor("pendingUnloads")
	Long2ObjectLinkedOpenHashMap<ChunkHolder> candela$pendingUnloads();
}
