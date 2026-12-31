package dev.candela.weather.rain;

import dev.candela.Feature;
import dev.candela.Settings;
import net.minecraft.core.BlockPos;
import org.jspecify.annotations.Nullable;

/** Whether our rain replaces the game's, plus counters and overrides the tests use. */
public final class Rain {
	/** Vanilla rain and snow columns seen, and kept, since the last reset. */
	public static int columnsSeen, columnsKept;
	/** Vanilla splash particles let through and held back. */
	public static int splashesKept, splashesHeld;
	/** Quads of ours in the last frame. */
	public static int quads;
	/** Falling drops and splash points asked for in the last frame. */
	public static int drops, splashPoints;
	/** Where the last frame stood on the scale from mist to thunderstorm. */
	public static float strength;
	/** The wind that carried the last frame's drops, in blocks per second. */
	public static float windX, windZ;
	/** The same for snow, how hard each gusts, and the middle speed rain falls at. */
	public static float snowX, snowZ, gust, snowGust, fall;
	/** How far each wind has carried the wave its gusts are, in radians. */
	public static float gustPhase, snowGustPhase;
	/** How far each wind has carried its drops, in blocks, wrapped. */
	public static double travelX, travelZ, snowTravelX, snowTravelZ;
	/** What the last frame's look under the roofs and its winds took on the client thread. */
	public static long scanNanos, airNanos;
	/** Tests only: fixed seconds (NaN is live), fixed wind, one column for all drops, no drops at all. */
	public static double testTime = Double.NaN;
	public static float @Nullable [] testWind;
	public static @Nullable BlockPos testColumn;
	public static boolean testHidden;

	private Rain() {
	}

	/** Off, precipitation off and density zero all leave the game's own rain. Sound and gameplay are always the game's. */
	public static boolean active() {
		return Settings.enabled && Feature.RAIN.on() && Settings.precipitation && Settings.particleDensity > 0;
	}

	public static void resetCounters() {
		columnsSeen = columnsKept = splashesKept = splashesHeld = 0;
	}
}
