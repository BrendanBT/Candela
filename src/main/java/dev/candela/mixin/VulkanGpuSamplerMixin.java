package dev.candela.mixin;

import com.mojang.renderpearl.backend.vulkan.VulkanGpuSampler;
import dev.candela.render.Upscaler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(VulkanGpuSampler.class)
abstract class VulkanGpuSamplerMixin {
	/** A smaller picture would pick blurrier textures. The upscaler can only bring back detail that was drawn. */
	@ModifyArg(method = "<init>", at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/VkSamplerCreateInfo;mipLodBias(F)Lorg/lwjgl/vulkan/VkSamplerCreateInfo;"))
	private float candela$sharperTerrain(float bias) {
		return bias + Upscaler.textureBias();
	}
}
