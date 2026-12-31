package dev.candela.weather.falls;

/**
 * How the weather changes a fall's spray: {@code drops} and {@code mist} multiply the amounts, {@code linger} the mist's
 * life. Rain alone gives up to 1.5 times; strong wind a little more (the simulation carries it further); cold and damp
 * air keeps mist hanging, hot dry air takes it away.
 */
public record SprayWeather(double drops, double mist, double linger, boolean frost) {
	/** Rain 0..1, wind in blocks a second, degrees Celsius, humidity 0..1. */
	public static SprayWeather of(double rain, double wind, double celsius, double humidity) {
		double wet = 1 + 0.5 * clamp(rain);
		double blown = 1 + 0.2 * smooth(0.5, 7, wind);
		double damp = clamp(humidity);
		double parched = smooth(18, 32, celsius) * clamp(1 - Math.max(damp, rain));
		double cold = smooth(12, 0, celsius);
		return new SprayWeather(wet * blown, wet * blown * (1 - 0.5 * parched), (1 + 0.3 * damp + 0.3 * cold) * (1 - 0.4 * parched), celsius < 0);
	}

	private static double clamp(double v) {
		return Math.clamp(v, 0, 1);
	}

	private static double smooth(double from, double to, double v) {
		double t = clamp((v - from) / (to - from));
		return t * t * (3 - 2 * t);
	}
}
