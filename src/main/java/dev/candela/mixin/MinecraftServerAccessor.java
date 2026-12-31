package dev.candela.mixin;

import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(MinecraftServer.class)
public interface MinecraftServerAccessor {
	@Accessor("nextTickTimeNanos")
	void candela$setNextTickTime(long nanos);

	@Invoker("waitUntilNextTick")
	void candela$waitUntilNextTick();
}
