package dev.candela.mixin;

import dev.candela.weather.local.ParticleWind;
import net.minecraft.client.particle.Particle;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Smoke, ash and falling leaves drift with the local wind. */
@Mixin(Particle.class)
abstract class ParticleWindMixin {
	@Shadow
	protected double x;
	@Shadow
	protected double y;
	@Shadow
	protected double z;

	@ModifyVariable(method = "move", at = @At("HEAD"), argsOnly = true, ordinal = 0, require = 0)
	private double candela$windX(double step) {
		return step + ParticleWind.stepX((Particle) (Object) this, this.x, this.y, this.z);
	}

	@ModifyVariable(method = "move", at = @At("HEAD"), argsOnly = true, ordinal = 2, require = 0)
	private double candela$windZ(double step) {
		return step + ParticleWind.stepZ((Particle) (Object) this, this.x, this.y, this.z);
	}
}
