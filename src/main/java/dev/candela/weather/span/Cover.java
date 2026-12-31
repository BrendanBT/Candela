package dev.candela.weather.span;

import dev.candela.weather.WeatherNoise;
import java.util.Arrays;

/**
 * Noise spread evenly over 0..1, so that asking for values below a cover of c gives that share of the sky.
 */
final class Cover {
	private static final int STEPS = 256;
	private static final float[] SHARES = shares();

	private Cover() {
	}

	/** An even 0..1 value, smooth in x and z, one blob per unit. */
	static double noise(long seed, double x, double z) {
		return even(WeatherNoise.octaves(seed, x, z, 2));
	}

	/** The same from two cursors, one for each octave. */
	static double noise(NoiseCursor coarse, NoiseCursor fine, long seed, double x, double z) {
		return even((coarse.value(seed, x, z) + 0.5 * fine.value(seed + 1, x * 2, z * 2)) / 1.5);
	}

	private static double even(double value) {
		double at = value * STEPS;
		int i = Math.min(STEPS - 1, (int) at);
		return SHARES[i] + (SHARES[i + 1] - SHARES[i]) * (at - i);
	}

	/** The share of noise values below each step. */
	private static float[] shares() {
		float[] samples = new float[1 << 16];
		for (int i = 0; i < samples.length; i++) {
			samples[i] = (float) WeatherNoise.octaves(17, (i & 255) * 0.713, (i >>> 8) * 0.713, 2);
		}
		Arrays.sort(samples);
		float[] shares = new float[STEPS + 1];
		int below = 0;
		for (int i = 0; i <= STEPS; i++) {
			while (below < samples.length && samples[below] < (float) i / STEPS) below++;
			shares[i] = (float) below / samples.length;
		}
		shares[STEPS] = 1;
		return shares;
	}
}
