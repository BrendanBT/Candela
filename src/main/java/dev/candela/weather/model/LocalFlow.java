package dev.candela.weather.model;

/** The wind near the ground at a place, in blocks per second. The local wind system implements this. */
public interface LocalFlow {
	double x(double x, double z);

	double z(double x, double z);
}
