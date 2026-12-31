package dev.candela.weather.server;

import dev.candela.weather.WeatherNoise;

/**
 * The shapes {@link SkyField} reads, in coordinates that travel with the low wind: gaps in a rain spell, showers
 * between spells and storm cells. Each is a jittered grid of two-lobed patches with a bent outline, so a point only
 * has to look at the four grid cells round it. Nothing is stored and nothing allocates.
 */
final class SkyPattern {
	static final int GAP = 0, HARD = 1, SHOWER = 2, CORE = 3, VALUES = 4;

	private static final double GAP_GRID = 740;
	static final double GAP_EDGE = 32;
	private static final double SHOWER_GRID = 1800, SHOWER_EDGE = 48;
	private static final double CORE_GRID = 900, CORE_REACH = 72;
	private static final int SHOWER_PERIOD = 24000, SHOWER_LIFE = 9600, SHOWER_RISE = 1600;
	private static final double BEND = 34, BEND_SCALE = 190, WIDE = 190, WIDE_SCALE = 1300;

	private SkyPattern() {
	}

	/**
	 * Fills {@code out} from {@code at}: the gap coverage as a signed distance in edge widths (positive is rain), how
	 * hard a spell rains, the shower strength and the signed distance to a storm cell (positive is outside).
	 * {@code windX}, {@code windZ} is the unit direction of the steady wind.
	 */
	static void sample(long seed, long time, double windX, double windZ, double x, double z, float[] out, int at) {
		// Turned off the world axes, so the grids underneath do not line up with north.
		double turnedX = 0.8 * x - 0.6 * z, turnedZ = 0.6 * x + 0.8 * z;
		// A wide bend moves whole patches out of their rows; a narrow one roughens outlines and changes them slowly.
		double bentX = turnedX, bentZ = turnedZ;
		for (int bend = 0; bend < 2; bend++) {
			double scale = bend == 0 ? WIDE_SCALE : BEND_SCALE, far = bend == 0 ? WIDE : BEND;
			double u = x / scale + (bend == 0 ? 0 : time * 0.0001), v = z / scale;
			long both = lattice(seed + 11 + bend, u, v);
			bentX += far * (2 * (both >>> 32) * 0x1p-31 - 1);
			bentZ += far * (2 * (both & 0xFFFFFFFFL) * 0x1p-31 - 1);
		}
		out[at + GAP] = (float) Math.clamp(gap(seed + 21, bentX, bentZ) / GAP_EDGE, -4, 4);
		out[at + HARD] = (float) hard(seed + 31, time, windX * bentX + windZ * bentZ, windX * bentZ - windZ * bentX);
		out[at + SHOWER] = (float) shower(seed + 41, time, bentX, bentZ);
		out[at + CORE] = (float) Math.clamp(core(seed + 51, bentX, bentZ) / GAP_EDGE, -4, 4);
	}

	private static double blend(double a, double b, double c, double d, double u, double v) {
		double near = a + u * (b - a), far = c + u * (d - c);
		return near + v * (far - near);
	}

	/** How hard a spell rains, 0.65..1: long bands lying along the wind, broken by smaller heavy patches. */
	private static double hard(long seed, long time, double along, double across) {
		double drift = time * 0.00008;
		double bands = (lattice(seed, along / 1100 + drift, across / 310) >>> 32) * 0x1p-31;
		// Turned against the bands, so the two grids never line up.
		double turnedAlong = 0.8 * along - 0.6 * across, turnedAcross = 0.6 * along + 0.8 * across;
		double patches = (lattice(seed + 1, turnedAlong / 420, turnedAcross / 190 - drift) >>> 32) * 0x1p-31;
		return 0.65 + 0.35 * smooth(0.65 * bands + 0.35 * patches);
	}

	/**
	 * Two smooth noises from one hash per corner: 0..2^31 in the high half and in the low half. Half the mixing of
	 * {@link WeatherNoise#value}, which this is read far too often for.
	 */
	private static long lattice(long seed, double u, double v) {
		double floorU = Math.floor(u), floorV = Math.floor(v);
		long corner = seed * 0x632BE59BD9B4E019L + (long) floorU * 0x9E3779B97F4A7C15L + (long) floorV * 0xD1B54A32D192ED03L;
		double fu = smooth(u - floorU), fv = smooth(v - floorV);
		long a = WeatherNoise.mix(corner), b = WeatherNoise.mix(corner + 0x9E3779B97F4A7C15L);
		long c = WeatherNoise.mix(corner + 0xD1B54A32D192ED03L), d = WeatherNoise.mix(corner + 0x9E3779B97F4A7C15L + 0xD1B54A32D192ED03L);
		long high = (long) blend((int) (a >>> 33), (int) (b >>> 33), (int) (c >>> 33), (int) (d >>> 33), fu, fv);
		long low = (long) blend((int) a >>> 1, (int) b >>> 1, (int) c >>> 1, (int) d >>> 1, fu, fv);
		return high << 32 | low;
	}

