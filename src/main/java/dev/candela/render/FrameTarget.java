package dev.candela.render;

import dev.candela.FrameMode;
import dev.candela.Upscaling;

/** One step at a time. Count real frames against the budget implied by the active multiplier. */
final class FrameTarget {
	private static final Upscaling[] LEVELS = Upscaling.values();
	private final int fps;
	private final FrameMode requested;
	private final int maxDlss;
	private final boolean fsr;
	private final Upscaling initial;
	private int samples, slow, spare, misses;
	private long elapsed, work, warmup = 750_000_000L;
	private boolean afterUpgrade;
	private long retry, settle, generationHold;
	private int gpuPressure;
	Upscaling quality;
	FrameMode generation;

	FrameTarget(int fps, FrameMode requested, Upscaling initial, int maxDlss, boolean fsr) {
		this.fps = fps;
		this.requested = requested;
		this.maxDlss = maxDlss;
		this.fsr = fsr;
		this.initial = initial;
		quality = initial == Upscaling.OFF ? Upscaling.NATIVE : initial;
		generation = requested == FrameMode.AUTO ? FrameMode.OFF : requested;
	}

	boolean matches(int fps, FrameMode requested, Upscaling initial, int maxDlss, boolean fsr) {
		return this.fps == fps && this.requested == requested && this.initial == initial && this.maxDlss == maxDlss && this.fsr == fsr;
	}

	long budget(int multiplier) {
		return 1_000_000_000L * multiplier / fps;
	}

	void pause() {
		samples = slow = spare = misses = gpuPressure = 0;
		elapsed = work = 0;
		warmup = 750_000_000L;
	}

	/** Exclude our own sleep from work. Never treat a loading hitch as sustained demand. */
	boolean sample(long interval, long busy, int multiplier, int gameLimit) {
		return sample(interval, busy, busy, multiplier, gameLimit);
	}

	boolean sample(long interval, long busy, long gpu, int multiplier, int gameLimit) {
		if (interval <= 0 || interval > Math.max(250_000_000L, budget(multiplier) * 3) || multiplier != generation.multiplier) {
			pause();
			return false;
		}
		if (warmup > 0) {
			warmup -= interval;
			return false;
		}
		retry = Math.max(0, retry - interval);
		generationHold = Math.max(0, generationHold - interval);
		if (settle > 0) {
			settle -= interval;
			return false;
		}
		samples++;
		if (gpu > budget(multiplier) * 0.93) gpuPressure++;
		elapsed += interval;
		work += busy;
		if (busy > budget(multiplier) * 1.12 && interval > budget(multiplier) * 1.08) misses++;
		if (elapsed < 500_000_000L || samples < 8) {
			return false;
		}
		long expected = budget(multiplier) * samples;
		// Reserve headroom for repeated deadline misses even if fast frames hide them in the mean.
		// One-off loads do not count as pressure and a noisy window cannot trigger an upgrade.
		boolean pressure = misses >= 2 && misses * 25 >= samples;
		boolean gpuBound = gpuPressure * 4 >= samples;
		slow = pressure || elapsed > expected * 1.035 || gpuBound && elapsed > expected * 1.015 && work > expected * 0.96 ? slow + 1 : 0;
		spare = misses == 0 && elapsed <= expected * 1.03 && work < expected * 0.60 && retry == 0 ? spare + 1 : 0;
		long averageWork = work / samples;
		elapsed = work = samples = misses = gpuPressure = 0;
		FrameMode previous = generation;
		boolean limited = gameLimit > 0 && gameLimit < 260 && gameLimit * multiplier < fps;
		if (slow >= 2) {
			// Change one variable at a time. Recreating the swapchain costs more than a resolution step.
			// A hard cap cannot be lifted by lowering render resolution.
			boolean scaled = quality.ordinal() >= Upscaling.PERFORMANCE.ordinal();
			int minimum = limited || scaled ? 30 : 50;
			boolean next = requested == FrameMode.AUTO && fps >= minimum * (multiplier + 1)
				&& (maxDlss > multiplier || (fsr && multiplier == 1));
			if (!limited && !scaled && (gpuBound || !next || quality.ordinal() < Upscaling.BALANCED.ordinal())) {
				quality = LEVELS[quality.ordinal() + 1];
			} else if (next) {
				if (generationHold > 0) return false;
				generation = maxDlss > multiplier ? FrameMode.dlss(multiplier + 1) : FrameMode.FSR;
			} else if (!limited && quality != Upscaling.ULTRA_PERFORMANCE) {
				quality = LEVELS[quality.ordinal() + 1];
			} else {
				return false;
			}
			// A failed quality probe is expensive. Leave it alone for a while.
			if (afterUpgrade) {
				retry = 30_000_000_000L;
			}
			afterUpgrade = false;
		} else if (spare >= 8) {
			if (quality != Upscaling.NATIVE) {
				quality = LEVELS[quality.ordinal() - 1];
			} else if (requested == FrameMode.AUTO && multiplier > 1 && generationHold == 0
					&& averageWork < budget(multiplier - 1) * 0.80 && (gameLimit >= 260 || gameLimit * (multiplier - 1) >= fps)) {
				generation = multiplier == 2 ? FrameMode.OFF : FrameMode.dlss(multiplier - 1);
			} else {
				return false;
			}
			afterUpgrade = true;
		} else {
			return false;
		}
		pause();
		settle = 1_250_000_000L;
		if (previous != generation) generationHold = 6_000_000_000L;
		return true;
	}
}
