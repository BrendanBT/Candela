package dev.candela.render;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.candela.Candela;
import dev.candela.Settings;
import net.minecraft.client.Minecraft;
import org.lwjgl.sdl.SDLProperties;
import org.lwjgl.sdl.SDLVideo;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.EXTHdrMetadata;
import org.lwjgl.vulkan.EXTSwapchainColorspace;
import org.lwjgl.vulkan.KHRSurface;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkFormatProperties;
import org.lwjgl.vulkan.VkHdrMetadataEXT;
import org.lwjgl.vulkan.VkSurfaceFormatKHR;
import org.lwjgl.vulkan.VkSwapchainCreateInfoKHR;

/** Only encode PQ for a successfully created HDR10 surface on the active HDR desktop. */
public final class HdrOutput {
	private static final int PQ = EXTSwapchainColorspace.VK_COLOR_SPACE_HDR10_ST2084_EXT;
	private static int format, lastPeak;
	private static VkDevice device;
	private static long chain;
	private static boolean display;
	private static long nextProbe;
	private static GpuTextureView radiance;

	private HdrOutput() {}

	private static boolean desktopHdr() {
		var client = Minecraft.getInstance();
		if (client == null || client.getWindow() == null) return false;
		long window = client.getWindow().handle();
		return window != 0 && SDLProperties.SDL_GetBooleanProperty(SDLVideo.SDL_GetWindowProperties(window),
			SDLVideo.SDL_PROP_WINDOW_HDR_ENABLED_BOOLEAN, false);
	}

	public static boolean available() {
		return format != 0 && display;
	}

	public static boolean requested() {
		return available() && Settings.enabled && Settings.hdr10;
	}

	public static boolean active() {
		return chain != 0;
	}

	public static boolean shouldOpen() {
		// The loading screen only has vanilla shaders. Keep its swapchain SDR until
		// the first resource load installs Candela's HDR10 shader and includes.
		return requested() && Minecraft.getInstance().isGameLoadFinished();
	}

	public static boolean outdated() {
		long now = System.nanoTime();
		if (now >= nextProbe) {
			nextProbe = now + 500_000_000L;
			boolean next = desktopHdr();
			if (next != display) {
				display = next;
				return true;
			}
		}
		return shouldOpen() != (chain != 0);
	}

	public static void probe(VkDevice vk, long surface, MemoryStack stack) {
		format = 0;
		display = desktopHdr();
		var gpu = vk.getPhysicalDevice();
		if (!gpu.getInstance().getCapabilities().VK_EXT_swapchain_colorspace) return;
		var count = stack.callocInt(1);
		if (KHRSurface.vkGetPhysicalDeviceSurfaceFormatsKHR(gpu, surface, count, null) != 0 || count.get(0) == 0) return;
		var list = VkSurfaceFormatKHR.calloc(count.get(0), stack);
		if (KHRSurface.vkGetPhysicalDeviceSurfaceFormatsKHR(gpu, surface, count, list) != 0) return;
		var properties = VkFormatProperties.calloc(stack);
		for (var pair : list) {
			int f = pair.format();
			if (pair.colorSpace() != PQ || (f != VK10.VK_FORMAT_A2B10G10R10_UNORM_PACK32 && f != VK10.VK_FORMAT_A2R10G10B10_UNORM_PACK32)) continue;
			VK10.vkGetPhysicalDeviceFormatProperties(gpu, f, properties);
			if ((properties.optimalTilingFeatures() & VK10.VK_FORMAT_FEATURE_BLIT_DST_BIT) != 0) {
				format = f;
				break;
			}
		}
	}

	public static void configure(VkSwapchainCreateInfoKHR info) {
		info.imageFormat(format).imageColorSpace(PQ);
	}

	public static void opened(VkDevice vk, long window) {
		device = vk;
		chain = window;
		lastPeak = 0;
		Candela.LOGGER.info("HDR10 output active, format {}", format);
	}

	public static void failed(int error) {
		format = 0;
		Candela.LOGGER.warn("HDR10 swapchain unavailable ({}), using SDR", error);
	}

	public static void closed() {
		if (chain != 0) PqPass.release();
		chain = 0;
		device = null;
		radiance = null;
	}

	/** The peak the display was last told, 0 for none yet. */
	public static int metadataPeak() {
		return chain == 0 ? 0 : lastPeak;
	}

	/** Asked for every frame, so the saved value returns however a calibration screen is left. */
	private static void metadata() {
		var preview = CalibrationPreview.current();
		int peak = preview == null ? Settings.peakNits : preview.metadataPeak();
		if (lastPeak == peak || !device.getCapabilities().VK_EXT_hdr_metadata) return;
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var data = VkHdrMetadataEXT.calloc(1, stack).sType$Default();
			data.displayPrimaryRed().set(0.708F, 0.292F);
			data.displayPrimaryGreen().set(0.170F, 0.797F);
			data.displayPrimaryBlue().set(0.131F, 0.046F);
			data.whitePoint().set(0.3127F, 0.3290F);
			data.maxLuminance(peak).minLuminance(0.0001F).maxContentLightLevel(peak);
			EXTHdrMetadata.vkSetHdrMetadataEXT(device, stack.longs(chain), data);
			lastPeak = peak;
		}
	}

	public static void begin() {
		radiance = null;
	}

	static void scene(GpuTextureView lit) {
		if (chain != 0) radiance = lit;
	}

	public static void beforeUi(RenderTarget target) {
		if (chain != 0 && radiance != null) PqPass.snapshot(target);
	}

	public static GpuTextureView encode(GpuTextureView frame) {
		if (chain == 0) return frame;
		metadata();
		return PqPass.encode(frame, radiance);
	}
}
