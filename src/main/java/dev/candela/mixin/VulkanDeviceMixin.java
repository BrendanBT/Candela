package dev.candela.mixin;

import com.mojang.renderpearl.backend.vulkan.VulkanDevice;
import dev.candela.render.VendorUpscaler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(VulkanDevice.class)
abstract class VulkanDeviceMixin {
	/** The vendors' libraries crash if the device disappears under them. */
	@Inject(method = "close", at = @At("HEAD"))
	private void candela$shutDown(CallbackInfo ci) {
		VendorUpscaler.shutDown((VulkanDevice) (Object) this);
	}
}
