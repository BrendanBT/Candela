package dev.candela.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.candela.render.LightingRenderer;
import net.minecraft.client.renderer.fog.environment.AtmosphericFogEnvironment;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(AtmosphericFogEnvironment.class)
abstract class AtmosphericFogEnvironmentMixin {
	/** The game gives all fog one colour that depends on where the player looks. Our haze adds the sunrise per direction. */
	@ModifyExpressionValue(method = "getBaseColor", at = @At(value = "INVOKE", target = "Lorg/joml/Vector3fc;dot(FFF)F"))
	private float candela$steadyFogColor(float lookingAtTheSun) {
		return LightingRenderer.hazeOwnsSunrise() ? 0.0F : lookingAtTheSun;
	}
}
