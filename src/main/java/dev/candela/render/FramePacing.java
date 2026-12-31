package dev.candela.render;

import com.mojang.blaze3d.systems.TimerQuery;
import dev.candela.Candela;
import dev.candela.FrameMode;
import dev.candela.Settings;
import dev.candela.Upscaling;
import dev.candela.perf.FrameTimes;
import java.util.concurrent.locks.LockSupport;
import net.minecraft.client.Minecraft;

/** Runs before event polling so input is sampled after the frame limiter has finished waiting. */
public final class FramePacing {
	private static final long SPIN_SAFETY_NS = 600_000L;
	private static final long MAX_OVERSHOOT_NS = 2_500_000L;

	private static final FrameFlow FLOW = new FrameFlow();
	private static boolean adaptive;
	private static FrameTarget target;
	private static long start, deadline;
	private static long averageOvershootNs;
	private static boolean worldDrawn;
	private static boolean limiterOwned;
	private static TimerQuery gpuQuery;
	private static boolean gpuRecording;
	private static long lastGpuNs;
	private static final long[] FRAME_INTERVALS = new long[1024];
	private static long frameIndex;
	private static long lastPeriod;

	private FramePacing() {
	}

	static Upscaling quality() {
		return target == null || Settings.targetFps == 0 ? Settings.upscaling() : target.quality;
	}

	static FrameMode generation() {
		return target != null && Settings.targetFps > 0 ? target.generation : Settings.frameGeneration;
	}

	static void world(boolean allowed) {
		worldDrawn = allowed;
	}

	public static boolean consumeLimiterOverride() {
		boolean owned = limiterOwned;
		limiterOwned = false;
		return owned;
	}

	public static void beginGpu() {
		if (!Settings.enabled || (Settings.targetFps <= 0 && Settings.lowLatency == Settings.Latency.OFF)) {
			if (gpuQuery != null && gpuQuery.getStatus() == TimerQuery.Status.NOT_RECORDING) {
				gpuQuery.close();
				gpuQuery = null;
				lastGpuNs = 0L;
			}
			gpuRecording = false;
			return;
		}
		if (gpuQuery == null) {
			gpuQuery = new TimerQuery();
		}
		if (gpuQuery.getStatus() == TimerQuery.Status.NOT_RECORDING) {
			lastGpuNs = gpuQuery.get();
			gpuQuery.beginProfile();
			gpuRecording = true;
		}
	}

	public static void endGpu() {
		if (gpuRecording && gpuQuery != null) {
			gpuQuery.endProfile();
			gpuRecording = false;
		}
	}

	public static void beforeInput(Minecraft client) {
		boolean playing = Settings.enabled && client.level != null && client.gui.screen() == null && !client.isPaused();
		if (!Settings.enabled || Settings.targetFps == 0 || client.level == null) {
			target = null;
		} else if (playing) {
			int max = FrameGeneration.maxDlss();
			boolean fsr = FrameGeneration.fsrSupported();
			FrameMode mode = FrameGeneration.resolve(Settings.frameGeneration, max, fsr);
			if (target == null || !target.matches(Settings.targetFps, mode, Settings.upscaling(), max, fsr)) {
				target = new FrameTarget(Settings.targetFps, mode, Settings.upscaling(), max, fsr);
				start = deadline = 0;
				resetTimings();
			}
		}
		int multiplier = FrameGeneration.multiplier();
		int gameLimit = client.getFramerateLimitTracker().getFramerateLimit();
		long gamePeriod = gameLimit > 0 && gameLimit < 260 ? 1_000_000_000L / gameLimit : 0L;
		long targetPeriod = target != null ? target.budget(multiplier) : 0L;
		long period = playing && worldDrawn ? Math.max(gamePeriod, targetPeriod) : 0L;
		limiterOwned = period > 0L;
		if (period > 0L || (playing && worldDrawn)) {
			pace(client, playing, period, multiplier);
		} else {
			if (target != null) {
				target.pause();
			}
			start = deadline = 0;
			FLOW.reset();
			LowLatency.beforeSleep(false, false, 0L, 0L);
		}
		worldDrawn = false;
		LowLatency.beginSimulation();
	}

