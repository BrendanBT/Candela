package dev.candela.weather.light;

import java.util.Arrays;

/** Turns spans into the density of each box: the mean over the column's places of the share of the box they fill. */
final class LightFill {
	/** The span map's cell. */
	private static final int PLACE = 12;

	private LightFill() {
	}

	/** {@code density} is indexed row, level, column, so one east-west slice lies together for the sweep. */
	static void fill(LightGrid grid, SpanSource spans, int originX, int originZ, float[] density) {
		Arrays.fill(density, 0);
		int places = Math.max(1, grid.cell() / PLACE);
		double step = grid.cell() / (double) places;
		float share = 1.0F / (places * places);
		for (int row = 0; row < grid.side(); row++) {
			for (int column = 0; column < grid.side(); column++) {
				int at = row * grid.levels() * grid.side() + column;
				for (int k = 0; k < places * places; k++) {
					double x = originX + column * grid.cell() + (k % places + 0.5) * step;
					double z = originZ + row * grid.cell() + (k / places + 0.5) * step;
					int cell = spans.cell(x, z);
					if (cell >= 0) column(grid, spans, cell, at, share, density);
				}
			}
		}
	}

	private static void column(LightGrid grid, SpanSource spans, int cell, int at, float share, float[] density) {
		int count = spans.count(cell);
		for (int span = 0; span < count; span++) {
			int base = spans.base(cell, span) - grid.baseY(), top = spans.top(cell, span) - grid.baseY();
			float amount = spans.density(cell, span) * share / grid.step();
			int last = Math.min(grid.levels() - 1, Math.floorDiv(top - 1, grid.step()));
			for (int level = Math.max(0, Math.floorDiv(base, grid.step())); level <= last; level++) {
				int low = level * grid.step();
				int inside = Math.min(top, low + grid.step()) - Math.max(base, low);
				density[at + level * grid.side()] += amount * inside;
			}
		}
	}
}
