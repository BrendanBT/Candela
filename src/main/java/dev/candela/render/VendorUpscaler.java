package dev.candela.render;

import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.renderpearl.backend.vulkan.VulkanCommandEncoder;
import com.mojang.renderpearl.backend.vulkan.VulkanConst;
import com.mojang.renderpearl.backend.vulkan.VulkanDevice;
import com.mojang.renderpearl.backend.vulkan.VulkanGpuTexture;
import com.mojang.renderpearl.backend.vulkan.VulkanGpuTextureView;
import dev.candela.Candela;
import dev.candela.UpscaleMethod;
import dev.candela.gpu.GpuCapabilities;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLConnection;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.fabricmc.loader.api.FabricLoader;
import org.joml.Matrix4fc;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.APIUtil;
import org.lwjgl.system.JNI;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.SharedLibrary;
import org.lwjgl.vulkan.VK;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDevice;

/** Hands a frame to DLSS, FSR or XeSS through native/bridge.cpp. Whatever goes wrong here, the built-in upscaler takes over. */
public final class VendorUpscaler {
	public static final int RAY_RECONSTRUCTION = 2;
	private static final List<String> FILES = List.of("candela_upscalers.dll", "nvngx_dlss.dll", "nvngx_dlssd.dll", "amd_fidelityfx_loader_vk.dll", "amd_fidelityfx_upscaler_vk.dll", "amd_fidelityfx_framegeneration_vk.dll",
		"libxess.dll", "nvngx_dlssg.dll");
	private static final int SETUP_SIZE = 1072;
	private static final int FRAME_SIZE = 904;
	private static int available = -1;
	private static @Nullable SharedLibrary library;
	private static @Nullable ByteBuffer folderName;
	private static final Map<String, Long> FUNCTIONS = new HashMap<>();
	private static long upscale;
	private static long release;
	private static boolean active;
	/** For tests: what the last upscaler said about itself. */
	public static String message = "";

	/** The pictures a frame consists of, all of the small size except the target. The last three are only for Ray Reconstruction. */
	record Frame(GpuTextureView color, GpuTextureView depth, GpuTextureView motion, GpuTextureView target, @Nullable GpuTextureView diffuse, @Nullable GpuTextureView specular,
		@Nullable GpuTextureView normals, float jitterX, float jitterY, float milliseconds, float fov, int quality, boolean reset, Matrix4fc view, Matrix4fc projection) {
	}

	private VendorUpscaler() {
	}

	public static boolean has(UpscaleMethod method) {
		return method == UpscaleMethod.BUILT_IN || (available() & method.bit) != 0;
	}

	/** Loads the libraries the first time. */
	public static int available() {
		if (available < 0) {
			available = 0;
			try {
				load();
			} catch (IOException | RuntimeException | UnsatisfiedLinkError e) {
				Candela.LOGGER.warn("DLSS, FSR and XeSS are not available", e);
			}
		}
		return available;
	}

	private static void load() throws IOException {
		VulkanDevice device = GpuCapabilities.vulkanDevice();
		if (device == null || !System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win") || !System.getProperty("os.arch").equals("amd64")
				|| VendorUpscaler.class.getResource("/natives/windows-x64/" + FILES.getFirst()) == null) {
			return;
		}
		Path folder = FabricLoader.getInstance().getGameDir().resolve("candela-natives").toAbsolutePath();
		Files.createDirectories(folder);
		for (String name : FILES) {
			var url = VendorUpscaler.class.getResource("/natives/windows-x64/" + name);
			if (url == null) {
				continue;
			}
			URLConnection file = url.openConnection();
			file.setUseCaches(false);
			Path to = folder.resolve(name);
			try (InputStream in = file.getInputStream()) {
				if (!Files.exists(to) || Files.size(to) != file.getContentLengthLong() || name.equals(FILES.getFirst())) {
					Files.copy(in, to, StandardCopyOption.REPLACE_EXISTING);
				}
			}
		}
		library = APIUtil.apiCreateLibrary(folder.resolve(FILES.getFirst()).toString());
		upscale = library.getFunctionAddress("candela_upscale");
		release = library.getFunctionAddress("candela_release");
		folderName = MemoryUtil.memUTF16(folder.toString());
		ByteBuffer setup = MemoryUtil.memCalloc(SETUP_SIZE);
		try (MemoryStack stack = MemoryStack.stackPush()) {
			device(setup, stack);
			JNI.invokePI(MemoryUtil.memAddress(setup), library.getFunctionAddress("candela_setup"));
			available = setup.getInt(48);
			Candela.LOGGER.info("DLSS frame generation maximum multiplier: {}", available >>> 8);
			Candela.LOGGER.info("Upscalers: DLSS {}, Ray Reconstruction {}, FSR {}, XeSS {}. {}", (available & 1) != 0, (available & 2) != 0, (available & 4) != 0, (available & 8) != 0,
				MemoryUtil.memUTF8(MemoryUtil.memAddress(setup) + 52));
		} finally {
			MemoryUtil.memFree(setup);
		}
	}

