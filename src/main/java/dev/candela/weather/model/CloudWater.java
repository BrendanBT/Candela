package dev.candela.weather.model;

/**
 * The water of one cloud: filled by rising air, emptied by its own rain while the drops grow. Light through a cloud
 * goes with water divided by drop size. All closed formulas; rain reaching the ground is not touched. Reused.
 */
public final class CloudWater {
	/** 0..1 water held, of what a freshly filled cloud holds. */
	public double water;
	/** Drop size, 1 for new cloud, up to about 2.2 once it has rained. */
	public double drop = 1;
	/** Water over drop size: what the light meets, 1 for a freshly filled cloud. */
	public double opticalDepth;
	/** 0..1 how frayed the edges are. */
	public double fray;

	private static final double CELL_EMPTYING = 1.8;
	/** Water lost per unit of rain over a unit of age: {@link #PROPER_RAIN} of it takes over half. */
	private static final double PER_RAINED = 40;
	private static final double MOST_FALLEN = 1.4;
	/** Rain rate times share of the life that counts as a proper shower. */
	public static final double PROPER_RAIN = 0.02;
	/** Age from which a cell loses to its rain, fully 0.2 later. */
	private static final double RAINING_OUT = 0.4;
	private static final double SHEET_EMPTYING = 4;
	private static final double GROWTH = 1.2;
	/** Age at which a cell is full and can start to empty. */
	private static final double FULL = 0.15;
	/** Ticks a sheet takes towards its balance, and to fill again after its rain. */
	private static final double SHEET_TIME = 3000;
	private static final double REFILL = 10000;

	/**
	 * A cell at age 0..1. It rained on it between ages {@code from} and {@code to}, and before that between
	 * {@code earlierFrom} and {@code earlierTo} (an empty window has to &lt;= from). {@code updraft} and
	 * {@code raining} are 0..1; {@code erosion} is what age has already torn off.
	 */
	void cell(double age, double from, double to, double earlierFrom, double earlierTo, double updraft, double raining,
			double erosion, double rained) {
		double hold = hold(updraft);
		from = Math.max(from, FULL);
		earlierFrom = Math.max(earlierFrom, FULL);
		double exposed = 0, grown = 0;
		if (to > from) {
			exposed += loss(to, hold) - loss(from, hold);
			grown = growth(age, from);
		}
		if (earlierTo > earlierFrom) {
			exposed += loss(earlierTo, hold) - loss(earlierFrom, hold);
			grown = Math.max(grown, growth(age, earlierFrom));
		}
		// A cloud that has rained breaks up as it ages, and is gone at its end unless air still rises.
		double brokenUp = raining * grown * (1 - hold) * Math.max(0.8 * erosion, Curves.smooth(0.72, 0.97, age));
		// What has fallen out of this cloud itself is gone from it.
		double fallen = Math.min(MOST_FALLEN, PER_RAINED * rained) * (1 - hold);
		water = Curves.smooth(0, FULL, age) * StrictMath.exp(-CELL_EMPTYING * raining * exposed - fallen) * (1 - brokenUp);
		// A strong updraft keeps making new small drops, until it dies.
		drop = 1 + raining * grown * (1 - 0.75 * hold * (1 - Curves.smooth(0.55, 0.85, age)));
		opticalDepth = water / drop;
		double thinned = Curves.smooth(0.15, 0.85, 1 - opticalDepth / Math.max(1e-9, Curves.smooth(0, FULL, age)));
		fray = 1 - (1 - erosion) * (1 - thinned);
	}

	private static double growth(double age, double from) {
		double begins = Math.max(from, RAINING_OUT);
		return Curves.smooth(begins, begins + 0.3, age);
	}

	/**
	 * A layer of sheet cloud. {@code wet} is how long the current or last spell of rain has run, {@code dry} how long
	 * ago it ended (0 while it rains), both in ticks; {@code wet} 0 means it has not rained.
	 */
	public CloudWater sheet(double wet, double dry, double updraft, double raining) {
		double hold = hold(updraft);
		double balance = 1 / (1 + SHEET_EMPTYING * raining * (1 - hold));
		double atEnd = balance + (1 - balance) * StrictMath.exp(-wet / SHEET_TIME);
		double refilled = Curves.smooth(0, REFILL, dry);
		water = Curves.lerp(atEnd, 1, refilled);
		drop = 1 + GROWTH * raining * Curves.smooth(0, SHEET_TIME, wet) * (1 - 0.75 * hold) * (1 - refilled);
		opticalDepth = water / drop;
		fray = Curves.smooth(0.15, 0.85, 1 - opticalDepth);
		return this;
	}

	/** Share of the rained water the rising air puts back. */
	private static double hold(double updraft) {
		return updraft * (2 - updraft);
	}

	/**
	 * Water lost by an age, in units of age: nothing before {@link #RAINING_OUT}, then all the rain less what the
	 * updraft puts back until it dies at about 0.7.
	 */
	private static double loss(double age, double hold) {
		return ramp(age, RAINING_OUT, 0.2) * (1 - hold) + hold * ramp(age, 0.55, 0.3);
	}

	/** The integral of a smooth step that begins at {@code from} and takes {@code width}. */
	private static double ramp(double age, double from, double width) {
		double s = (age - from) / width;
		return s <= 0 ? 0 : s < 1 ? width * s * s * s * (1 - s / 2) : width * (s - 0.5);
	}
}
