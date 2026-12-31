package dev.candela.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.valueproviders.IntProvider;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ServerLevel.class)
public interface ServerLevelTimersAccessor {
	@Accessor("THUNDER_DELAY")
	static IntProvider candela$thunderDelay() {
		throw new AssertionError();
	}
}
