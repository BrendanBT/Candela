package dev.candela.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.renderpearl.backend.vulkan.VulkanBackend;
import com.mojang.renderpearl.backend.vulkan.VulkanPhysicalDevice;
import dev.candela.render.FrameGeneration;
import it.unimi.dsi.fastutil.ints.Int2IntMap;
import org.lwjgl.util.vma.Vma;
import org.lwjgl.util.vma.VmaAllocatorCreateInfo;
import org.lwjgl.vulkan.VkDevice;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Acceleration structures need buffer device addresses, which the allocator must be told about up front. */
@Mixin(VulkanBackend.class)
abstract class VulkanBackendMixin {
	@ModifyExpressionValue(
		method = "createVma",
		at = @At(value = "INVOKE", target = "Lorg/lwjgl/util/vma/VmaAllocatorCreateInfo;calloc(Lorg/lwjgl/system/MemoryStack;)Lorg/lwjgl/util/vma/VmaAllocatorCreateInfo;")
	)
	private static VmaAllocatorCreateInfo candela$enableDeviceAddress(VmaAllocatorCreateInfo info, @Local(argsOnly = true) VkDevice device) {
		// The extension is only ever enabled together with bufferDeviceAddress (see RayTracingFeatures).
		return device.getCapabilities().VK_KHR_acceleration_structure
			? info.flags(info.flags() | Vma.VMA_ALLOCATOR_CREATE_BUFFER_DEVICE_ADDRESS_BIT)
			: info;
	}

	@ModifyExpressionValue(
		method = "createDevice(Lcom/mojang/renderpearl/backend/vulkan/init/FeatureSet;Lcom/mojang/renderpearl/backend/vulkan/VulkanPhysicalDevice;)Lorg/lwjgl/vulkan/VkDevice;",
		at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/backend/vulkan/VulkanPhysicalDevice;queueFamilyCreateInfoMap()Lit/unimi/dsi/fastutil/ints/Int2IntMap;")
	)
	private static Int2IntMap candela$addQueues(Int2IntMap queues, @Local(argsOnly = true) VulkanPhysicalDevice physicalDevice) {
		return FrameGeneration.addQueues(queues, physicalDevice);
	}
}
