package dev.candela.render;

import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.renderpearl.backend.vulkan.VulkanCommandEncoder;
import com.mojang.renderpearl.backend.vulkan.VulkanConst;
import com.mojang.renderpearl.backend.vulkan.VulkanGpuTexture;
import com.mojang.renderpearl.backend.vulkan.VulkanGpuTextureView;
import com.mojang.renderpearl.backend.vulkan.VulkanPhysicalDevice;
import dev.candela.Candela;
import dev.candela.FrameMode;
import dev.candela.Settings;
import dev.candela.gpu.GpuCapabilities;
import it.unimi.dsi.fastutil.ints.Int2IntArrayMap;
import it.unimi.dsi.fastutil.ints.Int2IntMap;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.util.Arrays;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.JNI;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkPresentInfoKHR;
import org.lwjgl.vulkan.VkQueue;
import org.lwjgl.vulkan.VkQueueFamilyProperties;
import org.lwjgl.vulkan.VkSwapchainCreateInfoKHR;

/** FSR replaces the window. DLSS-G uses a real swapchain and inserts presents on the graphics queue. */
public final class FrameGeneration {
	/** Family and index of the game's queue, then of three more for the library: compute, showing pictures and waiting for the window. */
	private static int @Nullable [] queues;
	private static FrameMode open = FrameMode.OFF;
	private static boolean fsrFailed, dlssFailed;
	/** For tests: pictures shown since the window was taken over, generated ones included. */
	public static long presents;

	private FrameGeneration() {
	}

