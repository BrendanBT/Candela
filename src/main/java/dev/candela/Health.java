package dev.candela;

import dev.candela.gpu.GpuCapabilities;

/** Whether Candela works, so whether the game's Video Settings button may open our menu instead of its own screen. */
public final class Health {
	private static boolean healthy;
	private static boolean broken;

	private Health() {
	}

	/** Setup went through. */
	public static void ready() {
		healthy = true;
		broken = false;
	}

	/** Drawing failed. The lighting stays off from here on, and the game's own screen is back. */
	public static void failed(RuntimeException error) {
		Candela.LOGGER.error("Candela could not draw, its lighting is off until the game restarts", error);
		healthy = false;
		broken = true;
	}

	public static boolean broken() {
		return broken;
	}

	/** True when Video Settings should open Candela's menu: switched on, working and on Vulkan. */
	public static boolean opensOurs() {
		return Settings.enabled && healthy && GpuCapabilities.vulkanDevice() != null;
	}
}
