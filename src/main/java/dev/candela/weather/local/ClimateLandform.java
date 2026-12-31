package dev.candela.weather.local;

import dev.candela.weather.ClimateSnapshot;

/** The land as the climate tiles know it today. */
record ClimateLandform(ClimateSnapshot climate) implements Landform {
	@Override
	public double height(double x, double z) {
		return climate.height(x, z);
	}

	@Override
	public double water(double x, double z) {
		return climate.water(x, z);
	}
}
