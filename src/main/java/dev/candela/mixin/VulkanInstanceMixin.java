package dev.candela.mixin;

import com.mojang.renderpearl.backend.vulkan.VulkanInstance;
import java.util.Set;
import org.lwjgl.vulkan.EXTSwapchainColorspace;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(VulkanInstance.class)
abstract class VulkanInstanceMixin {
	@Shadow @Final private Set<String> enabledExtensions;

	@Inject(method = "getSupportedInstanceExtensions", at = @At("RETURN"))
	private void candela$colorSpace(CallbackInfoReturnable<Set<String>> cir) {
		String extension = EXTSwapchainColorspace.VK_EXT_SWAPCHAIN_COLOR_SPACE_EXTENSION_NAME;
		if (cir.getReturnValue().contains(extension)) enabledExtensions.add(extension);
	}
}
