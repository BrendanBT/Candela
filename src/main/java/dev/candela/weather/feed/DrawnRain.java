package dev.candela.weather.feed;

import dev.candela.weather.server.RainGrid;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.player.Player;

/**
 * The rain and thunder that are drawn and heard where Candela decides: the client level answers these, so sky, fog,
 * light, clouds, rain and sound all follow how hard it rains here and not the game's on and off switch. Client thread.
 */
public final class DrawnRain {
	/** The rain at a place that already looks like the game's full rain. */
	private static final double FULL = 0.8;
	/** The most a level moves in a tick: ten seconds from dry to full. */
	private static final float STEP = 0.005F;

	private static ClientLevel world;
	private static float rain, thunder, oldRain, oldThunder;
	private static int jumps;

	private DrawnRain() {
	}

	/** Whether this level's rain is drawn from here. */
	public static boolean rules(Object level) {
		return level == world;
	}

	public static float rain(float partial) {
		return oldRain + (rain - oldRain) * partial;
	}

	public static float thunder(float partial) {
		return oldThunder + (thunder - oldThunder) * partial;
	}

	/** The drawn level for a rain or thunder of the simulation: about a quarter at 0.2, full from 0.8. */
	public static float level(double strength) {
		return (float) Math.clamp(strength / FULL, 0, 1);
	}

	static void stop() {
		world = null;
	}

	/** While the grid's cells are on their way the last levels stay. */
	static void tick(ClientLevel level, Player player) {
		boolean ready = RainGrid.INSTANCE.active();
		if (!ready && world != level) return;
		oldRain = rain;
		oldThunder = thunder;
		if (!ready) return;
		float toRain = level(RainGrid.INSTANCE.rain(player.getX(), player.getZ()));
		float toThunder = Math.min(toRain, level(RainGrid.INSTANCE.thunder(player.getX(), player.getZ())));
		if (world != level || jumps != RainGrid.INSTANCE.jumps()) {
			world = level;
			jumps = RainGrid.INSTANCE.jumps();
			oldRain = rain = toRain;
			oldThunder = thunder = toThunder;
			return;
		}
		rain += Math.clamp(toRain - rain, -STEP, STEP);
		thunder += Math.clamp(toThunder - thunder, -STEP, STEP);
	}
}
