package dev.candela.weather.cloud;

import dev.candela.weather.WeatherNoise;

/** The steps of one column that one kind fills, as bits. A pure function. Any thread. */
final class CloudShape {
	/** Where the threshold noise is centred and how wide it is, measured, to spread thresholds evenly. */
	private static final double MIDDLE = 0.5, SPREAD = 0.07;
	/** Ticks over which the large and the small shapes turn into others. */
	private static final double GROUPS = 9600, PUFFS = 6000;
	/** Blocks an anvil trails downwind of its tower. */
	private static final double TRAIL = 150;

	private CloudShape() {
	}

	/** @param a blocks along the wind in the drifting frame, b across it */
	static long column(CloudKind kind, CloudQuality quality, long seed, double a, double b, double time, float amount) {
		CloudKind.Shape shape = kind.shape();
		CloudKind.Body body = kind.body();
		long salted = seed + kind.name().hashCode();
		long bits = 0;
		int floor = CloudPattern.FLOOR + body.bottom();
		double peak = body.peaks() > 0 ? peak(salted, a, b, time, body.peaks()) : 1;
		if (body.anvil() > 0 && amount > 0.3F) {
			// A lower threshold than the tower's, a little upwind: wider than the tower and trailing downwind.
			double spread = peak(salted, a - TRAIL, b * 0.85, time, body.peaks()) + 0.6 * peak;
			if (spread > 0.5) bits |= 0xFL << CloudPattern.FLOOR + body.anvil() + 4;
			if (spread > 0.95) bits |= 0xFL << CloudPattern.FLOOR + body.anvil();
		}
		if (shape.hook() > 0) {
			double turn = a / (shape.along() * 1.4) + 3 * WeatherNoise.value(salted + 4, b / (shape.across() * 5), 0.5);
			double end = turn - Math.floor(turn);
			b += shape.hook() * end * end * end * end;
		}
		double margin = amount - threshold(salted, shape, a, b, time, amount);
		if (quality.detail() > 0) margin -= 0.07 * quality.detail() * (WeatherNoise.value(salted + 21, a / 20, b / 20) - 0.5);
		if (body.flat()) return margin > 0 ? bits | 1L << floor : bits;
		double billow = body.tall() >= 3 ? body.billow() * quality.detail() : 0;
		// Just outside the footprint a bulge may still hang out part of the way up.
		if (margin <= -0.07 * billow) return bits;
		double vigour = 0.75 + 0.5 * evolving(salted + 7, a / 100, b / 100, time / PUFFS, false);
		// Several domes to a heap, so tops are never one flat table.
		double lobes = body.tall() >= 6 ? 0.35 + 1.3 * WeatherNoise.value(salted + 51, a / 65, b / 65) : 1;
		double rise = (body.tall() - body.thin()) * Math.min(1.15, peak * vigour * lobes);
		int most = 63 - floor;
		double puff = 30 + body.tall() * 0.9;
		double lower = 0, upper = 0;
		int slice = Integer.MIN_VALUE;
		for (int k = 0; k < most && k < body.thin() + rise; k++) {
			// The base stays whole; above it the footprint swells and pinches in turn, so heaps overhang and narrow.
			double swollen = margin;
			if (billow > 0 && k > 0) {
				int now = k / 5;
				if (now != slice) {
					lower = now == slice + 1 ? upper : WeatherNoise.value(salted + 31 + now * 101L, a / puff, b / puff);
					upper = WeatherNoise.value(salted + 31 + (now + 1) * 101L, a / puff, b / puff);
					slice = now;
				}
				swollen += 0.22 * billow * (lower + (upper - lower) * CloudKind.smooth(k % 5 / 5.0F) - 0.5) * Math.min(1, k / 3.0);
			}
			if (swollen <= 0) continue;
			double deep = Math.clamp(swollen / Math.max(amount, 0.05) / 0.95, 0, 1);
			if (k == 0 || k < body.thin() + rise * Math.sqrt(deep * (2 - deep))) bits |= 1L << floor + k;
		}
		return bits;
	}

	/** 0..1: how far a place is into one of the patches that tower. */
	private static double peak(long seed, double a, double b, double time, double size) {
		return CloudKind.smooth((float) ((evolving(seed + 41, a / size, b / size, time / GROUPS, false) - 0.45) / 0.4));
	}

	/**
	 * The cover a cell needs. Spread evenly, so cover is close to the share of the sky that is filled: groups and single
	 * elements from two scales of noise, each slowly turning into another.
	 */
	private static double threshold(long seed, CloudKind.Shape shape, double a, double b, double time, float amount) {
		double u = a / shape.along(), v = b / shape.across();
		double phase = 1.5 * WeatherNoise.value(seed + 15, u / 7, v / 7);
		double large = evolving(seed, u / shape.patch(), v / shape.patch(), time / GROUPS + phase, true);
		double small = evolving(seed + 9, u, v, time / PUFFS + phase * 1.7, false);
		double noise = shape.clump() * large + (1 - shape.clump()) * small;
		double even = 1 / (1 + Math.exp(-(noise - MIDDLE) / SPREAD));
		if (shape.ripple() > 0) {
			double bend = 1.5 * WeatherNoise.value(seed + 19, a / 200, b / 200);
			// Rows show in broken cloud only: across a closed deck they are parallel lines.
			double rows = shape.depth() * (1 - CloudKind.smooth((amount - 0.55F) / 0.3F));
			even += rows * Math.sin((a / shape.ripple() + bend) * Math.PI * 2);
		}
		return 0.02 + 0.94 * even;
	}

	/** Noise blending from one seeded slice to the next, keeping the spread of values the same all the way. */
	private static double evolving(long seed, double u, double v, double age, boolean detailed) {
		long slice = (long) Math.floor(age);
		double w = CloudKind.smooth((float) (age - slice));
		long from = seed + 1009 * slice, to = seed + 1009 * (slice + 1);
		double a = detailed ? WeatherNoise.octaves(from, u, v, 3) : WeatherNoise.value(from, u, v);
		double b = detailed ? WeatherNoise.octaves(to, u, v, 3) : WeatherNoise.value(to, u, v);
		return 0.5 + (a * (1 - w) + b * w - 0.5) / Math.sqrt((1 - w) * (1 - w) + w * w);
	}
}
