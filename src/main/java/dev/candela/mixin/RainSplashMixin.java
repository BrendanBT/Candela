package dev.candela.mixin;

import dev.candela.weather.rain.Rain;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Holds back the game's blue splashes only: its smoke over lava and its rain sounds stay. */
@Mixin(ClientLevel.class)
abstract class RainSplashMixin {
	@Redirect(method = "tickWeatherEffects", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/multiplayer/ClientLevel;addParticle(Lnet/minecraft/core/particles/ParticleOptions;DDDDDD)V"))
	private void candela$splash(ClientLevel level, ParticleOptions particle, double x, double y, double z, double dx, double dy, double dz) {
		if (particle == ParticleTypes.RAIN) {
			if (Rain.active()) {
				Rain.splashesHeld++;
				return;
			}
			Rain.splashesKept++;
		}
		level.addParticle(particle, x, y, z, dx, dy, dz);
	}
}