	/** Asks for three queues more than the game uses, if the card has them. The library shows pictures from threads of its own. */
	public static Int2IntMap addQueues(Int2IntMap wanted, VulkanPhysicalDevice physicalDevice) {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			IntBuffer count = stack.callocInt(1);
			VK10.vkGetPhysicalDeviceQueueFamilyProperties(physicalDevice.vkPhysicalDevice(), count, null);
			VkQueueFamilyProperties.Buffer families = VkQueueFamilyProperties.calloc(count.get(0), stack);
			VK10.vkGetPhysicalDeviceQueueFamilyProperties(physicalDevice.vkPhysicalDevice(), count, families);
			Int2IntMap all = new Int2IntArrayMap(wanted);
			int[] found = new int[8];
			found[0] = physicalDevice.graphicsQueueFamilyAndIndex().leftInt();
			found[1] = physicalDevice.graphicsQueueFamilyAndIndex().rightInt();
			int next = 1;
			// The family that draws first, then any other that can compute.
			for (int pass = 0; pass < 2; pass++) {
				for (int family = 0; family < families.capacity(); family++) {
					if ((family == found[0]) != (pass == 0) || (families.get(family).queueFlags() & VK10.VK_QUEUE_COMPUTE_BIT) == 0) {
						continue;
					}
					while (next < 4 && all.get(family) < families.get(family).queueCount()) {
						found[next * 2] = family;
						found[next * 2 + 1] = all.get(family);
						all.put(family, all.get(family) + 1);
						next++;
					}
				}
			}
			if (next < 4) {
				return wanted;
			}
			queues = found;
			return all;
		}
	}

	public static boolean supported() {
		return fsrSupported() || maxDlss() >= 2;
	}

	static boolean fsrSupported() {
		return !HdrOutput.requested() && !fsrFailed && queues != null && (VendorUpscaler.available() & 4) != 0 && !Minecraft.getInstance().windowSurface().isDXGI();
	}

	static int maxDlss() {
		int max = VendorUpscaler.available() >>> 8;
		return !HdrOutput.requested() && !dlssFailed && max >= 2 && LowLatency.boostSupported() && !Minecraft.getInstance().windowSurface().isDXGI()
			&& GpuCapabilities.vulkanDevice().vkDevice().getCapabilities().VK_NV_present_metering ? max : 0;
	}

	public static List<FrameMode> modes() {
		int max = maxDlss();
		boolean fsr = fsrSupported();
		return Arrays.stream(FrameMode.values()).filter(m -> resolve(m, max, fsr) == m).toList();
	}

	static FrameMode resolve(FrameMode mode, int max, boolean fsr) {
		return (mode.dlss() && mode.multiplier > max) || (mode == FrameMode.FSR && !fsr) ? FrameMode.OFF : mode;
	}

	private static FrameMode wanted() {
		FrameMode mode = FramePacing.generation();
		if (!Settings.enabled || mode == FrameMode.AUTO || mode == FrameMode.OFF) {
			return FrameMode.OFF;
		}
		return resolve(mode, maxDlss(), fsrSupported());
	}

	public static boolean active() {
		return open != FrameMode.OFF;
	}

	public static boolean dlss() {
		return open.dlss();
	}

	public static boolean fsr() {
		return open == FrameMode.FSR;
	}

	public static boolean openingFsr() {
		return Minecraft.getInstance().windowSurface() != null && wanted() == FrameMode.FSR;
	}

	public static int multiplier() {
		return open.multiplier;
	}

	/** The window has to be set up again to change hands. */
	public static boolean outdated() {
		return wanted() != open;
	}

	/** The new swapchain, or 0 to let the game make its own. */
	public static long open(VkSwapchainCreateInfoKHR info) {
		// The window is first set up before there is a device to ask.
		if (Minecraft.getInstance().windowSurface() == null) {
			return 0L;
		}
		FrameMode requested = wanted();
		if (requested == FrameMode.OFF) {
			return 0L;
		}
		ByteBuffer data = MemoryUtil.memCalloc(56 + 32 + 8 + 512);
		try (MemoryStack stack = MemoryStack.stackPush()) {
			VendorUpscaler.device(data, stack);
			data.putLong(48, info.address());
			if (requested.dlss()) {
				data.putInt(56, GpuCapabilities.vulkanDevice().graphicsQueue().queueFamilyIndex());
				data.putInt(60, requested.multiplier);
			} else {
				for (int i = 0; i < 8; i++) {
					data.putInt(56 + i * 4, queues[i]);
				}
			}
			String function = requested.dlss() ? "candela_dlssg_open" : "candela_window_open";
			if (JNI.invokePI(MemoryUtil.memAddress(data), VendorUpscaler.function(function)) != 0) {
				Candela.LOGGER.error("{} is not available: {}", requested, MemoryUtil.memUTF8(MemoryUtil.memAddress(data) + 96));
				if (requested.dlss()) {
					dlssFailed = true;
				} else {
					fsrFailed = true;
				}
				return 0L;
			}
			open = requested;
			presents = 0L;
			Candela.LOGGER.info("Frame generation on: {}", open);
			return data.getLong(88);
		} finally {
			MemoryUtil.memFree(data);
		}
	}

	public static void close() {
		JNI.invokePI(0L, VendorUpscaler.function(dlss() ? "candela_dlssg_close" : "candela_window_close"));
		open = FrameMode.OFF;
		Candela.LOGGER.info("Frame generation off");
	}

	private static int call(String name, long swapchain, long timeout, long semaphore, long fence, long queue, long count, long images, long index, long present) {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			LongBuffer data = stack.longs(swapchain, timeout, semaphore, fence, queue, count, images, index, present, 0L, 0L);
			int result = JNI.invokePI(MemoryUtil.memAddress(data), VendorUpscaler.function(name));
			if (present != 0L) {
				presents = data.get(9);
				if (data.get(10) != 0) {
					Candela.LOGGER.error("DLSS frame generation failed: 0x{}", Long.toHexString(data.get(10)));
					dlssFailed = true;
				}
			}
			return result;
		}
	}

	public static int images(long swapchain, IntBuffer count, @Nullable LongBuffer images) {
		return call("candela_window_images", swapchain, 0L, 0L, 0L, 0L, MemoryUtil.memAddress(count), MemoryUtil.memAddressSafe(images), 0L, 0L);
	}

	public static int acquire(long swapchain, long timeout, long semaphore, long fence, IntBuffer index) {
		return call("candela_window_acquire", swapchain, timeout, semaphore, fence, 0L, 0L, 0L, MemoryUtil.memAddress(index), 0L);
	}

	public static int present(VkQueue queue, VkPresentInfoKHR info) {
		return call(dlss() ? "candela_dlssg_present" : "candela_window_present", 0L, 0L, 0L, 0L, queue.address(), 0L, 0L, 0L, info.address());
	}

	/** Pictures are the way up the window has them, which is upside down for the game. */
	static void prepare(GpuTextureView depth, GpuTextureView motion, GpuTextureView world, float jitterX, float jitterY, float milliseconds,
			float fov, boolean reset, Vec3 camera, Matrix4fc view, Matrix4fc projection, Matrix4fc toPrevious) {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			ByteBuffer data = stack.calloc(400);
			data.putLong(8, ((VulkanGpuTexture) depth.texture()).vkImage()).putLong(16, ((VulkanGpuTexture) motion.texture()).vkImage())
				.putLong(24, ((VulkanGpuTexture) world.texture()).vkImage()).putInt(32, depth.getWidth(0)).putInt(36, depth.getHeight(0)).putInt(40, world.getWidth(0)).putInt(44, world.getHeight(0))
				.putInt(48, VulkanConst.toVk(world.texture().getFormat())).putInt(52, reset ? 1 : 0).putFloat(56, jitterX).putFloat(60, jitterY).putFloat(64, milliseconds).putFloat(68, fov);
			data.putFloat(72, (float) camera.x).putFloat(76, (float) camera.y).putFloat(80, (float) camera.z);
			// The rows of the view matrix are the camera's right, up and backwards.
			data.putFloat(84, view.m01()).putFloat(88, view.m11()).putFloat(92, view.m21());
			data.putFloat(96, view.m00()).putFloat(100, view.m10()).putFloat(104, view.m20());
			data.putFloat(108, -view.m02()).putFloat(112, -view.m12()).putFloat(116, -view.m22());
			if (dlss()) {
				data.putLong(120, ((VulkanGpuTextureView) depth).vkImageView()).putLong(128, ((VulkanGpuTextureView) motion).vkImageView())
					.putLong(136, ((VulkanGpuTextureView) world).vkImageView());
				projection.get(144, data);
				projection.invert(new Matrix4f()).get(208, data);
				toPrevious.get(272, data);
				toPrevious.invert(new Matrix4f()).get(336, data);
				// NGX needs the finished backbuffer. Save the guides until the present call.
				JNI.invokePI(MemoryUtil.memAddress(data), VendorUpscaler.function("candela_dlssg_frame"));
				return;
			}
			VulkanCommandEncoder encoder = GpuCapabilities.vulkanDevice().createCommandEncoder();
			VkCommandBuffer commands = encoder.allocateAndBeginTransientCommandBuffer();
			VulkanCommandEncoder.memoryBarrier(commands, stack);
			data.putLong(0, commands.address());
			int result = JNI.invokePI(MemoryUtil.memAddress(data), VendorUpscaler.function("candela_frame"));
			VulkanCommandEncoder.memoryBarrier(commands, stack);
			VK10.vkEndCommandBuffer(commands);
			encoder.execute(commands);
			if (result != 0) {
				Candela.LOGGER.error("Frame generation stopped working: {}", result);
				fsrFailed = true;
			}
		}
	}
}
