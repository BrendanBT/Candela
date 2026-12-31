package dev.candela.weather.light;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * One keyframe of the light: texels in a direct buffer, ready to upload level by level, and where they lie. Built by a
 * {@link LightVolumeBuilder}; do not read while it is being built.
 */
public final class LightVolume {
	private final LightGrid grid;
	private final ByteBuffer texels;
	private int originX, originZ;

	public LightVolume(LightGrid grid) {
		this.grid = grid;
		texels = ByteBuffer.allocateDirect(grid.bytes()).order(ByteOrder.LITTLE_ENDIAN);
	}

	public LightGrid grid() {
		return grid;
	}

	public ByteBuffer texels() {
		return texels;
	}

	public int originX() {
		return originX;
	}

	public int originZ() {
		return originZ;
	}

	void move(int originX, int originZ) {
		this.originX = originX;
		this.originZ = originZ;
	}

	/** The share of direct light at a world place, mixed between boxes as the shader does. */
	public float sun(double x, double y, double z) {
		return sample(x, y, z, 0, 1);
	}

	public float density(double x, double y, double z) {
		return sample(x, y, z, 1, 0);
	}

	public float sky(double x, double y, double z) {
		return sample(x, y, z, 2, 1);
	}

	private float sample(double x, double y, double z, int channel, float overhead) {
		double h = (y - grid.baseY()) / grid.step() - 0.5;
		if (h >= grid.levels() - 0.5) return overhead;
		double u = Math.clamp((x - originX) / grid.cell() - 0.5, 0, grid.side() - 1);
		double v = Math.clamp((z - originZ) / grid.cell() - 0.5, 0, grid.side() - 1);
		h = Math.clamp(h, 0, grid.levels() - 1);
		int i = (int) u, j = (int) v, k = (int) h;
		double low = flat(i, j, k, u - i, v - j, channel);
		double high = flat(i, j, Math.min(grid.levels() - 1, k + 1), u - i, v - j, channel);
		return (float) (low + (high - low) * (h - k)) / 255;
	}

	private double flat(int i, int j, int level, double s, double t, int channel) {
		int east = Math.min(grid.side() - 1, i + 1), south = Math.min(grid.side() - 1, j + 1);
		double north = byteAt(i, j, level, channel) * (1 - s) + byteAt(east, j, level, channel) * s;
		double other = byteAt(i, south, level, channel) * (1 - s) + byteAt(east, south, level, channel) * s;
		return north * (1 - t) + other * t;
	}

	private int byteAt(int column, int row, int level, int channel) {
		int box = (level * grid.side() + row) * grid.side() + column;
		return texels.get(box * LightGrid.BYTES + channel) & 255;
	}
}
