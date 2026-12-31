package dev.candela.weather.cloud;

/** Measures of built grids, for tests. */
final class CloudStats {
	private CloudStats() {
	}

	/** The share of a circle of {@code reach} blocks around the origin with cloud at the deck's base: what rain can fall from. */
	static double share(CloudPattern.Grid[] grids, double reach) {
		double filled = 0;
		for (CloudPattern.Grid grid : grids) {
			int radius = grid.radius();
			double cell = grid.cell();
			for (int dz = -radius; dz <= radius; dz++) {
				for (int dx = -radius; dx <= radius; dx++) {
					int at = grid.index(dx, dz);
					if (!grid.filled(at) || (grid.mask()[at] & 0x3FL) == 0) continue;
					if (Math.hypot((dx + 0.5) * cell, (dz + 0.5) * cell) <= reach) filled += cell * cell;
				}
			}
		}
		return filled / (Math.PI * reach * reach);
	}

	/** Mean thickness, or mean base, of the filled columns by area. */
	static double mean(CloudPattern.Grid[] grids, boolean height) {
		double sum = 0, area = 0;
		for (CloudPattern.Grid grid : grids) {
			for (int i = 0; i < grid.mask().length; i++) {
				if (!grid.filled(i)) continue;
				double cell = (double) grid.cell() * grid.cell();
				sum += cell * (height ? grid.top()[i] - grid.base()[i] : grid.base()[i]);
				area += cell;
			}
		}
		return area == 0 ? 0 : sum / area;
	}
}
