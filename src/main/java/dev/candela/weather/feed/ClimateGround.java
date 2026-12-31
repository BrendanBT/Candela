package dev.candela.weather.feed;

import dev.candela.weather.ClimateSnapshot;
import dev.candela.weather.FarAir;
import dev.candela.weather.model.Ground;
import java.util.function.Supplier;

/** The land for the simulation, from the climate tiles and the forest share. Spray is not known yet. */
public record ClimateGround(Supplier<ClimateSnapshot> climate, ForestTiles woods) implements Ground {
	@Override
	public double height(double x, double z) {
		return climate.get().height(x, z);
	}

	@Override
	public double temperature(double x, double z) {
		return climate.get().temperature(x, z);
	}

	@Override
	public double downfall(double x, double z) {
		return climate.get().downfall(x, z);
	}

	@Override
	public double water(double x, double z) {
		return climate.get().water(x, z);
	}

	@Override
	public boolean climate(double x, double z, float[] out) {
		return climate.get().climate(x, z, out);
	}

	@Override
	public boolean farClimate(double x, double z, float[] out) {
		return FarAir.present() ? FarAir.climate(x, z, out) : climate(x, z, out);
	}

	@Override
	public double farHeight(double x, double z) {
		return FarAir.present() ? FarAir.height(x, z, height(x, z)) : height(x, z);
	}

	@Override
	public double farWater(double x, double z) {
		return FarAir.present() ? FarAir.water(x, z, water(x, z)) : water(x, z);
	}

	@Override
	public double farKnown(double x, double z) {
		// Without a generator land becomes known as it loads, and the weather must not change with that: no far air.
		return FarAir.present() ? FarAir.known(x, z) : 0;
	}

	@Override
	public double forest(double x, double z) {
		return woods.share(x, z);
	}
}
