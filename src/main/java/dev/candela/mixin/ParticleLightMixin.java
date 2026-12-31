package dev.candela.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.core.BlockPos;
import net.minecraft.util.LightCoordsUtil;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Flags particles that add their own light in bit 0 of the light coords, which is otherwise always clear. */
@Mixin(SingleQuadParticle.class)
abstract class ParticleLightMixin extends Particle {
	private ParticleLightMixin(ClientLevel level, double x, double y, double z) {
		super(level, x, y, z);
	}

	@ModifyExpressionValue(
		method = "extractRotatedQuad(Lnet/minecraft/client/renderer/state/level/QuadParticleRenderState;Lorg/joml/Quaternionf;FFFF)V",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/particle/SingleQuadParticle;getLightCoords(F)I"))
	private int candela$flagEmissive(int light) {
		int block = light & 0xFF;
		if (block == 0 || block >= 240) {
			return light;
		}
		BlockPos pos = BlockPos.containing(this.x, this.y, this.z);
		int base = this.level.hasChunkAt(pos) ? LightCoordsUtil.getLightCoords(this.level, pos) : LightCoordsUtil.FULL_SKY;
		return block > (base & 0xFF) ? light | 1 : light;
	}
}
