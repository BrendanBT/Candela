package dev.candela.weather;

import dev.candela.Candela;
import net.minecraft.util.Util;
import org.jspecify.annotations.Nullable;

/** Builds keyframes off the main thread, one at a time. Methods are for the main thread. */
final class WeatherWorker {
	record Result(int generation, WeatherMap map) {
	}

	private volatile @Nullable Result done;
	private volatile boolean busy;
	private volatile long lastNanos;
	private int generation;
	private boolean failed;

	/** Whether a new job may start: nothing running and the last result collected. */
	boolean idle() {
		return !busy && done == null;
	}

	void request(long seed, WindModel wind, ClimateSnapshot climate, long gameTime, long dayTime, float rain, float thunder,
			int originX, int originZ) {
		if (!idle()) return;
		busy = true;
		int job = generation;
		Util.backgroundExecutor().execute(() -> {
			try {
				long start = System.nanoTime();
				WeatherMap map = WeatherMap.build(seed, wind, climate, gameTime, dayTime, rain, thunder, originX, originZ);
				lastNanos = System.nanoTime() - start;
				done = new Result(job, map);
			} catch (RuntimeException e) {
				if (!failed) {
					failed = true;
					Candela.LOGGER.warn("Weather map build failed", e);
				}
			} finally {
				busy = false;
			}
		});
	}

	/** The finished keyframe, once. Null while there is none, or when it belongs to a dropped level. */
	@Nullable WeatherMap poll() {
		// Read busy first: the job publishes before it stops being busy.
		if (busy) return null;
		Result result = done;
		if (result == null) return null;
		done = null;
		return result.generation == generation ? result.map : null;
	}

	/** Makes anything already running or waiting stale. */
	void drop() {
		generation++;
	}

	long lastNanos() {
		return lastNanos;
	}
}