	/** Blocks outside the nearest gap; negative inside one. */
	private static double gap(long seed, double x, double z) {
		double u = x / GAP_GRID - 0.5, v = z / GAP_GRID - 0.5;
		long baseX = (long) Math.floor(u), baseZ = (long) Math.floor(v);
		// Anything further out than this reads as solid rain, so it need not be told apart.
		double nearest = GAP_EDGE;
		for (int i = 0; i < 4; i++) {
			long cellX = baseX + (i & 1), cellZ = baseZ + (i >> 1);
			long hash = cell(seed, cellX, cellZ);
			// An eighth of the cells have none, so the gaps come in bunches and lulls.
			if ((hash >>> 61) == 0) {
				continue;
			}
			double dx = x - (cellX + 0.15 + 0.7 * part(hash, 0)) * GAP_GRID;
			double dz = z - (cellZ + 0.15 + 0.7 * part(hash, 1)) * GAP_GRID;
			nearest = Math.min(nearest, patch(hash, dx, dz, 45 + 165 * part(hash, 2), nearest));
		}
		return nearest;
	}

	private static double shower(long seed, long time, double x, double z) {
		double u = x / SHOWER_GRID - 0.5, v = z / SHOWER_GRID - 0.5;
		long baseX = (long) Math.floor(u), baseZ = (long) Math.floor(v);
		double most = 0;
		// One division for all four cells: long divisions are the slow part here.
		long round = Math.floorDiv(time, (long) SHOWER_PERIOD);
		long phase = time - round * SHOWER_PERIOD;
		for (int i = 0; i < 4; i++) {
			long cellX = baseX + (i & 1), cellZ = baseZ + (i >> 1);
			long place = cell(seed, cellX, cellZ);
			long age = phase + ((place >>> 40) * SHOWER_PERIOD >>> 24);
			long turn = round;
			if (age >= SHOWER_PERIOD) {
				age -= SHOWER_PERIOD;
				turn++;
			}
			if (age >= SHOWER_LIFE) {
				continue;
			}
			// A new place and size every time round, chosen while nothing of it shows.
			long hash = WeatherNoise.mix(place + turn);
			double dx = x - (cellX + 0.2 + 0.6 * part(hash, 0)) * SHOWER_GRID;
			double dz = z - (cellZ + 0.2 + 0.6 * part(hash, 1)) * SHOWER_GRID;
			double life = smooth(Math.min(age, SHOWER_LIFE - age) / (double) SHOWER_RISE);
			double inside = smooth(0.5 - patch(hash, dx, dz, 120 + 150 * part(hash, 2), SHOWER_EDGE) / SHOWER_EDGE);
			most = Math.max(most, life * inside * (0.5 + 0.5 * part(hash, 3)));
		}
		return most;
	}

	/** Blocks outside the nearest storm cell; negative inside one. */
	private static double core(long seed, double x, double z) {
		double u = x / CORE_GRID - 0.5, v = z / CORE_GRID - 0.5;
		long baseX = (long) Math.floor(u), baseZ = (long) Math.floor(v);
		double nearest = CORE_REACH;
		for (int i = 0; i < 4; i++) {
			long cellX = baseX + (i & 1), cellZ = baseZ + (i >> 1);
			long hash = cell(seed, cellX, cellZ);
			if ((hash >>> 62) == 0) {
				continue;
			}
			double dx = x - (cellX + 0.2 + 0.6 * part(hash, 0)) * CORE_GRID;
			double dz = z - (cellZ + 0.2 + 0.6 * part(hash, 1)) * CORE_GRID;
			nearest = Math.min(nearest, patch(hash, dx, dz, 110 + 150 * part(hash, 2), nearest));
		}
		return nearest;
	}

	/** Blocks outside a patch of two round lobes, the second smaller and off to one side. */
	private static double patch(long hash, double dx, double dz, double radius, double reach) {
		// Both lobes lie within 2.2 radii of the centre, near enough that the four cells round a point are all it needs.
		double far = 2.2 * radius + reach;
		if (dx * dx + dz * dz >= far * far) {
			return reach;
		}
		double first = Math.sqrt(dx * dx + dz * dz) - radius;
		double sideX = (part(hash, 4) * 2 - 1) * radius;
		double sideZ = (part(hash, 5) * 2 - 1) * radius;
		double x = dx - sideX, z = dz - sideZ;
		return Math.min(first, Math.sqrt(x * x + z * z) - radius * 0.7);
	}

	/** One mix per grid cell, where {@link WeatherNoise#hash} takes two. */
	private static long cell(long seed, long x, long z) {
		return WeatherNoise.mix(seed * 0x632BE59BD9B4E019L + x * 0x9E3779B97F4A7C15L + z * 0xD1B54A32D192ED03L);
	}

	/** Ten independent bits of a hash as 0..1. */
	private static double part(long hash, int which) {
		return (hash >>> (which * 10) & 1023) * (1 / 1023.0);
	}

	static double smooth(double t) {
		double c = Math.clamp(t, 0, 1);
		return c * c * (3 - 2 * c);
	}
}
