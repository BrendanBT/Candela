package dev.candela.weather.cave;

import java.util.List;

/**
 * Flow through each opening of a space in m3 per second, inward positive: wind, chimney and pressure breathing. With one
 * opening there is also a two-layer exchange of the given speed, in along one layer and out along the other.
 */
final class CaveDraft {
	/** Share of a space's air that leaves per unit of model pressure (about 30 hPa). */
	private static final double BREATH = 0.03;

	record Flows(double[] net, double exchange) {
	}

	private CaveDraft() {
	}

	static Flows of(List<CaveOpening> openings, int volume, double inside, Outside out) {
		int n = openings.size();
		double[] net = new double[n];
		if (n == 0) return new Flows(net, 0);
		double wind = Math.hypot(out.windX(), out.windZ()), diff = inside - out.temperature();
		double area = 0, height = 0, low = Double.MAX_VALUE, high = -Double.MAX_VALUE;
		for (CaveOpening o : openings) {
			area += o.area();
			height += o.area() * o.y();
			low = Math.min(low, o.y());
			high = Math.max(high, o.y());
		}
		height /= area;
		double exchange = 0;
		if (n == 1) {
			exchange = 0.1 * Math.sqrt(openings.get(0).height() * Math.abs(diff)) + 0.15 * wind;
		} else {
			double mean = 0;
			for (int i = 0; i < n; i++) {
				CaveOpening o = openings.get(i);
				double chimney = 0.1 * Math.sqrt((high - low) * Math.abs(diff)) * Math.signum(height - o.y()) * Math.signum(diff);
				net[i] = o.area() * (0.5 * (out.windX() * o.inX() + out.windZ() * o.inZ()) + chimney);
				mean += net[i];
			}
			for (int i = 0; i < n; i++) net[i] -= mean * openings.get(i).area() / area;
		}
		// Falling pressure outside: the space breathes out.
		for (int i = 0; i < n; i++) net[i] += out.trend() * volume * BREATH * openings.get(i).area() / area;
		return new Flows(net, exchange);
	}
}
