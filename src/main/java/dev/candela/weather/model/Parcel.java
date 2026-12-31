package dev.candela.weather.model;

/** How high a bubble of heated air climbs through a column before it is no longer warmer than its surroundings. */
final class Parcel {
	private static final double STEP = 150;

	/** Altitude of the cloud top. */
	double top;
	/** 0..1 how much the lid and the tropopause flattened it. */
	double lidded;
	double tropopause;

	/** Buoyancy is counted softly, step by step, so the top moves smoothly as the air changes. */
	void rise(Column column, double base, double excess, double lapse) {
		double ground = column.altitude[Column.SURFACE];
		double atBase = column.skySurface + excess - 9.8 * (base - ground) / 1000;
		double lid = column.altitude[Column.CAP];
		double lidStrength = Curves.smooth(0.5, 1.5, column.capStrength);
		double reach = 1;
		double z = base;
		top = base;
		lidded = 0;
		while (z < column.tropopause && reach > 0.001) {
			double next = Math.min(z + STEP, column.tropopause);
			double warmer = atBase - lapse * (next - base) / 1000 - column.temperatureAt(next);
			double kept = reach * Curves.smooth(-0.6, 0.6, warmer);
			double atLid = Curves.smooth(lid - 300, lid, next) * (1 - Curves.smooth(lid + 500, lid + 900, next));
			lidded += (reach - kept) * atLid * lidStrength;
			reach = kept;
			top += (next - z) * reach;
			z = next;
		}
		tropopause = reach * Curves.smooth(column.tropopause - 100, column.tropopause, z);
		// Momentum and the cloud's own heat give even a weak bubble some depth.
		top = Math.max(top, base + 150 + 120 * excess);
	}
}
