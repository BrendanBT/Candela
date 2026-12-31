package dev.candela.weather.model;

import dev.candela.weather.Steering;

/**
 * The fast high wind along the border of warm and cold air, with cold on its left, bent by a long wave of the ring that
 * lifts ahead of its troughs, and with faster patches that lift on two sides and sink on two. Also the flow's regime, read from the same ring, and fronts standing on the border.
 * Reused.
 */
final class Jet {
	/** The border's warm and cold air is looked for all round, in rings of this many places at these distances. */
	private static final int ROUND = 8;
	private static final double[] RADII = {2000, 3500, 5000, 6500};
	/** The regime is read from a slow mean of the ring: this many looks, this far apart. */
	private static final int LOOKS = 10;
	private static final long APART = 12000;
	private static final double WAVE = 30000;
	private static final double PATCH = 16000;
	private static final double ACROSS = 9000;

	/** Numbers that {@link #store} writes. */
	static final int VALUES = 10;

	/** 0..1 contrast of the warm and cold sides. */
	double contrast;
	/** The jet as a share of the steering wind, shorter where wind and border oppose, and its gain up to 2.5. */
	double x;
	double z;
	double speed;
	/** -1..1 lift under the faster patches, scaled by the contrast, and the long wave's. */
	double lift;
	double waveLift;
	/** 0..1 how blocked the flow is, and how brisk. */
	double blocked;
	double brisk;
	/** 0..1 a front standing on the border, and how much more that is than usual here. */
	double standing;
	double unusual;

	private final float[] there = new float[ClimateRows.VALUES];
	private final double[] ring = new double[Ring.PLACES];
	private final double[] wave = new double[2];
	private long time = Long.MIN_VALUE;

	void clear() {
		contrast = lift = waveLift = standing = unusual = 0;
		speed = 1;
	}

	void store(float[] out, int from) {
		out[from] = (float) contrast;
		out[from + 1] = (float) x;
		out[from + 2] = (float) z;
		out[from + 3] = (float) speed;
		out[from + 4] = (float) lift;
		out[from + 5] = (float) waveLift;
		out[from + 6] = (float) blocked;
		out[from + 7] = (float) brisk;
		out[from + 8] = (float) standing;
		out[from + 9] = (float) unusual;
	}

	/** Takes what {@link #store} wrote, or a mix of it. */
	void load(double[] in, int from) {
		contrast = in[from];
		x = in[from + 1];
		z = in[from + 2];
		speed = in[from + 3];
		lift = in[from + 4];
		waveLift = in[from + 5];
		blocked = in[from + 6];
		brisk = in[from + 7];
		standing = in[from + 8];
		unusual = in[from + 9];
	}

	/** Where the land's climate is not known: the high wind as it is, and nothing from far off. */
	void calm(Drift drift) {
		double wind = Math.max(1.0e-6, Math.hypot(drift.velocityX[2], drift.velocityZ[2]));
		contrast = lift = waveLift = blocked = brisk = standing = unusual = 0;
		x = drift.velocityX[2] / wind;
		z = drift.velocityZ[2] / wind;
		speed = 1;
	}

	/** The regime and the long wave at one tick. */
	private void ring(Steering steering, long now) {
		if (now == time) return;
		time = now;
		double mean = 0, short8 = 0;
		for (int look = 0; look < LOOKS; look++) {
			steering.ring(0).state(Math.max(0, now - look * APART), ring);
			double m = 0, c = 0, d = 0;
			for (int i = 0; i < Ring.PLACES; i++) {
				double angle = Math.PI * 2 * i / Ring.PLACES;
				m += ring[i] / Ring.PLACES;
				c += ring[i] * StrictMath.sin(8 * angle) * 2 / Ring.PLACES;
				d += ring[i] * StrictMath.cos(8 * angle) * 2 / Ring.PLACES;
			}
			mean += m / LOOKS;
			short8 += Math.sqrt(c * c + d * d) / LOOKS;
		}
		steering.ring(0).state(now, ring);
		double a = 0, b = 0;
		for (int i = 0; i < Ring.PLACES; i++) {
			double angle = Math.PI * 2 * i / Ring.PLACES;
			a += ring[i] * StrictMath.sin(3 * angle) * 2 / Ring.PLACES;
			b += ring[i] * StrictMath.cos(3 * angle) * 2 / Ring.PLACES;
		}
		wave[0] = a;
		wave[1] = b;
		brisk = Curves.smooth(2.4, 2.7, mean);
		blocked = Curves.smooth(2.45, 3.05, short8) * (1 - brisk);
	}

