package dev.candela.weather.light;

import java.nio.ByteBuffer;
import java.util.Arrays;

/** Writes the swept volume as texels: earth shadow, sky from above, and the fade to the mean at the window's edge. */
final class LightPack {
	/** Dimming of sky light per block of full density. */
	private static final float SKY = 0.015F;

	private final LightGrid grid;
	/** Per column of the slice being packed, per column of the window, and per level. */
	private final float[] above, fade, usual, seen;

	LightPack(LightGrid grid) {
		this.grid = grid;
		above = new float[grid.side()];
		usual = new float[grid.levels()];
		seen = new float[grid.levels()];
		fade = new float[grid.side()];
		for (int i = 0; i < fade.length; i++) {
			double out = Math.abs((i + 0.5) / grid.side() - 0.5);
			float t = (float) Math.clamp((0.49 - out) / 0.09, 0, 1);
			fade[i] = t * t * (3 - 2 * t);
		}
	}

	/** {@code out} is little endian and holds the levels lowest first, each row by row. */
	void pack(LightSun sun, float[] density, float[] share, ByteBuffer out) {
		int side = grid.side(), levels = grid.levels();
		levelValues(sun, share);
		for (int row = 0; row < side; row++) {
			Arrays.fill(above, 0);
			for (int level = levels - 1; level >= 0; level--) {
				int from = (row * levels + level) * side, to = (level * side + row) * side * LightGrid.BYTES;
				for (int column = 0; column < side; column++) {
					float thick = density[from + column];
					float sky = above[column] + thick * grid.step() * 0.5F;
					above[column] += thick * grid.step();
					float lit = usual[level] + (share[from + column] - usual[level]) * Math.min(fade[row], fade[column]);
					out.putInt(to + column * LightGrid.BYTES, unit(lit * seen[level]) | unit(thick) << 8
						| unit(Fade.of(SKY * sky)) << 16 | 0xFF000000);
				}
			}
		}
	}

	/** Each level's mean share, for the window's edge, and how much of the light the earth leaves it. */
	private void levelValues(LightSun sun, float[] share) {
		int side = grid.side(), levels = grid.levels();
		Arrays.fill(usual, 0);
		for (int level = 0; level < levels; level++) {
			seen[level] = sun.seenFrom(grid.middle(level));
			for (int row = 0; row < side; row++) {
				int start = (row * levels + level) * side;
				float sum = 0;
				for (int at = start; at < start + side; at++) sum += share[at];
				usual[level] += sum / (side * side);
			}
		}
	}

	private static int unit(float value) {
		return (int) (Math.min(value, 1) * 255 + 0.5F);
	}
}
