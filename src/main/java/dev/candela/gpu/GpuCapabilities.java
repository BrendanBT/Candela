package dev.candela.gpu;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.device.DeviceInfo;
import com.mojang.renderpearl.api.device.DeviceType;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.backend.vulkan.VulkanDevice;
import com.mojang.renderpearl.frontend.FrontendGpuDevice;
import dev.candela.mixin.FrontendGpuDeviceAccessor;
import dev.candela.Quality;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK11;
import org.lwjgl.vulkan.VK12;
import org.lwjgl.vulkan.VkPhysicalDeviceDriverProperties;
import org.lwjgl.vulkan.VkPhysicalDeviceMemoryProperties;
import org.lwjgl.vulkan.VkPhysicalDeviceProperties2;

public record GpuCapabilities(String name, String backend, boolean discrete, long vramBytes, boolean rayTracing, LightingTier recommendedTier) {
	public static GpuCapabilities detect() {
		DeviceInfo info = RenderSystem.getDevice().getDeviceInfo();
		VulkanDevice vulkan = vulkanDevice();
		boolean discrete = info.type() == DeviceType.DISCRETE;
		boolean rayTracing = vulkan != null && vulkan.vkDevice().getCapabilities().VK_KHR_ray_query;
		long vram = vulkan != null ? deviceLocalBytes(vulkan) : 0L;
		return new GpuCapabilities(info.name(), info.backendName(), discrete, vram, rayTracing, LightingTier.recommend(rayTracing, discrete, vram));
	}

	/** The Vulkan ids of the card and its driver; all 0 when the game is not on Vulkan. */
	public record Identity(int vendor, int device, int driver) {
	}

	public static DeviceType deviceType() {
		return RenderSystem.getDevice().getDeviceInfo().type();
	}

	public static Identity identity() {
		VulkanDevice device = vulkanDevice();
		if (device == null) {
			return new Identity(0, 0, 0);
		}
		try (MemoryStack stack = MemoryStack.stackPush()) {
			VkPhysicalDeviceDriverProperties driver = VkPhysicalDeviceDriverProperties.calloc(stack).sType(VK12.VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DRIVER_PROPERTIES);
			VkPhysicalDeviceProperties2 properties = VkPhysicalDeviceProperties2.calloc(stack).sType(VK11.VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2).pNext(driver);
			VK11.vkGetPhysicalDeviceProperties2(device.vkDevice().getPhysicalDevice(), properties);
			return new Identity(properties.properties().vendorID(), properties.properties().deviceID(), driver.driverID());
		}
	}

	/** A starting point only. The volumetric passes themselves don't require hardware ray tracing. */
	public Quality volumetricQuality() {
		if (!discrete) {
			return Quality.LOW;
		}
		if (recommendedTier == LightingTier.PATH_TRACED) {
			return Quality.ULTRA;
		}
		return vramBytes >= (6L << 30) ? Quality.HIGH : Quality.MEDIUM;
	}

	/** The game's own Vulkan device, or null when it is running on OpenGL. */
	public static @Nullable VulkanDevice vulkanDevice() {
		GpuDevice device = RenderSystem.getDevice();
		return device instanceof FrontendGpuDevice frontend
			&& ((FrontendGpuDeviceAccessor) frontend).candela$backend() instanceof VulkanDevice vulkan ? vulkan : null;
	}

	private static long deviceLocalBytes(VulkanDevice device) {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			VkPhysicalDeviceMemoryProperties memory = VkPhysicalDeviceMemoryProperties.calloc(stack);
			VK10.vkGetPhysicalDeviceMemoryProperties(device.vkDevice().getPhysicalDevice(), memory);
			long largest = 0L;
			for (int i = 0; i < memory.memoryHeapCount(); i++) {
				if ((memory.memoryHeaps(i).flags() & VK10.VK_MEMORY_HEAP_DEVICE_LOCAL_BIT) != 0) {
					largest = Math.max(largest, memory.memoryHeaps(i).size());
				}
			}
			return largest;
		}
	}
}
