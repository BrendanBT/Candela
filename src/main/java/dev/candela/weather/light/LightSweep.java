package dev.candela.weather.light;

import java.util.Arrays;

/**
 * The share of the light reaching each box, swept from the light's side: a box takes what stands one step towards the
 * light and dims it by the cloud between. Each east-west row is its own flat problem. Not safe between threads.
 */
final class LightSweep {
	/** Dimming per block of full density. */
	static final float DIMMING = 0.04F;

	private final LightGrid grid;
	private final int side, levels, area;
	/** Per level: the mean density, and what comes through from outside the window. */
	private final float[] mean, outside;
	private final LowSweep low;
	private float[] density, share;

	LightSweep(LightGrid grid) {
		this.grid = grid;
		side = grid.side();
		levels = grid.levels();
		area = side * side;
		mean = new float[levels];
		outside = new float[levels];
		low = new LowSweep(grid);
	}

	void sweep(LightSun sun, float[] density, float[] share) {
		this.density = density;
		this.share = share;
		outsideShare(sun.y() >= 0);
		double x = Math.abs(sun.x()), y = Math.abs(sun.y());
		int east = sun.x() >= 0 ? 1 : -1, up = sun.y() >= 0 ? 1 : -1;
		if (x * grid.step() <= y * grid.cell()) byLevels((float) (grid.step() * x / y), east, up);
		else low.sweep((float) (up * grid.cell() * y / (x * grid.step())), east, (float) Math.hypot(grid.cell(), grid.cell() * y / x),
			density, share, outside);
	}

	/** Beyond the window the sky is taken as even: each level's mean cloud, straight up or down. */
	private void outsideShare(boolean above) {
		Arrays.fill(mean, 0);
		for (int row = 0; row < side; row++) {
			for (int level = 0; level < levels; level++) {
				int start = (row * levels + level) * side;
				float sum = 0;
				for (int at = start; at < start + side; at++) sum += density[at];
				mean[level] += sum / area;
			}
		}
		float depth = 0;
		for (int i = 0; i < levels; i++) {
			int level = above ? levels - 1 - i : i;
			depth += mean[level] * grid.step();
			outside[level] = Fade.of(DIMMING * depth);
		}
	}

	/** A high light: each level takes from the one towards it, {@code across} blocks further on. */
	private void byLevels(float across, int east, int up) {
		float length = (float) Math.hypot(across, grid.step()), offset = east * across / grid.cell();
		// Every box reads the same way off: whole columns along, then a part.
		int whole = (int) Math.floor(offset);
		float part = offset - whole;
		int low = Math.max(0, -whole), high = Math.min(side, side - 1 - whole);
		for (int row = 0; row < side; row++) {
			for (int i = 0; i < levels; i++) {
				int level = up > 0 ? levels - 1 - i : i;
				int start = (row * levels + level) * side;
				if (i == 0) {
					for (int at = start; at < start + side; at++) share[at] = dim(1, density[at], length);
					continue;
				}
				int upstream = start + up * side + whole;
				for (int column = low; column < high; column++) {
					int from = upstream + column, at = start + column;
					float before = share[from] + (share[from + 1] - share[from]) * part;
					float thick = density[from] + (density[from + 1] - density[from]) * part;
					share[at] = dim(before, density[at] + thick, length);
				}
				edges(start, 0, low, level + up, length);
				edges(start, Math.max(low, high), side, level + up, length);
			}
		}
	}

	/** Boxes whose way to the light leaves the window's side. */
	private void edges(int start, int from, int to, int upLevel, float length) {
		for (int at = start + from; at < start + to; at++) share[at] = dim(outside[upLevel], density[at] + mean[upLevel], length);
	}

	static float dim(float before, float pair, float length) {
		return pair <= 0 ? before : before * Fade.of(DIMMING * 0.5F * pair * length);
	}
}
