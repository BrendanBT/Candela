package dev.candela.weather.rain;

import dev.candela.weather.local.LocalWind;
import dev.candela.weather.local.WindFrame;
import dev.candela.weather.local.WindTravel;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * The one wind round the eye that carries all rain and the one that carries all snow, from the local wind, eased, and how
 * far they have gone. For the client thread.
 */
final class RainAir {
	/** A whole number of every box the drops repeat in and of the gust's wave. */
	static final double WRAP = 1920;
	static final WindTravel RAIN = new WindTravel(WRAP), SNOW = new WindTravel(WRAP);
	/** The eased winds in blocks a second, how hard they gust, and the eased middle speed of falling rain. */
	static double rainX, rainZ, snowX, snowZ, rainGust, snowGust, fall;

	/** Ticks to go most of the way to a new wind; a longer gap between two frames goes all the way. */
	private static final double EASE = 10, LONGEST = 20;
	private static final double GRAVITY = 9.8;
	/** The gust's own turn in radians a second, and the most a felt gust may be. */
	private static final double TURN = 1.7017, MOST = 0.7;
	/** How much the gust's wave pushes drops together, for each block a second. */
	private static final double CROWD = Math.PI / 64 * Math.sqrt(10) / TURN;
	/** How far upwind shelter is looked for, and how far off the straight line. */
	private static final int REACH = 24;
	private static final double ASIDE = Math.PI / 6;
	/** How far round a covered eye the open air is asked, and how high over the eye a column may end to be open. */
	private static final int ROUND = 4;
	private static final double HEADROOM = 1.2;
	private static double last = Double.NaN;

	private RainAir() {
	}

	/** {@code ticks} is the raw game time, {@code fall} the middle speed of rain now; false when there is no wind to take. */
	static boolean take(ClientLevel level, Vec3 eye, double ticks, double fall, boolean held) {
		long start = System.nanoTime();
		double[] air = WindFrame.felt();
		if (air == null) {
			last = Double.NaN;
			return false;
		}
		double d = ticks - last;
		double share = Double.isNaN(last) || held || d > LONGEST ? 1 : d > 0 ? 1 - Math.exp(-d / EASE) : 0;
		last = ticks;
		RainAir.fall += (fall - RainAir.fall) * share;
		double[] above = {air[0], air[1]}, local = above;
		if (LocalWind.hold()) {
			LocalWind.above(level, eye.x, eye.z, above);
			local = local(eye, above);
		}
		double blown = 0;
		// Rain needs a fall of its own to follow the air behind a wall; snow is light and always does.
		if (Math.hypot(local[0], local[1]) < Math.hypot(above[0], above[1])) {
			blown = Math.exp(-shelter(eye, above) * GRAVITY / (RainAir.fall * RainAir.fall));
		}
		rainX += (local[0] + (above[0] - local[0]) * blown - rainX) * share;
		rainZ += (local[1] + (above[1] - local[1]) * blown - rainZ) * share;
		snowX += (local[0] - snowX) * share;
		snowZ += (local[1] - snowZ) * share;
		RAIN.add(ticks, rainX, rainZ);
		SNOW.add(ticks, snowX, snowZ);
		double felt = Math.min(air[2], MOST), slow = TURN * RainAir.fall / GRAVITY;
		rainGust = gust(felt * Math.hypot(rainX, rainZ) / Math.sqrt(1 + slow * slow));
		snowGust = gust(felt * Math.hypot(snowX, snowZ));
		Rain.airNanos = System.nanoTime() - start;
		return true;
	}

	/** Bounded so that the drops never bunch up beyond what the wave can show. */
	private static double gust(double wanted) {
		return wanted / (1 + CROWD * wanted);
	}

	/** The local wind at the eye without its gust; under a roof that of the open air round it, else the wind above. */
	private static double[] local(Vec3 eye, double[] above) {
		if (open(eye, 0, 0)) return calm(eye, 0, 0);
		double x = 0, z = 0;
		int count = 0;
		for (int side = 0; side < 4; side++) {
			int dx = side == 0 ? ROUND : side == 1 ? -ROUND : 0, dz = side == 2 ? ROUND : side == 3 ? -ROUND : 0;
			if (!open(eye, dx, dz)) continue;
			double[] wind = calm(eye, dx, dz);
			x += wind[0];
			z += wind[1];
			count++;
		}
		return count == 0 ? above : new double[] {x / count, z / count};
	}

	/** Leaves do not close a column: under trees it is the wood's own wind. */
	private static boolean open(Vec3 eye, int dx, int dz) {
		float top = LocalWind.columnTop(Mth.floor(eye.x + dx), Mth.floor(eye.z + dz));
		return Float.isNaN(top) || top <= eye.y + HEADROOM;
	}

	private static double[] calm(Vec3 eye, int dx, int dz) {
		double[] o = new double[6];
		LocalWind.at(eye.x + dx, eye.y, eye.z + dz, o);
		return new double[] {o[0] / o[3], o[2] / o[3]};
	}

	/** How far whatever stands upwind rises above the eye, leaves counted. */
	private static double shelter(Vec3 eye, double[] wind) {
		double speed = Math.hypot(wind[0], wind[1]), highest = 0;
		if (speed < 0.001) return 0;
		for (int side = -1; side <= 1; side++) {
			double cos = Math.cos(side * ASIDE), sin = Math.sin(side * ASIDE);
			double x = -(wind[0] * cos - wind[1] * sin) / speed, z = -(wind[0] * sin + wind[1] * cos) / speed;
			for (int far = 1; far <= REACH; far++) {
				float top = CoverMap.top(Mth.floor(eye.x + x * far), Mth.floor(eye.z + z * far));
				if (top - eye.y > highest) highest = top - eye.y;
			}
		}
		return highest;
	}
}
