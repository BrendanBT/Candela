package dev.candela.weather.model;

/** The land as the air sees it, in world blocks. Terrain tiles implement this. Must be pure and safe on any thread. */
public interface Ground {
	/** Ground or sea surface height. */
	double height(double x, double z);

	/** The game's biome temperature: about 0.8 for plains, under 0.15 where it snows, 2 in deserts. */
	double temperature(double x, double z);

	/** The game's biome downfall, 0 to 1. */
	double downfall(double x, double z);

	/** Share of open water, 0 to 1. */
	double water(double x, double z);

	/**
	 * Fills the {@link ClimateRows#VALUES} of the measured climate here; false where the game's two numbers still decide.
	 */
	default boolean climate(double x, double z, float[] out) {
		double temperature = temperature(x, z);
		ClimateRows.copy(ClimateRows.nearest(temperature, downfall(x, z), temperature < 1.5, water(x, z) > 0.5,
				forest(x, z) > 0.5, false), out, 0);
		return true;
	}

	/** The climate far off, between cells of 512 blocks; false where {@link #climate} is. */
	default boolean farClimate(double x, double z, float[] out) {
		double u = x / 512 - 0.5, v = z / 512 - 0.5, left = Math.floor(u), top = Math.floor(v);
		float fx = (float) (u - left), fz = (float) (v - top);
		float[] one = new float[ClimateRows.VALUES];
		java.util.Arrays.fill(out, 0);
		for (int corner = 0; corner < 4; corner++) {
			if (!climate((left + (corner & 1) + 0.5) * 512, (top + (corner >> 1) + 0.5) * 512, one)) return false;
			float weight = ((corner & 1) == 0 ? 1 - fx : fx) * (corner < 2 ? 1 - fz : fz);
			for (int i = 0; i < out.length; i++) out[i] += weight * one[i];
		}
		return true;
	}

	/** {@link #height} far off, between the same cells. */
	default double farHeight(double x, double z) {
		return far(x, z, false);
	}

	/** {@link #water} far off, between the same cells. */
	default double farWater(double x, double z) {
		return far(x, z, true);
	}

	private double far(double x, double z, boolean water) {
		double u = x / 512 - 0.5, v = z / 512 - 0.5, left = Math.floor(u), top = Math.floor(v);
		double fx = u - left, fz = v - top, sum = 0;
		for (int corner = 0; corner < 4; corner++) {
			double px = (left + (corner & 1) + 0.5) * 512, pz = (top + (corner >> 1) + 0.5) * 512;
			double weight = ((corner & 1) == 0 ? 1 - fx : fx) * (corner < 2 ? 1 - fz : fz);
			sum += weight * (water ? water(px, pz) : height(px, pz));
		}
		return sum;
	}

	/** 0..1 how far what the three above say can be trusted: rising from 0 as far land becomes known. */
	default double farKnown(double x, double z) {
		return 1;
	}

	/** Share of the land under forest, 0 to 1. */
	default double forest(double x, double z) {
		return 0;
	}

	/** Spray from waterfalls and breaking shores nearby, 0 to 1. */
	default double spray(double x, double z) {
		return 0;
	}
}
