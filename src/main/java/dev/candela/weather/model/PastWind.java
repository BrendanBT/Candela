package dev.candela.weather.model;

import dev.candela.weather.SkyWind;
import dev.candela.weather.Steering;
import java.util.Map;

/** The wind on the water at a node, taken over a stretch of weather time. Not safe to share between threads. */
final class PastWind {
	/** Ticks between the moments the wind is looked at; it goes linearly from one to the next. */
	private static final int EVERY = 3000;

	private record Key(long moment, int x, int z) {
	}

	private final SkyWind wind;
	/** One for each moment the longest stretch reaches, so that every node finds its bands there. */
	private final Large[] flows = new Large[12];
	private final Map<Key, double[]> looked = Fetch.recent(1024);

	PastWind(SkyWind wind, Steering large) {
		this.wind = wind;
		for (int i = 0; i < flows.length; i++) flows[i] = new Large(large, true);
	}

	/** The mean wind of node ({@code x}, {@code z}) from {@code since} to the later {@code now}, into {@code out}. */
	void mean(long since, long now, int x, int z, double[] out) {
		double east = 0, south = 0;
		for (long n = Math.floorDiv(since, (long) EVERY); n * EVERY < now; n++) {
			long from = Math.max(since, n * EVERY), to = Math.min(now, (n + 1) * EVERY);
			// Linear between two moments, so a stretch of that line counts as its middle does.
			double share = (from + to - 2 * n * EVERY) / (2.0 * EVERY);
			double[] first = wind(n, x, z), next = wind(n + 1, x, z);
			east += (to - from) * (first[0] + (next[0] - first[0]) * share);
			south += (to - from) * (first[1] + (next[1] - first[1]) * share);
		}
		out[0] = east / (now - since);
		out[1] = south / (now - since);
	}

	private double[] wind(long moment, int x, int z) {
		Key key = new Key(moment, x, z);
		double[] blown = looked.get(key);
		if (blown == null) {
			blown = new double[2];
			SurfaceWind.at(wind, flows[(int) Math.floorMod(moment, (long) flows.length)], moment * EVERY,
					x * (double) Sea.SPACING, z * (double) Sea.SPACING, blown);
			looked.put(key, blown);
		}
		return blown;
	}
}
