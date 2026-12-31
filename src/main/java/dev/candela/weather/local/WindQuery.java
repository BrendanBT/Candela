package dev.candela.weather.local;

/** Reads a field at a point. include/local_wind.glsl does the same sums: change both together. */
final class WindQuery {
	/** The gust pattern repeats this far. */
	static final double TILE = 1024;
	private static final double WAVE = Math.PI * 2 / TILE;
	/** Distance from the camera over which the field gives way to the global wind. */
	static final double FADE_FROM = 44, FADE_TO = 60;

	/** The global wind, how far it has carried the gusts and where the camera is. */
	record Frame(double windX, double windZ, double gust, double driftX, double driftZ, double cameraX, double cameraZ) {
	}

	private WindQuery() {
	}

	static Wind at(WindField field, Frame frame, double x, double y, double z) {
		double[] o = new double[6];
		into(field, frame, x, y, z, o);
		return new Wind(o[0], o[2], o[4], o[5]);
	}

	/** Fills {@code o} with velocity x, y and z, swell, gust and open water. A vertical wind goes in {@code o[1]}. */
	static void into(WindField field, Frame frame, double x, double y, double z, double[] o) {
		double cx = x / 2 - 0.5, cz = z / 2 - 0.5;
		int ix = (int) Math.floor(cx), iz = (int) Math.floor(cz);
		double fx = cx - ix, fz = cz - iz;
		double sumX = 0, sumZ = 0, sumGust = 0, sumFetch = 0;
		for (int corner = 0; corner < 4; corner++) {
			int dx = corner & 1, dz = corner >> 1;
			int cellX = ix + dx, cellZ = iz + dz;
			double share = (dx == 1 ? fx : 1 - fx) * (dz == 1 ? fz : 1 - fz);
			if (!field.holds(cellX, cellZ)) {
				sumX += frame.windX() * share;
				sumZ += frame.windZ() * share;
				sumGust += frame.gust() * share;
				sumFetch += share;
				continue;
			}
			int i = field.index(cellX, cellZ);
			float[] v = field.values;
			double solid = v[i + WindField.SOLID], leaf = v[i + WindField.LEAF];
			double open = 1 - smooth(1.2, 2.8, solid - y);
			if (leaf > solid + 0.5) open *= 1 - 0.5 * smooth(0.5, 2.0, leaf - y);
			sumX += v[i + WindField.VX] * open * share;
			sumZ += v[i + WindField.VZ] * open * share;
			sumGust += v[i + WindField.GUST] * share;
			sumFetch += v[i + WindField.FETCH] * share;
		}
		double far = smooth(FADE_FROM, FADE_TO, Math.max(Math.abs(x - frame.cameraX()), Math.abs(z - frame.cameraZ())));
		double vx = mix(sumX, frame.windX(), far), vz = mix(sumZ, frame.windZ(), far);
		double gust = mix(sumGust, frame.gust(), far), fetch = mix(sumFetch, 1, far);
		double swell = Math.max(0.3, 1 + gust * wave(x - frame.driftX(), z - frame.driftZ()));
		o[0] = vx * swell;
		o[1] = 0;
		o[2] = vz * swell;
		o[3] = swell;
		o[4] = gust;
		o[5] = fetch;
	}

	static double wave(double x, double z) {
		double px = x * WAVE, pz = z * WAVE;
		return (Math.sin(px * 37 + pz * 23) + Math.sin(px * -19 + pz * 53) + Math.sin(px * 61 - pz * 41)) / 3;
	}

	private static double smooth(double from, double to, double value) {
		double t = Terrain.clamp((value - from) / (to - from));
		return t * t * (3 - 2 * t);
	}

	private static double mix(double a, double b, double share) {
		return a + (b - a) * share;
	}
}
