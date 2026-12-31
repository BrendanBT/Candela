package dev.candela.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.renderpearl.backend.vulkan.VulkanGpuSurface;
import dev.candela.render.FrameGeneration;
import dev.candela.render.LowLatency;
import dev.candela.render.HdrOutput;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkAllocationCallbacks;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkPresentInfoKHR;
import org.lwjgl.vulkan.VkQueue;
import org.lwjgl.vulkan.VkSwapchainCreateInfoKHR;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Frame generation puts a swapchain of its own in the place of the game's. */
@Mixin(VulkanGpuSurface.class)
abstract class VulkanGpuSurfaceMixin {
	@ModifyReturnValue(method = "isSuboptimal", at = @At("RETURN"))
	private boolean candela$changeHands(boolean suboptimal) {
		return suboptimal || HdrOutput.outdated() || FrameGeneration.outdated();
	}

	@WrapOperation(method = "configure", at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/KHRSwapchain;vkCreateSwapchainKHR(Lorg/lwjgl/vulkan/VkDevice;Lorg/lwjgl/vulkan/VkSwapchainCreateInfoKHR;Lorg/lwjgl/vulkan/VkAllocationCallbacks;Ljava/nio/LongBuffer;)I"))
	private int candela$create(VkDevice device, VkSwapchainCreateInfoKHR info, VkAllocationCallbacks allocator, LongBuffer swapchain, Operation<Integer> create) {
		long next = info.pNext();
		try (MemoryStack stack = MemoryStack.stackPush()) {
			HdrOutput.probe(device, info.surface(), stack);
			if (HdrOutput.shouldOpen()) {
				int format = info.imageFormat(), space = info.imageColorSpace();
				HdrOutput.configure(info);
				boolean latency = LowLatency.configure(device, info, stack);
				int result = create.call(device, info, allocator, swapchain);
				if (result != 0 && latency) {
					info.pNext(next);
					latency = false;
					result = create.call(device, info, allocator, swapchain);
				}
				if (result == 0) {
					HdrOutput.opened(device, swapchain.get(0));
					if (latency) LowLatency.opened(device, swapchain.get(0));
					return 0;
				}
				HdrOutput.failed(result);
				info.imageFormat(format).imageColorSpace(space).pNext(next);
			}
			// FidelityFX rejects a swapchain create chain containing NVIDIA's latency extension.
			long opened = FrameGeneration.openingFsr() ? FrameGeneration.open(info) : 0L;
			if (opened != 0L) {
				swapchain.put(0, opened);
				return 0;
			}
			boolean latency = LowLatency.configure(device, info, stack);
			opened = FrameGeneration.open(info);
			if (opened == 0L) {
				int result = create.call(device, info, allocator, swapchain);
				if (result != 0) {
					info.pNext(next);
					return latency ? create.call(device, info, allocator, swapchain) : result;
				}
			} else {
				swapchain.put(0, opened);
			}
			if (latency) {
				LowLatency.opened(device, swapchain.get(0));
			}
			return 0;
		} finally {
			info.pNext(next);
		}
	}

	@WrapOperation(method = "configure", at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/KHRSwapchain;vkGetSwapchainImagesKHR(Lorg/lwjgl/vulkan/VkDevice;JLjava/nio/IntBuffer;Ljava/nio/LongBuffer;)I"))
	private int candela$images(VkDevice device, long swapchain, IntBuffer count, LongBuffer images, Operation<Integer> get) {
		return FrameGeneration.fsr() ? FrameGeneration.images(swapchain, count, images) : get.call(device, swapchain, count, images);
	}

	@WrapOperation(method = "acquireNextTexture", at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/KHRSwapchain;vkAcquireNextImageKHR(Lorg/lwjgl/vulkan/VkDevice;JJJJLjava/nio/IntBuffer;)I"))
	private int candela$acquire(VkDevice device, long swapchain, long timeout, long semaphore, long fence, IntBuffer index, Operation<Integer> acquire) {
		return FrameGeneration.fsr() ? FrameGeneration.acquire(swapchain, timeout, semaphore, fence, index) : acquire.call(device, swapchain, timeout, semaphore, fence, index);
	}

	@WrapOperation(method = "present", at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/KHRSwapchain;vkQueuePresentKHR(Lorg/lwjgl/vulkan/VkQueue;Lorg/lwjgl/vulkan/VkPresentInfoKHR;)I"))
	private int candela$present(VkQueue queue, VkPresentInfoKHR info, Operation<Integer> present) {
		long next = info.pNext();
		try (MemoryStack stack = MemoryStack.stackPush()) {
			LowLatency.presenting(info, stack);
			return FrameGeneration.active() ? FrameGeneration.present(queue, info) : present.call(queue, info);
		} finally {
			info.pNext(next);
			LowLatency.presented();
		}
	}

	@WrapOperation(method = "destroySwapchain", at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/KHRSwapchain;vkDestroySwapchainKHR(Lorg/lwjgl/vulkan/VkDevice;JLorg/lwjgl/vulkan/VkAllocationCallbacks;)V"))
	private void candela$destroy(VkDevice device, long swapchain, VkAllocationCallbacks allocator, Operation<Void> destroy) {
		LowLatency.close();
		HdrOutput.closed();
		if (FrameGeneration.active()) {
			FrameGeneration.close();
		} else {
			destroy.call(device, swapchain, allocator);
		}
	}
}
