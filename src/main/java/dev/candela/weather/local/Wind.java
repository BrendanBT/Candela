package dev.candela.weather.local;

/** The local wind at one point: velocity in blocks per second with the gust of the moment, and open water 0 to 1. */
public record Wind(double x, double z, double gust, double fetch) {
	public static final Wind CALM = new Wind(0, 0, 0, 0);

	public double speed() {
		return Math.hypot(x, z);
	}
}
