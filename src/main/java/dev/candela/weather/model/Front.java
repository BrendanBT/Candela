package dev.candela.weather.model;

/**
 * Where a place stands in the passage of a front: a function of time and the outlook only. High cloud arrives first,
 * then lower and thicker cloud, then rain; afterwards it clears. Reused: {@link #at} overwrites.
 */
public final class Front {
	/** Ticks of build-up before rain, and of clearing after it. */
	public static final double APPROACH = 6000;
	public static final double CLEARING = 5000;

	/** 0..1 amounts of the front's high, middle and low cloud. */
	public double high;
	public double mid;
	public double low;
	/** 0..1 towering build-up and storm. */
	public double storm;
	/** 0..1 fall of pressure. */
	public double drop;
	/** 0..1, highest just after the rain has passed. */
	public double clearing;

	/**
	 * The last two spells of rain begun so far, newest first: the tick each began and ended (the asked tick while it
	 * still rains). Both are the same when there was none.
	 */
	public long began;
	public long ended;
	public long earlierBegan;
	public long earlierEnded;
	/** Whether the outlook tells when it rains. */
	public boolean known;

	/** 0..1 how far rain has wetted the air, two minutes behind the switches; 0 when they are not told. */
	double wetting(long time) {
		if (!known) return 0;
		double now = ended <= began ? 0 : Curves.smooth(0, 2400, ended - began)
				* (1 - Curves.smooth(0, 2400, time - ended));
		double earlier = Curves.smooth(0, 2400, earlierEnded - earlierBegan)
				* (1 - Curves.smooth(0, 2400, time - earlierEnded));
		return Math.max(now, earlier);
	}

	/** 0..1 how soaked the land still is from the last days' rain. */
	double soaked(long time) {
		if (!known) return 0.4;
		double now = ended <= began ? 0 : Curves.smooth(0, 6000, ended - began)
				* (1 - Curves.smooth(5000, 48000, time - ended));
		double earlier = Curves.smooth(0, 6000, earlierEnded - earlierBegan)
				* (1 - Curves.smooth(5000, 48000, time - earlierEnded));
		return Math.max(now, earlier);
	}

	/** A front as the large flow has it at one place, with the rain the simulation has there. */
	void from(Large large, double rain, double thunder) {
		high = Math.max(large.high, rain);
		mid = Math.max(large.mid, rain);
		low = Math.max(large.low, rain);
		storm = Math.max(large.storm, thunder);
		drop = 0;
		clearing = large.clearing * (1 - rain);
		known = false;
		began = ended = earlierBegan = earlierEnded = 0;
	}

	public Front at(Outlook outlook, long time, float rain, float thunder) {
		long toRain = Long.MAX_VALUE, toStorm = Long.MAX_VALUE, sinceDry = Long.MAX_VALUE;
		boolean raining = false, thundering = false;
		known = outlook.count() > 0;
		began = ended = earlierBegan = earlierEnded = 0;
		for (int i = 0; i < outlook.count(); i++) {
			long at = outlook.time(i);
			boolean wet = outlook.raining(i), loud = wet && outlook.thundering(i);
			if (at <= time) {
				if (wet && !raining) {
					earlierBegan = began;
					earlierEnded = ended;
					began = at;
					ended = time;
				} else if (!wet && raining) {
					ended = at;
				}
				if (wet) sinceDry = Long.MAX_VALUE;
				else if (raining) sinceDry = time - at;
				raining = wet;
				thundering = loud;
			} else {
				if (wet && !raining && toRain == Long.MAX_VALUE) toRain = at - time;
				if (loud && !thundering && toStorm == Long.MAX_VALUE) toStorm = at - time;
			}
		}
		double coming = raining ? 1 : Math.max(0, 1 - toRain / APPROACH);
		double left = sinceDry == Long.MAX_VALUE ? 0 : Math.max(0, 1 - sinceDry / CLEARING);
		high = Math.max(Curves.smooth(0, 0.3, coming), Math.max(rain, Curves.smooth(0, 0.6, left)));
		mid = Math.max(Curves.smooth(0.25, 0.7, coming), Math.max(rain, Curves.smooth(0.3, 1, left)));
		low = Math.max(Curves.smooth(0.55, 1, coming), Math.max(rain, Curves.smooth(0.6, 1, left)));
		storm = Math.max(thunder, thundering ? 1 : Math.max(0, 1 - toStorm / APPROACH));
		drop = Math.max(coming, Math.max(rain, left));
		clearing = Curves.smooth(0, 0.8, left) * (1 - (known ? wetting(time) : rain));
		return this;
	}
}
