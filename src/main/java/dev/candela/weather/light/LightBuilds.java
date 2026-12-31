package dev.candela.weather.light;

import dev.candela.Candela;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import org.jspecify.annotations.Nullable;

/**
 * Keeps the three keyframes of one size coming: asks the worker for the next, hands its levels out a few at a time for
 * upload, and tells {@link LightFrames}. Call from one thread.
 */
public final class LightBuilds {
	/** Ticks between keyframes. */
	public static final double INTERVAL = 100;

	/** Takes one level of a slot's texture. */
	public interface Upload {
		void level(int slot, LightVolume from, int level);
	}

	private final LightFrames frames = new LightFrames();
	private final SunClock clock = new SunClock();
	private final LightVolume[] volumes = new LightVolume[LightFrames.SLOTS];
	private final LightVolumeBuilder builder;
	private final int perCall;
	private @Nullable CompletableFuture<Void> job;
	private int slot, uploaded;
	private double keyTime;
	private boolean hurry, discard;
	private volatile double milliseconds;

	public LightBuilds(LightGrid grid) {
		builder = new LightVolumeBuilder(grid);
		for (int i = 0; i < volumes.length; i++) volumes[i] = new LightVolume(grid);
		// About half a megabyte a call at the most.
		perCall = Math.max(1, (1 << 19) / grid.slice());
	}

	public LightFrames frames() {
		return frames;
	}

	public LightVolume volume(int slot) {
		return volumes[slot];
	}

	/** How long the last keyframe took on the worker. */
	public double buildMilliseconds() {
		return milliseconds;
	}

	/**
	 * Once a frame.
	 *
	 * @param now   game time with the part tick, in ticks
	 * @param angle the sun angle in radians
	 * @param spans the latest cloud map, or null while there is none
	 */
	public void update(double now, double angle, @Nullable SpanSource spans, double x, double z, Executor worker, Upload upload) {
		if (clock.observe(now, angle)) {
			frames.jump(now);
			hurry = true;
			discard = job != null;
		}
		collect(upload);
		frames.advance(now);
		if (job != null || spans == null || frames.free() < 0) return;
		slot = frames.free();
		uploaded = 0;
		keyTime = !frames.shown() ? now : hurry ? now + LightFrames.SHORTEST : Math.max(frames.end(), now) + INTERVAL;
		hurry = false;
		LightSun sun = LightSun.of(clock.at(keyTime));
		LightVolume out = volumes[slot];
		job = CompletableFuture.runAsync(() -> {
			long start = System.nanoTime();
			builder.build(spans, x, z, sun, out);
			milliseconds = (System.nanoTime() - start) / 1.0e6;
		}, worker);
	}

	private void collect(Upload upload) {
		if (job == null || !job.isDone()) return;
		try {
			job.join();
		} catch (CompletionException e) {
			Candela.LOGGER.warn("Cloud light volume failed", e.getCause());
			job = null;
			return;
		}
		if (discard) {
			discard = false;
			job = null;
			return;
		}
		int levels = builder.grid().levels();
		for (int i = 0; i < perCall && uploaded < levels; i++) upload.level(slot, volumes[slot], uploaded++);
		if (uploaded < levels) return;
		frames.ready(slot, keyTime);
		job = null;
	}
}
