package dev.candela.mixin;

import dev.candela.render.FramePacing;
import net.minecraft.client.FramerateLimiter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Skips vanilla's post-present sleep when FramePacing has already paced the frame before input polling. */
@Mixin(FramerateLimiter.class)
abstract class FramerateLimiterMixin {
	@Inject(method = "limitDisplayFPS", at = @At("HEAD"), cancellable = true)
	private static void candela$skipDoubleLimit(int fpsLimit, CallbackInfo ci) {
		if (FramePacing.consumeLimiterOverride()) {
			ci.cancel();
		}
	}
}
