package dev.candela.weather.server;

import dev.candela.weather.WindLayer;
import dev.candela.weather.WindModel;

/**
 * Where it rains, how hard, and where it thunders: a pure function of the seed, the game time, the place and the
 * game's weather levels, for server play and client drawing alike. No stored map and no terrain.
 *
 * <p>The shapes are read at the corners of {@value #CELL} block cells that travel with the low wind, once per
 * {@value #STEP} ticks, and blended between them. The cache only saves work: an answer never depends on what was
 * asked before. Every thread has its own.
 */
public final class SkyField {
	/** Our weather is on. Without this flag the game's levels are the answer everywhere. */
	public static final int OURS = 1;
	/** The weather cycle game rule is off: no showers of our own. */
	public static final int NOT_ADVANCING = 2;
	/** The spell was set by command: no gaps, thunder everywhere, and no showers in a commanded clear. */
	public static final int COMMANDED = 4;

	/** The game's own thresholds. */
	public static final float WET = 0.2f;
	public static final float THUNDERING = 0.9f;

	private static final int CELL = 12;
	private static final int STEP = 20;
	/** Gaps nearly close in a thunder spell: the gap distance is pushed this many edge widths outwards. */
	private static final float THUNDER_CLOSES = 1.6f;
	/** No gap opens this near a storm cell, in blocks; the core fades over {@code CORE_EDGE}. */
	private static final float CORE_MARGIN = 40, CORE_EDGE = 64;
	private static final ThreadLocal<Cache> CACHE = ThreadLocal.withInitial(Cache::new);

	private SkyField() {
	}

	/**
	 * @param rainLevel the game's rain level, 0..1
	 * @param thunderLevel the game's thunder level as {@code Level.getThunderLevel} gives it, so never above rain
	 */
	public static void at(long seed, long gameTime, double x, double z, float rainLevel, float thunderLevel, int flags,
			SkySample out) {
		if ((flags & OURS) == 0) {
			out.rain = rainLevel;
			out.thunder = thunderLevel;
			out.core = 0;
			return;
		}
		Cache cache = CACHE.get();
		cache.moment(seed, gameTime);
		double u = (x - cache.driftX) / CELL, v = (z - cache.driftZ) / CELL;
		long cellX = (long) Math.floor(u), cellZ = (long) Math.floor(v);
		float fx = (float) (u - cellX), fz = (float) (v - cellZ);
		long step = Math.floorDiv(gameTime, (long) STEP);
		float[] values = cache.values;
		int a = cache.corner(seed, step, cellX, cellZ), b = cache.corner(seed, step, cellX + 1, cellZ);
		int c = cache.corner(seed, step, cellX, cellZ + 1), d = cache.corner(seed, step, cellX + 1, cellZ + 1);
		float gap = blend(values, SkyPattern.GAP, a, b, c, d, fx, fz);
		float hard = blend(values, SkyPattern.HARD, a, b, c, d, fx, fz);
		float shower = blend(values, SkyPattern.SHOWER, a, b, c, d, fx, fz);
		float cell = blend(values, SkyPattern.CORE, a, b, c, d, fx, fz);

		boolean commanded = (flags & COMMANDED) != 0;
		float thundery = rainLevel > 0 ? Math.min(1, thunderLevel / rainLevel) : 0;
		float open = gap + THUNDER_CLOSES * thundery;
		float edge = (float) SkyPattern.GAP_EDGE;
		if (thundery > 0) {
			// A storm cell is never holed: it fills any gap on it and a little way round.
			float filled = CORE_MARGIN / edge - cell;
			open = Math.max(open, -4 + thundery * (filled + 4));
		}
		float mask = commanded ? 1 : (float) SkyPattern.smooth(0.5 + open);
		float core = (float) SkyPattern.smooth(0.5 - cell * edge / CORE_EDGE) * thundery * mask;
		float strength = commanded ? 1 : hard + (1 - hard) * Math.max(core, thundery * 0.5f);
		float spell = rainLevel * mask * strength;
		float between = commanded || (flags & NOT_ADVANCING) != 0 ? 0 : shower * (1 - rainLevel);
		out.rain = Math.max(spell, between);
		out.thunder = thunderLevel * mask;
		out.core = core;
	}

	private static float blend(float[] values, int which, int a, int b, int c, int d, float fx, float fz) {
		float near = values[a + which] + fx * (values[b + which] - values[a + which]);
		float far = values[c + which] + fx * (values[d + which] - values[c + which]);
		return near + fz * (far - near);
	}

	/** One thread's corners, in a fixed array, and the wind of the last moment asked about. */
	private static final class Cache {
		private static final int BITS = 12;
		private static final int SIZE = 1 << BITS;

		private final long[] seeds = new long[SIZE];
		private final long[] steps = new long[SIZE];
		private final long[] cellsX = new long[SIZE];
		private final long[] cellsZ = new long[SIZE];
		private final boolean[] filled = new boolean[SIZE];
		final float[] values = new float[SIZE * SkyPattern.VALUES];

		private WindModel wind;
		private long windSeed;
		private long time;
		double driftX, driftZ;
		private double windX, windZ;

		void moment(long seed, long gameTime) {
			boolean other = wind == null || seed != windSeed;
			if (other) {
				wind = new WindModel(seed);
				windSeed = seed;
				// The steady part of the wind: where the air has got to after a very long time.
				double farX = wind.offsetX(WindLayer.LOW, 1 << 30), farZ = wind.offsetZ(WindLayer.LOW, 1 << 30);
				double length = Math.sqrt(farX * farX + farZ * farZ);
				windX = Math.round(farX / length * 1024) / 1024.0;
				windZ = Math.round(farZ / length * 1024) / 1024.0;
			}
			if (other || gameTime != time) {
				time = gameTime;
				// Sixteenths of a block: the last bit of a sine may differ between machines.
				driftX = Math.round(wind.offsetX(WindLayer.LOW, gameTime) * 16) / 16.0;
				driftZ = Math.round(wind.offsetZ(WindLayer.LOW, gameTime) * 16) / 16.0;
			}
		}

		/** Where in {@link #values} this corner is. The four corners of one query differ in the low bits of x and z. */
		int corner(long seed, long step, long cellX, long cellZ) {
			int slot = (int) ((cellX & 63) | (cellZ & 63) << 6);
			int at = slot * SkyPattern.VALUES;
			if (!filled[slot] || cellsX[slot] != cellX || cellsZ[slot] != cellZ || steps[slot] != step || seeds[slot] != seed) {
				SkyPattern.sample(seed, step * STEP, windX, windZ, cellX * (double) CELL, cellZ * (double) CELL, values, at);
				filled[slot] = true;
				cellsX[slot] = cellX;
				cellsZ[slot] = cellZ;
				steps[slot] = step;
				seeds[slot] = seed;
			}
			return at;
		}
	}
}
