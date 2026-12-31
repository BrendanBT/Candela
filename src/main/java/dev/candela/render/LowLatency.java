package dev.candela.render;

import static org.lwjgl.vulkan.NVLowLatency2.*;
import static org.lwjgl.vulkan.VK12.*;

import dev.candela.Candela;
import dev.candela.Settings;
import dev.candela.Settings.Latency;
import dev.candela.gpu.GpuCapabilities;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkLatencySleepInfoNV;
import org.lwjgl.vulkan.VkLatencySleepModeInfoNV;
import org.lwjgl.vulkan.VkPresentIdKHR;
import org.lwjgl.vulkan.VkPresentInfoKHR;
import org.lwjgl.vulkan.VkSemaphoreCreateInfo;
import org.lwjgl.vulkan.VkSemaphoreTypeCreateInfo;
import org.lwjgl.vulkan.VkSemaphoreWaitInfo;
import org.lwjgl.vulkan.VkSetLatencyMarkerInfoNV;
import org.lwjgl.vulkan.VkSwapchainCreateInfoKHR;
import org.lwjgl.vulkan.VkSwapchainLatencyCreateInfoNV;

/** Only real Vulkan swapchains may be passed to NV_low_latency2. FSR exposes a proxy instead. */
public final class LowLatency {
	private static VkDevice device;
	private static long swapchain, semaphore, frame;
	private static boolean failed, pendingStart, simulating, rendering;
	private static Latency applied = Latency.OFF;

	private LowLatency() {
	}

	public static boolean boostSupported() {
		var gpu = GpuCapabilities.vulkanDevice();
		return gpu != null && gpu.vkDevice().getCapabilities().VK_NV_low_latency2 && !failed;
	}

	public static boolean configure(VkDevice vk, VkSwapchainCreateInfoKHR info, MemoryStack stack) {
		if (failed || !vk.getCapabilities().VK_NV_low_latency2) {
			return false;
		}
		info.pNext(VkSwapchainLatencyCreateInfoNV.calloc(stack).sType$Default().latencyModeEnable(true).pNext(info.pNext()).address());
		return true;
	}

	public static void opened(VkDevice vk, long window) {
		device = vk;
		swapchain = window;
	}

	public static void close() {
		if (semaphore != 0) {
			vkDestroySemaphore(device, semaphore, null);
		}
		semaphore = swapchain = 0;
		pendingStart = simulating = rendering = false;
		applied = Latency.OFF;
		device = null;
	}

	/** Runs before FramePacing's deadline sleep. Returns a suggested lead wait in ns when uncapped on non-Reflex paths. */
	static long beforeSleep(boolean playing, boolean paced, long lastCpuNs, long lastGpuNs) {
		Latency mode = playing ? Settings.lowLatency : Latency.OFF;
		if (playing && FrameGeneration.dlss() && mode == Latency.OFF) {
			mode = Latency.ON;
		}
		pendingStart = false;
		if (swapchain == 0 || failed) {
			// Keep CPU and GPU overlapped; if uncapped and GPU-bound, add a gentle lead sleep instead of waitIdle().
			if (mode != Latency.OFF && !paced && lastGpuNs > lastCpuNs + 1_000_000L) {
				return Math.min(lastGpuNs - lastCpuNs - 750_000L, 12_000_000L);
			}
			return 0L;
		}
		try (MemoryStack stack = MemoryStack.stackPush()) {
			if (mode != applied) {
				var config = VkLatencySleepModeInfoNV.calloc(stack).sType$Default().lowLatencyMode(mode != Latency.OFF).lowLatencyBoost(mode == Latency.BOOST);
				if (!success(vkSetLatencySleepModeNV(device, swapchain, config))) {
					return 0L;
				}
				applied = mode;
				Candela.LOGGER.info("NVIDIA low latency {}", mode);
			}
			if (mode == Latency.OFF) {
				return 0L;
			}
			if (semaphore == 0) {
				var timeline = VkSemaphoreTypeCreateInfo.calloc(stack).sType$Default().semaphoreType(VK_SEMAPHORE_TYPE_TIMELINE);
				var handle = stack.callocLong(1);
				if (!success(vkCreateSemaphore(device, VkSemaphoreCreateInfo.calloc(stack).sType$Default().pNext(timeline.address()), null, handle))) {
					return 0L;
				}
				semaphore = handle.get(0);
			}
			var sleep = VkLatencySleepInfoNV.calloc(stack).sType$Default().signalSemaphore(semaphore).value(++frame);
			var wait = VkSemaphoreWaitInfo.calloc(stack).sType$Default().semaphoreCount(1).pSemaphores(stack.longs(semaphore)).pValues(stack.longs(frame));
			if (success(vkLatencySleepNV(device, swapchain, sleep)) && success(vkWaitSemaphores(device, wait, -1L))) {
				pendingStart = true;
			}
		}
		return 0L;
	}

	/** Stamps simulation start and input sampling right before pollEvents after any frame pacing sleep finishes. */
	static void beginSimulation() {
		if (pendingStart) {
			pendingStart = false;
			simulating = true;
			mark(VK_LATENCY_MARKER_SIMULATION_START_NV);
			mark(VK_LATENCY_MARKER_INPUT_SAMPLE_NV);
		}
	}

	private static boolean success(int result) {
		if (result != VK_SUCCESS) {
			Candela.LOGGER.warn("NVIDIA low latency returned {}, using the graphics queue instead", result);
			failed = true;
		}
		return !failed;
	}

	private static void mark(int marker) {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			vkSetLatencyMarkerNV(device, swapchain, VkSetLatencyMarkerInfoNV.calloc(stack).sType$Default().presentID(frame).marker(marker));
		}
	}

	public static void render() {
		if (simulating) {
			simulating = false;
			mark(VK_LATENCY_MARKER_SIMULATION_END_NV);
			mark(VK_LATENCY_MARKER_RENDERSUBMIT_START_NV);
			rendering = true;
		}
	}

	public static void presenting(VkPresentInfoKHR info, MemoryStack stack) {
		if (rendering) {
			mark(VK_LATENCY_MARKER_RENDERSUBMIT_END_NV);
			mark(VK_LATENCY_MARKER_PRESENT_START_NV);
			info.pNext(VkPresentIdKHR.calloc(stack).sType$Default().swapchainCount(1).pPresentIds(stack.longs(frame)).pNext(info.pNext()).address());
		}
	}

	public static void presented() {
		if (rendering) {
			mark(VK_LATENCY_MARKER_PRESENT_END_NV);
			rendering = false;
		}
	}
}