	public static void shutDown(VulkanDevice device) {
		if (library != null) {
			VK10.vkDeviceWaitIdle(device.vkDevice());
			JNI.invokePI(0L, function("candela_shutdown"));
			active = false;
			available = 0;
		}
	}

	static long function(String name) {
		return FUNCTIONS.computeIfAbsent(name, library::getFunctionAddress);
	}

	/** What every structure with a device in it starts with. */
	static void device(ByteBuffer data, MemoryStack stack) {
		VkDevice vk = GpuCapabilities.vulkanDevice().vkDevice();
		data.putLong(0, vk.getPhysicalDevice().getInstance().address()).putLong(8, vk.getPhysicalDevice().address()).putLong(16, vk.address())
			.putLong(24, VK.getFunctionProvider().getFunctionAddress("vkGetInstanceProcAddr"))
			.putLong(32, VK10.vkGetInstanceProcAddr(vk.getPhysicalDevice().getInstance(), stack.ASCII("vkGetDeviceProcAddr")))
			.putLong(40, MemoryUtil.memAddress(folderName));
	}

	/** False if this upscaler does not work after all. It is not offered again until the next start. */
	static boolean draw(int method, Frame frame) {
		ByteBuffer data = MemoryUtil.memCalloc(FRAME_SIZE);
		try {
			VulkanCommandEncoder encoder = GpuCapabilities.vulkanDevice().createCommandEncoder();
			int result = 1;
			for (int i = 0; i < 2 && result == 1; i++) {
				if (i == 1) {
					stop();
				}
				VkCommandBuffer commands = encoder.allocateAndBeginTransientCommandBuffer();
				try (MemoryStack stack = MemoryStack.stackPush()) {
					VulkanCommandEncoder.memoryBarrier(commands, stack);
				}
				boolean guided = method == RAY_RECONSTRUCTION;
				data.putLong(0, commands.address()).putInt(8, method).putInt(12, frame.reset ? 1 : 0).putInt(16, frame.quality).putInt(20, guided ? 1 : 0)
					.putFloat(24, frame.jitterX).putFloat(28, frame.jitterY).putFloat(32, frame.milliseconds).putFloat(36, frame.fov);
				put(data, 40, frame.color);
				put(data, 72, frame.depth);
				put(data, 104, frame.motion);
				put(data, 136, frame.target);
				if (guided) {
					put(data, 168, frame.diffuse);
					put(data, 200, frame.specular);
					put(data, 232, frame.normals);
				}
				frame.view.get(264, data);
				frame.projection.get(328, data);
				result = JNI.invokePI(MemoryUtil.memAddress(data), upscale);
				VK10.vkEndCommandBuffer(commands);
				encoder.execute(commands);
				active |= result != 1;
			}
			String said = MemoryUtil.memUTF8(MemoryUtil.memAddress(data) + 392);
			if (!said.isEmpty()) {
				message = said;
			}
			if (result != 0) {
				Candela.LOGGER.error("Upscaler {}{}. Using the built-in one instead", method, said);
				available &= ~method;
				return false;
			}
			if (!said.isEmpty()) {
				Candela.LOGGER.info("Upscaling with {}", said);
			}
			return true;
		} finally {
			MemoryUtil.memFree(data);
		}
	}

	/** Frees what the current upscaler holds. Loading it again takes a moment. */
	static void stop() {
		if (active) {
			active = false;
			VK10.vkDeviceWaitIdle(GpuCapabilities.vulkanDevice().vkDevice());
			JNI.invokePI(0L, release);
		}
	}

	private static void put(ByteBuffer data, int at, GpuTextureView view) {
		VulkanGpuTexture texture = (VulkanGpuTexture) view.texture();
		data.putLong(at, texture.vkImage()).putLong(at + 8, ((VulkanGpuTextureView) view).vkImageView()).putInt(at + 16, VulkanConst.toVk(texture.getFormat()))
			.putInt(at + 20, texture.getWidth(0)).putInt(at + 24, texture.getHeight(0));
	}
}
