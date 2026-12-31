package dev.candela.weather.local;

/** Local wind over 64 by 64 cells at one moment. Cell (originX, originZ) is the first; arrays go x first. */
final class WindField {
	static final int SIDE = 64;
	static final int CHANNELS = 6;
	/** Velocity in blocks per second, column tops, gustiness and open water. */
	static final int VX = 0, VZ = 1, SOLID = 2, LEAF = 3, GUST = 4, FETCH = 5;
	/** A top so low that nothing counts as under it. */
	static final float OPEN = -1024;

	final int originX;
	final int originZ;
	final float[] values = new float[SIDE * SIDE * CHANNELS];

	WindField(int originX, int originZ) {
		this.originX = originX;
		this.originZ = originZ;
	}

	boolean holds(int cellX, int cellZ) {
		return cellX >= originX && cellZ >= originZ && cellX < originX + SIDE && cellZ < originZ + SIDE;
	}

	int index(int cellX, int cellZ) {
		return ((cellX - originX) + (cellZ - originZ) * SIDE) * CHANNELS;
	}

	/** The window of {@code to}, partway from {@code from}. A cell only {@code to} holds is taken as it is. */
	static WindField blend(WindField from, WindField to, float share) {
		WindField out = new WindField(to.originX, to.originZ);
		for (int z = to.originZ; z < to.originZ + SIDE; z++) {
			for (int x = to.originX; x < to.originX + SIDE; x++) {
				int target = to.index(x, z);
				boolean old = from.holds(x, z);
				int source = old ? from.index(x, z) : 0;
				for (int c = 0; c < CHANNELS; c++) {
					float end = to.values[target + c];
					out.values[target + c] = old ? from.values[source + c] + (end - from.values[source + c]) * share : end;
				}
			}
		}
		return out;
	}
}
