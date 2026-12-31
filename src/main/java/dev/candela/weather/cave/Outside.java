package dev.candela.weather.cave;

/**
 * The weather at the openings. Moisture is relative humidity, wind in blocks per second, {@code trend} the change of
 * the model's pressure (-1..1) per second.
 */
public record Outside(double temperature, double moisture, double windX, double windZ, double trend) {
	static final Outside MILD = new Outside(13, 0.6, 0, 0, 0);
}
