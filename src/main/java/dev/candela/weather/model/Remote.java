package dev.candela.weather.model;

import dev.candela.weather.Steering;

/**
 * What far seas, deserts, cold lands and ranges do to the air over one place, laid over the large flow: air masses, the
 * jet, moist streams, standing fronts, lee lows, deep lows and the night jet. Only on the simulated wind. Reused.
 */
final class Remote {
	final AirMass air = new AirMass();
	final Jet jet = new Jet();
	private final AirCells cells = new AirCells();
	/** 0..1 the moist stream ahead of a cold front, from a warm sea. */
	double stream;
	/** The pressure with the deepening of lows, on the column's scale. */
	private double deep;
	private boolean on;

	/** Before anything is made of the flow. */
	void flow(Large large, Sources sources, Terrain terrain, long time, long dayTime, double x, double z) {
		on = large != null && terrain.measured;
		air.clear();
		jet.clear();
		stream = 0;
		if (!on) return;
		cells.at(this, sources.ground(), (Steering) sources.wind(), time, dayTime, x, z);
		stream = large.stream * air.sea;
		large.p -= 0.6 * air.lee;
		// Lows deepen under lift, and the deepest where several causes come together.
		// Only the pressure told takes this: cloud, damp and fog go without it.
		double p = large.p - 0.25 * Math.max(0, jet.lift) * Curves.smooth(0.1, -0.8, large.p);
		double beyond = Math.max(0, -1.2 - p);
		deep = (p - 0.8 * beyond * beyond * (1 + jet.contrast) * (1 + Math.max(0, jet.lift)) * (1 + air.sea)) / 2;
	}

	/** After the column is made: the lid of the far dry air and the winds aloft. */
	void sky(Column column, Terrain terrain, long dayTime) {
		if (!on) return;
		double lid = air.lid;
		column.capStrength += 3 * lid;
		column.temperature[Column.CAP] += 3 * lid;
		column.thunder = Math.min(1, column.thunder * (1 + 0.5 * lid));
		column.dust = Math.min(1, column.dust + 0.2 * lid * Curves.smooth(0, 8, air.drier[1]));
		column.dustAloft = air.dust;
		double speed = Math.hypot(column.windX[Column.JET], column.windZ[Column.JET]) * jet.speed;
		column.windX[Column.JET] = speed * jet.x;
		column.windZ[Column.JET] = speed * jet.z;
		night(column, terrain, dayTime);
	}

	/**
	 * At night the mixed layer is shallow and a few hundred blocks up lies above it. There the low wind blows on, faster
	 * only on clear nights over flat dry land, with calm below; after sunrise it mixes down.
	 */
	private static void night(Column column, Terrain terrain, long dayTime) {
		long hour = Math.floorMod(dayTime, 24000L);
		double late = hour < 6000 ? hour + 24000 : hour;
		double night = Curves.smooth(9000, 13000, late) * (1 - Curves.smooth(25000, 28000, late));
		double flat = (1 - terrain.water) * (1 - Curves.smooth(8, 30, Math.abs(terrain.height - terrain.across)))
				* (1 - Curves.smooth(0.45, 0.8, terrain.downfall));
		double clear = 1 - Curves.smooth(0.2, 0.6, Math.max(column.lowCover, column.middleCover));
		double jetting = Curves.smooth(12500, 18000, late) * (1 - Curves.smooth(23500, 25500, late)) * flat * clear;
		double mixing = Curves.smooth(0, 1200, hour) * (1 - Curves.smooth(1200, 3000, hour)) * flat * clear;
		// Below the shallow layer it is already calm: nothing more is taken from the ground wind.
		scale(column, Column.SURFACE, 1 + 0.2 * mixing);
		column.windX[Column.CAP] = Curves.lerp(column.windX[Column.CAP], column.windX[Column.MIXED], night);
		column.windZ[Column.CAP] = Curves.lerp(column.windZ[Column.CAP], column.windZ[Column.MIXED], night);
		// By day a few hundred blocks up is slowed by the ground; the shallow night layer alone must not make it faster.
		double up = (1 - 0.2 * night) * (1 + 0.2 * jetting);
		scale(column, Column.MIXED, up);
		scale(column, Column.CAP, up);
	}

	/** Last, when everything made from the pressure is made. The simulated lows go deeper than the built in ones. */
	void deepen(Column column) {
		if (on) column.pressure = Math.max(-1.6, Math.min(column.pressure, deep));
	}

	private static void scale(Column column, int level, double by) {
		column.windX[level] *= by;
		column.windZ[level] *= by;
	}
}
