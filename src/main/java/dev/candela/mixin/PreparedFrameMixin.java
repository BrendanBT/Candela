package dev.candela.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.candela.render.WaterPass;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(targets = "net.minecraft.client.renderer.feature.FeatureRenderDispatcher$PreparedFrame")
abstract class PreparedFrameMixin {
	/** The game only uses its water mask when a boat needs it. Candela also needs it to leave out the game's water. */
	@ModifyReturnValue(method = "hasAnyWaterMask", at = @At("RETURN"))
	private boolean candela$useWaterMask(boolean needed) {
		return needed || WaterPass.wanted();
	}
}
