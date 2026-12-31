package dev.candela.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.candela.Settings;
import net.minecraft.client.Camera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Camera.class)
abstract class CameraMixin {
	/** Depth is a reversed 32-bit float, so a further far plane costs no precision. */
	@ModifyExpressionValue(method = "update", at = @At(value = "INVOKE", target = "Ljava/lang/Math;max(FF)F", ordinal = 0))
	private float candela$seeFurther(float depthFar) {
		return Math.max(depthFar, Settings.distantChunks() * 16 * 1.5F);
	}
}
