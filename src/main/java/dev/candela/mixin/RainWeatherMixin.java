package dev.candela.mixin;

import dev.candela.weather.rain.Rain;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.WeatherEffectRenderer;
import net.minecraft.client.renderer.state.level.WeatherRenderState;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** No rain or snow columns of the game's while ours are drawn. Empty lists make it skip the draw. */
@Mixin(WeatherEffectRenderer.class)
abstract class RainWeatherMixin {
	@Inject(method = "extractRenderState", at = @At("RETURN"))
	private void candela$ownRain(ClientLevel level, float partial, Vec3 camera, WeatherRenderState state, CallbackInfo ci) {
		int seen = state.rainColumns.size() + state.snowColumns.size();
		Rain.columnsSeen += seen;
		if (Rain.active()) {
			state.rainColumns.clear();
			state.snowColumns.clear();
		} else Rain.columnsKept += seen;
	}
}
