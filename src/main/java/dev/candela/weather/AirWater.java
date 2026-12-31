package dev.candela.weather;

/**
 * Rule 0 (docs/work/air-volume-design.md): what the air cannot hold is condensed water, and that is the density of
 * cloud, mist and fog. The one place for that rule until the cloud model brings its own. Amounts in g per m3.
 */
public interface AirWater {
	AirWater SHARED = celsius -> 4.85 * StrictMath.exp(0.0625 * celsius);

	/** What saturated air holds as vapour. */
	double capacity(double celsius);

	default double condensed(double celsius, double water) {
		return Math.max(0, water - capacity(celsius));
	}
}
