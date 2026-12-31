package dev.candela.debug;

import dev.candela.weather.local.LocalWind;
import java.util.concurrent.ThreadLocalRandom;

/** Short lines carried round the camera by the local wind, at about 1, 3 and 8 blocks over the ground. Client thread only. */
public final class WindStreaks {
	static final int SLOTS = 900;
	private static final float[] HEIGHTS = {1, 3, 8};
	/** Below this speed, in blocks per second, there is no streak. */
	private static final double CALM = 0.2;

	static final double[] x = new double[SLOTS], y = new double[SLOTS], z = new double[SLOTS];
	static final double[] vx = new double[SLOTS], vy = new double[SLOTS], vz = new double[SLOTS];
	static final double[] alpha = new double[SLOTS];
	private static final double[] age = new double[SLOTS], life = new double[SLOTS], waiting = new double[SLOTS];
	private static final double[] wind = new double[6];
	private static boolean filled;

	private WindStreaks() {
	}

	/** Forgets everything; the next update fills all slots at once. */
	static void clear() {
		filled = false;
		for (int i = 0; i < SLOTS; i++) alpha[i] = 0;
	}

	public static void update(double dt, double camX, double camY, double camZ) {
		if (!LocalWind.hold()) return;
		ThreadLocalRandom random = ThreadLocalRandom.current();
		if (!filled) {
			filled = true;
			for (int i = 0; i < SLOTS; i++) {
				spawn(i, camX, camZ);
				age[i] = random.nextDouble() * life[i];
			}
		}
		for (int i = 0; i < SLOTS; i++) {
			if (waiting[i] > 0) {
				waiting[i] -= dt;
				if (waiting[i] > 0) continue;
				spawn(i, camX, camZ);
				if (waiting[i] > 0) continue;
			}
			LocalWind.at(x[i], y[i], z[i], wind);
			vx[i] = wind[0];
			vy[i] = wind[1];
			vz[i] = wind[2];
			double speed = Math.sqrt(vx[i] * vx[i] + vy[i] * vy[i] + vz[i] * vz[i]);
			if (speed < CALM) {
				alpha[i] = 0;
				waiting[i] = 0.5;
				continue;
			}
			x[i] += vx[i] * dt;
			y[i] += vy[i] * dt;
			z[i] += vz[i] * dt;
			age[i] += dt;
			double flat = Math.hypot(x[i] - camX, z[i] - camZ);
			if (age[i] > life[i] || flat > outer(i) + 4 || flat < inner(i) - 4
				|| LocalWind.columnTop((int) Math.floor(x[i]), (int) Math.floor(z[i])) > y[i] - 0.3) {
				spawn(i, camX, camZ);
				continue;
			}
			double dx = x[i] - camX, dy = y[i] - camY, dz = z[i] - camZ;
			double near = Math.clamp((Math.sqrt(dx * dx + dy * dy + dz * dz) - 1) / 2, 0, 1);
			double fade = Math.clamp(Math.min(age[i], life[i] - age[i]) / 0.3, 0, 1);
			alpha[i] = 0.7 * fade * near * near * (3 - 2 * near);
		}
	}

	private static double inner(int slot) {
		return slot < 120 ? 0 : slot < 420 ? 8 : 16;
	}

	private static double outer(int slot) {
		return slot < 120 ? 8 : slot < 420 ? 16 : 32;
	}

	/** Anywhere in the slot's ring, evenly by area. Where no ground is known the slot waits. */
	private static void spawn(int i, double camX, double camZ) {
		ThreadLocalRandom random = ThreadLocalRandom.current();
		double r0 = inner(i), r1 = outer(i);
		double r = Math.sqrt(r0 * r0 + random.nextDouble() * (r1 * r1 - r0 * r0));
		double turn = random.nextDouble() * Math.PI * 2;
		x[i] = camX + r * Math.cos(turn);
		z[i] = camZ + r * Math.sin(turn);
		float top = LocalWind.columnTop((int) Math.floor(x[i]), (int) Math.floor(z[i]));
		y[i] = top + HEIGHTS[i % 3] + random.nextDouble(-0.3, 0.3);
		life[i] = random.nextDouble(1.5, 4.5);
		age[i] = 0;
		alpha[i] = 0;
		waiting[i] = Float.isNaN(top) ? 0.5 : 0;
	}

	/** For tests: x, y, z, vx, vy, vz, age and alpha of every slot. Returns the number of slots. */
	public static int copy(double[] out) {
		for (int i = 0; i < SLOTS; i++) {
			int at = i * 8;
			out[at] = x[i];
			out[at + 1] = y[i];
			out[at + 2] = z[i];
			out[at + 3] = vx[i];
			out[at + 4] = vy[i];
			out[at + 5] = vz[i];
			out[at + 6] = age[i];
			out[at + 7] = alpha[i];
		}
		return SLOTS;
	}
}
