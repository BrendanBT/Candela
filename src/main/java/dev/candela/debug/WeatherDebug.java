package dev.candela.debug;

import com.mojang.blaze3d.platform.InputConstants;
import dev.candela.Candela;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

/** The two weather views and their keys. Both only read; off, they cost nothing. */
public final class WeatherDebug {
	private static boolean screen;
	private static int ticks;
	/** Client thread time of the views, for the tests. */
	public static long spentNanos;
	public static int frames;
	/** The longest time between two frames, and in the views themselves, since a test last cleared them. */
	public static long worstFrame, worstOwn;
	private static long lastFrame;

	private WeatherDebug() {
	}

	/** Whether the debug screen is turned on. */
	public static boolean on() {
		return screen;
	}

	public static void register() {
		KeyMapping panel = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.candela.debug_screen", InputConstants.KEY_F8, KeyMapping.Category.MISC));
		KeyMapping motion = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.candela.weather_motion", InputConstants.KEY_F7, KeyMapping.Category.MISC));
		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			KeyframeRate.tick(client);
			while (panel.consumeClick()) {
				screen = !screen;
				ticks = 0;
				if (screen) DebugText.opened();
			}
			while (motion.consumeClick()) MotionView.next();
			WindMarks.tick(client, screen);
			if (client.level == null) MotionView.clear();
			else if (screen && (ticks++ % 10 == 0 || DebugText.stale())) DebugText.refresh();
		});
		HudElementRegistry.addLast(Candela.id("weather_debug"), graphics -> {
			Minecraft client = Minecraft.getInstance();
			long start = System.nanoTime();
			if (lastFrame != 0) worstFrame = Math.max(worstFrame, start - lastFrame);
			lastFrame = start;
			DebugText.hide();
			if (client.level == null || client.player == null || client.gui.hud.isHidden() || !screen && MotionView.mode() == 0) return;
			int left = MotionView.mode() == 0 ? graphics.guiWidth() : MotionView.draw(graphics);
			if (screen) DebugText.draw(graphics, left);
			long own = System.nanoTime() - start;
			spentNanos += own;
			worstOwn = Math.max(worstOwn, own);
			frames++;
		});
	}
}
