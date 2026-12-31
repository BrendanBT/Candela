package dev.candela.debug;

import dev.candela.weather.cloud.SpanClouds;
import dev.candela.weather.cloud.SpanSky;
import dev.candela.weather.span.SpanMap;
import java.util.ArrayDeque;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import org.jspecify.annotations.Nullable;

/** How many cloud keyframes arrive in a minute of play, counted whether the screen is up or not. Client thread. */
public final class KeyframeRate {
	private static final long MINUTE = 60_000_000_000L, ENOUGH = 8_000_000_000L, NONE = Long.MIN_VALUE;
	/** Nanoseconds of play at each new map of the last minute. */
	private static final ArrayDeque<Long> stamps = new ArrayDeque<>();
	private static @Nullable ClientLevel seen;
	private static long played, last, lastMap = NONE;
	private static boolean wasPlaying;

	private KeyframeRate() {
	}

	static void tick(Minecraft client) {
		ClientLevel level = client.level;
		if (level != seen) {
			seen = level;
			stamps.clear();
			played = 0;
			lastMap = NONE;
			wasPlaying = false;
		}
		long now = System.nanoTime();
		boolean playing = level != null && !client.isPaused() && SpanClouds.active();
		if (playing && wasPlaying) played += now - last;
		last = now;
		wasPlaying = playing;
		if (!SpanClouds.active()) {
			lastMap = NONE;
		} else {
			SpanMap map = SpanSky.latest();
			if (map != null && map.time() != lastMap) {
				if (lastMap != NONE) stamps.add(played);
				lastMap = map.time();
			}
		}
		while (!stamps.isEmpty() && stamps.peekFirst() < played - MINUTE) stamps.removeFirst();
	}

	/** Over the last minute, or what the time so far comes to; -1 while there is too little to say. */
	public static int perMinute() {
		if (played >= MINUTE) return stamps.size();
		int n = stamps.size();
		if (n < 2 || stamps.peekLast() - stamps.peekFirst() < ENOUGH) return -1;
		return (int) Math.round((n - 1) * (double) MINUTE / (stamps.peekLast() - stamps.peekFirst()));
	}

	public static boolean soFar() {
		return played < MINUTE;
	}
}
