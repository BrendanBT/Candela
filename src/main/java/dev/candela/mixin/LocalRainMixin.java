package dev.candela.mixin;

import dev.candela.weather.feed.DrawnRain;
import dev.candela.weather.server.RainGrid;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** What the game asks of rain at a place (entities, farmland, splashes) asks about that place. */
@Mixin(Level.class)
public abstract class LocalRainMixin {
	/** The client's own level draws the rain of its place. */
	@Inject(method = "getRainLevel", at = @At("HEAD"), cancellable = true)
	private void candela$drawnRain(float partial, CallbackInfoReturnable<Float> cir) {
		if (DrawnRain.rules(this)) cir.setReturnValue(DrawnRain.rain(partial));
	}

	@Inject(method = "getThunderLevel", at = @At("HEAD"), cancellable = true)
	private void candela$drawnThunder(float partial, CallbackInfoReturnable<Float> cir) {
		if (DrawnRain.rules(this)) cir.setReturnValue(DrawnRain.thunder(partial));
	}

	@Redirect(method = "precipitationAt", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;isRaining()Z"))
	private boolean candela$rainsHere(Level level, BlockPos pos) {
		return RainGrid.INSTANCE.wet(level, pos.getX(), pos.getZ(), level.isRaining());
	}
}
