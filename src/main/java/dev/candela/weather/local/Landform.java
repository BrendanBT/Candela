package dev.candela.weather.local;

/** The land at large, in blocks: what reaches past the near grid. Generator tiles can take over from climate tiles here. */
public interface Landform {
	/** Smoothed ground height. */
	double height(double x, double z);

	/** Share of open water, 0 to 1. */
	double water(double x, double z);
}
