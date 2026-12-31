package dev.candela.weather.cave;

/** The outside as it reaches places far in: slower the longer the way. Vapour is in g per m3. */
final class OutsideLag {
	/** Seconds. */
	private static final double[] TAU = {30, 120, 480, 1920};

	private final double[] temperature = new double[TAU.length], vapour = new double[TAU.length];
	private boolean started;

	void step(double celsius, double water, double seconds) {
		for (int i = 0; i < TAU.length; i++) {
			double k = started ? 1 - Math.exp(-seconds / TAU[i]) : 1;
			temperature[i] += (celsius - temperature[i]) * k;
			vapour[i] += (water - vapour[i]) * k;
		}
		started = true;
	}

	/** Fills temperature and vapour for a place this many blocks in. */
	void at(double distance, double[] out) {
		double tau = 30 + 12 * distance;
		int i = 0;
		while (i < TAU.length - 2 && tau > TAU[i + 1]) i++;
		double t = Math.clamp(Math.log(tau / TAU[i]) / Math.log(TAU[i + 1] / TAU[i]), 0, 1);
		out[0] = temperature[i] + (temperature[i + 1] - temperature[i]) * t;
		out[1] = vapour[i] + (vapour[i + 1] - vapour[i]) * t;
	}
}
