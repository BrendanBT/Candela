package dev.candela.mixin;

import dev.candela.weather.server.RainGrid;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.commands.WeatherCommand;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** /weather says that it cannot rule where the simulation decides. */
@Mixin(WeatherCommand.class)
public abstract class WeatherCommandMixin {
	@Inject(method = {"setClear", "setRain", "setThunder"}, at = @At("HEAD"), cancellable = true)
	private static void candela$refused(CommandSourceStack source, int duration, CallbackInfoReturnable<Integer> cir) {
		if (RainGrid.testOrders || !RainGrid.INSTANCE.simulates(source.getServer())) return;
		RainGrid.INSTANCE.refused();
		source.sendFailure(Component.literal("Candela's weather simulation decides the weather in this world"));
		cir.setReturnValue(0);
	}
}
