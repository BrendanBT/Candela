package dev.candela.weather.model;

/**
 * What the air holds, turned into how far one sees. Haze, mist, fog and cloud are one scale of water: particles swell as
 * the air nears saturation, then droplets form. All amounts are 0..1, extinction is per block.
 */
public final class AirOptics {
	/** Fog never hides more than this. */
	public static final double LEAST_SIGHT = 24;
	/** Contrast is lost where extinction times distance reaches this. */
	private static final double CONTRAST = 3.912;
	private static final double PURE = 0.00025;

	private AirOptics() {
	}

	/** Relative humidity from the air temperature and dew point. */
	public static double humidity(double temperature, double dewPoint) {
		return Math.min(1, StrictMath.exp(-0.065 * Math.max(0, temperature - dewPoint)));
	}

	public static double extinction(double humidity, double water, double dust, double salt, double rain, double snow) {
		double swell = 1 / Math.sqrt(1.04 - Math.clamp(humidity, 0, 1));
		double haze = (0.00018 + 0.0006 * salt) * swell;
		double mist = 0.005 * Curves.smooth(0.9, 1, humidity);
		double fog = 0.15 * water * Math.sqrt(water);
		double total = PURE + haze + mist + fog + 0.012 * dust + 0.012 * rain + 0.03 * snow;
		return Math.min(total, CONTRAST / LEAST_SIGHT);
	}

	/** Blocks of sight. */
	public static double sight(double extinction) {
		return CONTRAST / extinction;
	}

	/** -1 blue of clean air, 0 the white of water droplets, 1 the brown of dust: a hint for the scattering colour. */
	public static double warmth(double extinction, double water, double dust) {
		double clean = Math.max(0, 1 - extinction / 0.002);
		return Math.clamp(0.012 * dust / Math.max(extinction, PURE) - clean * (1 - water), -1, 1);
	}
}
