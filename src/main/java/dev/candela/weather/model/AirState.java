package dev.candela.weather.model;

/**
 * The state of the air over one place: how far each level is from saturation, how it turns over, and the cloud that
 * follows. Levels are the boundary layer, the free air, the upper air and the jet. Scratch space: set what goes in, then
 * {@link #levels}, then {@link #cover}.
 */
final class AirState {
	/** Degrees between air and dew point where cloud begins above the boundary layer: about 65, 60 and 55 % humid. */
	private static final double[] BEGINS = {7, 8, 10};
	private static final double LAPSE = 6.5;

	/** The depression of the air near the ground as it came, by its row, the air upwind and its own noise. */
	double ds;
	/** How strong the climate row's sources are: the boundary layer, the free and the upper air. */
	double d0, u1, u2;
	/** How much those of the free and the upper air differ where the air came from. */
	double du1, du2;
	/** 0..1 ground still wet, from the rain or the front that has passed. */
	double wg;
	/** How much drier than here the air has come from, at three levels. */
	final double[] drier;
	/** -1..1 noise of the air mass's properties. */
	final double[] n = new double[6];
	final Motion motion = new Motion();
	/** Degrees at each level, at the height in {@link #alt}; the boundary layer's is known once {@link #h} is. */
	final double[] T = new double[4];
	/** Metres: the ground under the boundary layer, then the usual heights of the levels above. */
	final double[] alt = {0, 2000, 5000, 9000};
	/** How much warmer than the place the air is, in degrees. */
	double dep;
	/** 0..1 height of the sun, water here, snow on the ground and cloud that has long kept the ground cool. */
	double sun, water, snowy, shade;
	/** Metres a fair day's mixing reaches at this hour, and the steering wind. */
	double hDay, windSpeed;

	/** Degrees between air and dew point where each level makes its cloud. */
	final double[] d = new double[4];
	/** Km of further lift the water over saturation stands for, at the three lower levels. */
	final double[] excess = new double[3];
	/** 0 an even sheet .. 1 heaps, at the three lower levels. */
	final double[] turn = new double[3];
	/** Depth of the boundary layer in km. */
	double h;
	/** 0..1 cloud of the boundary layer, the free, the upper air and the jet. */
	double c0, c1, c2, c3;
	/** The two kinds of cloud of the boundary layer: the share under an even sheet, and under heaps. */
	double sheet, heaps;
	/** As {@link #d} of the boundary layer, but below zero where water is left over. */
	private double t0;

	AirState(double[] drier) {
		this.drier = drier;
	}

	/** How damp each level is: its source, less 8 K for every km it has been lifted, a dry climb less the dew point's. */
	void levels() {
		double[] z = motion.z;
		double low = ds + d0 - 1.6 * wg - 8 * z[0];
		double free = u1 + 0.5 * drier[1] + du1 + 5 * n[3] - 8 * z[1];
		double upper = u2 + 0.5 * drier[2] + du2 + 7 * n[4] - 8 * z[2];
		double jet = u2 + 2 + 9 * n[5] - 8 * z[3];
		excess[0] = Math.max(0, -low) / 8;
		excess[1] = Math.max(0, -free) / 8;
		excess[2] = Math.max(0, -upper) / 8;
		// The lift of the ground makes cloud, and no water to rain out.
		t0 = low - 8 * motion.ground[0];
		d[0] = Math.max(0, t0);
		d[1] = Math.max(0, free - 8 * motion.ground[1]);
		d[2] = Math.max(0, upper - 8 * motion.ground[2]);
		d[3] = Math.max(0, jet - 8 * motion.ground[3]);
	}

	/**
	 * The cloud of each level and how the air turns over under it. Rain the simulation did not make, {@code extra}
	 * 0..1, first brings every level towards saturation, in {@link #d} too: once after each {@link #levels}.
	 */
	void cover(double extra) {
		double dry = 1 - extra;
		for (int i = 1; i < d.length; i++) d[i] *= dry;
		c1 = cover(d[1], BEGINS[0]);
		c2 = cover(d[2], BEGINS[1]);
		c3 = cover(d[3], BEGINS[2]);
		// Sun on land heats the air from below, the night cools it; water is always a little warmer than its air.
		double sunned = 7 * sun * (1 - 0.8 * shade) * (1 - 0.5 * snowy) - 2 * (1 - sun);
		double heated = -dep + (1 - water) * sunned + 3 * water;
		turn[0] = Curves.smooth(0, 5, heated);
		// Km of the layer the wind alone stirs, and km that rising warm air reaches: deeper in cold air on sunned land.
		double still = (0.15 + 0.05 * windSpeed) * (1 - 0.5 * snowy);
		double land = Curves.lerp(150, hDay, 1 - 0.6 * shade) * (1 - 0.4 * snowy) / 1000
				+ 0.08 * Math.clamp(-dep, 0, 6) * Curves.smooth(0, 0.3, sun);
		double sea = 0.6 + 0.25 * Math.clamp(heated - 1, 0, 5);
		double reach = Curves.lerp(land, sea, water) * (1 - 0.15 * Math.clamp(-motion.z[1], 0, 1));
		h = still + turn[0] * Math.max(0, reach - still);
		// A sheet where the stirred layer's top is saturated; the ground's share of that spreads 4 K about its mean.
		sheet = Curves.smooth(4, -4, t0 - 8 * still);
		// Heaps where warm air reaches its condensation level, over the ground it rises through: the rest sinks.
		double condenses = (d[0] + 0.05 * d[1]) / 8;
		heaps = turn[0] * (0.35 + 0.2 * water) * (1 - snowy) * Curves.smooth(-0.6, 0.6, reach - condenses);
		c0 = 1 - (1 - sheet) * (1 - heaps) * dry;
		d[0] *= dry;
		double free = Math.max(alt[1], alt[0] + 1000 * h + 200);
		turn[1] = turning(T[1] - LAPSE * (free - alt[1]) / 1000 - T[2], alt[2] - free, motion.z[1]);
		turn[2] = turning(T[2] - T[3], alt[3] - alt[2], motion.z[2]);
	}

	/** Heaps where the air cools fast with height and is not being lifted as one sheet. */
	private static double turning(double colder, double metres, double lifted) {
		return Curves.smooth(6, 7.5, 1000 * colder / metres) * (1 - Curves.smooth(0.2, 0.7, lifted));
	}

	private static double cover(double depression, double begins) {
		double q = Math.clamp(1 - depression / begins, 0, 1);
		return q * q;
	}
}