	private static void pace(Minecraft client, boolean playing, long period, int multiplier) {
		boolean automatic = Settings.frameFlow && target == null && !client.options.enableVsync().get();
		if (period != lastPeriod || adaptive != automatic) {
			adaptive = automatic;
			FLOW.reset();
			resetTimings();
			lastPeriod = period;
			deadline = start = 0L;
		}
		long now = System.nanoTime();
		long busyCpu = start != 0L ? now - start : 0L;
		if (automatic) {
			long cadence = FLOW.update(Math.max(busyCpu, lastGpuNs));
			period = Math.max(period, cadence);
			limiterOwned = period > 0L;
		}
		long leadNs = LowLatency.beforeSleep(playing, period > 0L, busyCpu, lastGpuNs);
		now = System.nanoTime();
		if (leadNs > 0L && period == 0L && !client.options.enableVsync().get()) {
			sleepUntil(now + leadNs);
			now = System.nanoTime();
		}
		if (period > 0L) {
			if (deadline == 0L || now - deadline > period / 2L || deadline - now > period) {
				deadline = now;
			}
			sleepUntil(deadline);
			now = System.nanoTime();
			long elapsed = start != 0L ? now - start : period;
			if (target != null && playing && worldDrawn && start != 0L) {
				long gpuNs = lastGpuNs > 0L ? lastGpuNs : (long) (elapsed * client.getGpuUtilization() / 100.0);
				if (target.sample(elapsed, Math.max(busyCpu, gpuNs), gpuNs, multiplier, client.options.framerateLimit().get())) {
					Candela.LOGGER.info("Target {} FPS: {} with {}", Settings.targetFps, target.quality, target.generation);
				}
			}
			deadline = Settings.frameFlow ? FrameFlow.next(deadline, now, period)
				: Math.max(deadline + period, now + period * 85L / 100L);
		} else if (target != null) {
			target.pause();
			deadline = 0L;
		}
		if (start != 0L) {
			FRAME_INTERVALS[(int) frameIndex++ & (FRAME_INTERVALS.length - 1)] = now - start;
		}
		start = now;
	}

	public static void resetTimings() {
		java.util.Arrays.fill(FRAME_INTERVALS, 0L);
		frameIndex = 0;
	}

	public static int measuredFrames() {
		return (int) Math.min(frameIndex, FRAME_INTERVALS.length);
	}

	/** Rendered FPS based on the mean interval of the slowest 1% of frames. */
	public static double onePercentLow() {
		int n = measuredFrames();
		if (n < 100) return 0.0;
		long[] copy = FRAME_INTERVALS.clone();
		java.util.Arrays.sort(copy);
		return FrameTimes.low(copy, copy.length - n, copy.length, 100);
	}

	public static double frameTimePercentileMs(double percentile) {
		long[] copy = FRAME_INTERVALS.clone();
		java.util.Arrays.sort(copy);
		int count = 0;
		for (long v : copy) {
			if (v > 0L) count++;
		}
		if (count == 0) return 0.0;
		int idx = Math.clamp((int) Math.round((count - 1) * percentile), 0, count - 1);
		return copy[copy.length - count + idx] / 1_000_000.0;
	}

	private static void sleepUntil(long targetNs) {
		long now = System.nanoTime();
		long remaining;
		while ((remaining = targetNs - now) > 0L && !Thread.currentThread().isInterrupted()) {
			if (remaining > averageOvershootNs + SPIN_SAFETY_NS) {
				long park = remaining - averageOvershootNs - SPIN_SAFETY_NS;
				long before = now;
				LockSupport.parkNanos(park);
				now = System.nanoTime();
				long overshoot = (now - before) - park;
				if (overshoot > 0L && overshoot < 25_000_000L) {
					averageOvershootNs = Math.min((long) (0.1 * overshoot + 0.9 * averageOvershootNs), MAX_OVERSHOOT_NS);
				}
			} else {
				Thread.onSpinWait();
				now = System.nanoTime();
			}
		}
	}
}
