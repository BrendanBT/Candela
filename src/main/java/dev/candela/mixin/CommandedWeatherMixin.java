package dev.candela.mixin;

import dev.candela.weather.server.RainGrid;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A weather order is ignored while the simulation decides; the game tests may still give one. */
@Mixin(MinecraftServer.class)
public abstract class CommandedWeatherMixin {
	@Inject(method = "setWeatherParameters", at = @At("HEAD"), cancellable = true)
	private void candela$commanded(int clearTime, int rainTime, boolean raining, boolean thundering, CallbackInfo ci) {
		MinecraftServer server = (MinecraftServer) (Object) this;
		if (RainGrid.testOrders) {
			RainGrid.INSTANCE.command(server, clearTime > 0 ? clearTime : rainTime, raining, thundering);
		} else if (RainGrid.INSTANCE.simulates(server)) {
			RainGrid.INSTANCE.refused();
			ci.cancel();
		}
	}
}
