package dev.candela.weather.model;

/**
 * One quantity for cloud, mist and fog: the water condensed out of the air, in grams a cubic metre. What the air can
 * hold stays clear (its haze is {@link Haze}); what is above that is the density.
 */
public final class Water {
	/** Extinction per block of a gram a cubic metre in drops of the usual size. [A] */
	private static final double EXTINCTION = 0.13;
	/** Condensed water of the thickest fog. [A] */
	public static final double FOG = 0.3;
	/** Metres of rising over which mixed in dry air takes a good part of the water away. [A] */
	private static final double MIXING = 1500;

	/**
	 * The sky is squashed into the blocks ({@link Heights}), so a block of cloud stands for more air than a block of fog
	 * at the ground, and its optical depth for that many blocks of extinction. [A]
	 */
	public static final double CLOUD_BLOCK = 4;

	/** A cloud is mixed through: even a shallow one holds what rising air has this many metres above its base. [A] */
	public static final double MIXED_UP = 400;

	private Water() {
	}

	/** Water vapour saturated air holds at a temperature in Celsius. */
	public static double capacity(double temperature) {
		double pressure = 6.112 * StrictMath.exp(17.62 * temperature / (243.12 + temperature));
		return 216.7 * pressure / (temperature + 273.15);
	}

	/** Extinction per block of condensed water; {@code drop} 1 is the usual size. */
	public static double extinction(double condensed, double drop) {
		return EXTINCTION * Math.max(0, condensed) / drop;
	}

	/** Extinction per block of air holding {@code water} grams a cubic metre at a temperature. */
	public static double density(double water, double temperature, double drop) {
		return extinction(water - capacity(temperature), drop);
	}

	/** Condensed water in rising cloud air a height above the base, before rain has taken any. */
	public static double inCloud(double baseTemperature, double above) {
		if (above <= 0) return 0;
		double condensed = capacity(baseTemperature) - capacity(baseTemperature - 0.006 * above);
		return condensed * StrictMath.exp(-above / MIXING);
	}
}
