package dev.candela.weather.span;

/**
 * The one way readers ask about the sky, whether the simulation runs or the built in weather of the low tiers. Times
 * are game time in ticks, with a fraction.
 */
public interface WeatherSource {
	/** 0..1 cloud overhead. */
	float cover(double x, double z, double time);

	/** 0..1 on the one rain scale. */
	float rain(double x, double z, double time);

	/** What the air holds. Returns false where this source does not model it, leaving the simple fog in charge. */
	boolean air(double x, double y, double z, double time, AirSample out);
}