	private double sample(Ground ground, long now, double px, double pz, double here) {
		double known = ground.farKnown(px, pz);
		if (known <= 0 || !ground.farClimate(px, pz, there)) return here;
		return here + (ClimateRows.temperature(there, now, 12) - here) * known;
	}

	void at(Steering steering, Ground ground, Drift drift, long now, double px, double pz, float[] climate) {
		ring(steering, now);
		double here = ClimateRows.temperature(climate, now, 12);
		double gx = 0, gz = 0, middle = 0;
		for (int radius = 0; radius < RADII.length; radius++) {
			for (int i = 0; i < ROUND; i++) {
				// Each ring is turned a little from the last, so that the places do not line up.
				double angle = Math.PI * 2 * (i + radius / (double) RADII.length) / ROUND;
				double cos = StrictMath.cos(angle), sin = StrictMath.sin(angle);
				double there = sample(ground, now, px + cos * RADII[radius], pz + sin * RADII[radius], here);
				// Half a turn of rings, so that two sides differ by the whole contrast.
				gx += there * cos * Math.PI / (ROUND * RADII.length);
				gz += there * sin * Math.PI / (ROUND * RADII.length);
				middle += there / (ROUND * RADII.length);
			}
		}
		double size = Math.sqrt(gx * gx + gz * gz);
		contrast = Curves.smooth(2, 28, size);
		double nx = gx / Math.max(1.0e-6, size), nz = gz / Math.max(1.0e-6, size);
		double ux = drift.velocityX[2], uz = drift.velocityZ[2];
		double wind = Math.max(1.0e-6, Math.sqrt(ux * ux + uz * uz));
		ux /= wind;
		uz /= wind;
		double along = px * steering.alongX + pz * steering.alongZ;
		double across = pz * steering.alongX - px * steering.alongZ;
		double moved = drift.offsetX[2] * steering.alongX + drift.offsetZ[2] * steering.alongZ;
		// The long wave goes at half the air's pace: a trough every few days.
		double phase = Math.PI * 2 * (along - 0.5 * moved) / WAVE;
		double swing = Math.clamp((wave[0] * StrictMath.sin(phase) + wave[1] * StrictMath.cos(phase)) / 3, -1, 1);
		// Turned towards the cold side is ahead of a trough, where air rises; towards the warm, ahead of a ridge.
		waveLift = swing;
		// The warm side is on the right: a blend with that way along the border, never divided by its own length.
		double jx = (1 - contrast) * ux + contrast * nz;
		double jz = (1 - contrast) * uz - contrast * nx;
		double bend = -Math.toRadians(20 + 15 * blocked) * swing * (1 - contrast);
		double cos = StrictMath.cos(bend), sin = StrictMath.sin(bend);
		x = jx * cos - jz * sin;
		z = jx * sin + jz * cos;
		double s = Math.PI * 2 * (along - 1.5 * moved) / PATCH, a = Math.PI * 2 * across / ACROSS;
		speed = Math.min(2.5, (1 + 1.5 * contrast) * (1 + 0.2 * contrast * StrictMath.cos(s) * StrictMath.cos(a)));
		lift = contrast * StrictMath.sin(s) * StrictMath.sin(a);
		// A front stands where the low wind runs along the border and this place lies on it.
		double on = contrast * (1 - Curves.smooth(0.55, 0.9, Math.abs(here - middle) / Math.max(1.0e-6, size)));
		double lx = drift.velocityX[0], lz = drift.velocityZ[0];
		double low = Math.max(1.0e-6, Math.sqrt(lx * lx + lz * lz));
		double held = along(lx / low, lz / low, nx, nz);
		standing = on * held * (0.7 + 0.3 * blocked);
		double usual = 0;
		for (int turn = -4; turn <= 4; turn++) {
			double c = StrictMath.cos(Math.toRadians(10 * turn)), k = StrictMath.sin(Math.toRadians(10 * turn));
			usual += along(steering.alongX * c - steering.alongZ * k, steering.alongX * k + steering.alongZ * c, nx, nz) / 9;
		}
		unusual = standing - on * usual * 0.76;
	}

	/** 0..1 how far a wind runs along a border with this normal. */
	private static double along(double windX, double windZ, double nx, double nz) {
		return 1 - Curves.smooth(0.15, 0.5, Math.abs(windX * nx + windZ * nz));
	}
}
