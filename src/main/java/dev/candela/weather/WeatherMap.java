package dev.candela.weather;

/**
 * One keyframe of the weather around a point: {@value #SIDE} square cells of {@value #CELL} blocks, world aligned. It is
 * never written after it is built, so any thread may read it.
 */
public final class WeatherMap {
	public static final int CELL = 48;
	public static final int SIDE = 64;
	/** Ticks between keyframes. */
	public static final int INTERVAL = 100;
	// Channels. The first four are the first texture, the rest the second.
	public static final int LOW = 0;
	public static final int MID = 1;
	public static final int HIGH = 2;
	public static final int PRECIPITATION = 3;
	public static final int TYPE = 4;
	public static final int DENSITY = 5;

	private final int originX;
	private final int originZ;
	private final long time;
	private final byte[] first;
	private final byte[] second;

	private WeatherMap(int originX, int originZ, long time, byte[] first, byte[] second) {
		this.originX = originX;
		this.originZ = originZ;
		this.time = time;
		this.first = first;
		this.second = second;
	}

	/** The cell coordinate of the lowest corner for a window centred on this block position. */
	public static int originFor(double position) {
		return Math.floorDiv((int) Math.floor(position), CELL) - SIDE / 2;
	}

	public static WeatherMap build(long seed, WindModel wind, ClimateSnapshot climate, long gameTime, long dayTime, float rain, float thunder,
			int originX, int originZ) {
		WeatherModel.Frame frame = WeatherModel.Frame.of(wind, gameTime, dayTime, rain, thunder);
		byte[] first = new byte[SIDE * SIDE * 4];
		byte[] second = new byte[SIDE * SIDE * 4];
		for (int row = 0; row < SIDE; row++) {
			for (int column = 0; column < SIDE; column++) {
				WeatherModel.Sample sample = WeatherModel.sample(seed, frame, climate,
					(originX + column + 0.5) * CELL, (originZ + row + 0.5) * CELL);
				int at = (row * SIDE + column) * 4;
				first[at] = unorm(sample.low());
				first[at + 1] = unorm(sample.mid());
				first[at + 2] = unorm(sample.high());
				first[at + 3] = unorm(sample.precipitation());
				second[at] = unorm(sample.type());
				second[at + 1] = unorm(sample.density());
				second[at + 3] = (byte) 255;
			}
		}
		return new WeatherMap(originX, originZ, gameTime, first, second);
	}

	/** Bilinear between cell centres, in world blocks. Past the edge the edge cell carries on. */
	public float sample(int channel, double x, double z) {
		double u = x / CELL - 0.5 - originX;
		double v = z / CELL - 0.5 - originZ;
		int column = (int) Math.floor(u);
		int row = (int) Math.floor(v);
		float fx = (float) (u - column);
		float fz = (float) (v - row);
		float near = at(channel, column, row) * (1 - fx) + at(channel, column + 1, row) * fx;
		float far = at(channel, column, row + 1) * (1 - fx) + at(channel, column + 1, row + 1) * fx;
		return near * (1 - fz) + far * fz;
	}

	/** How far from {@code from} to {@code to} this time is. */
	public static float weight(WeatherMap from, WeatherMap to, double gameTime) {
		if (to.time == from.time) return 1;
		return (float) Math.clamp((gameTime - from.time) / (to.time - from.time), 0, 1);
	}

	/** Matches the two by world position, so their windows may differ. */
	public static float blend(WeatherMap from, WeatherMap to, double gameTime, int channel, double x, double z) {
		float a = from.sample(channel, x, z);
		return a + (to.sample(channel, x, z) - a) * weight(from, to, gameTime);
	}

	public int originX() {
		return originX;
	}

	public int originZ() {
		return originZ;
	}

	public long time() {
		return time;
	}

	/** A copy of the RGBA bytes of texture 0 or 1. */
	public byte[] bytes(int texture) {
		return (texture == 0 ? first : second).clone();
	}

	private float at(int channel, int column, int row) {
		int at = (Math.clamp(row, 0, SIDE - 1) * SIDE + Math.clamp(column, 0, SIDE - 1)) * 4 + (channel & 3);
		return ((channel < 4 ? first : second)[at] & 255) / 255.0F;
	}

	private static byte unorm(float value) {
		return (byte) Math.round(Math.clamp(value, 0, 1) * 255);
	}
}
