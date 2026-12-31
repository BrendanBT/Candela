package dev.candela.weather.model;

import java.util.function.DoubleBinaryOperator;

import dev.candela.weather.WeatherNoise;
import dev.candela.weather.WindLayer;

/** The wind at each level: slowed at the ground, faster and turned aloft, a jet near the tropopause. */
final class ColumnWind {
	private static final double GRADIENT_STEP = 500;
	private final double[] surface = new double[2];
	private Ground land;
	private DoubleBinaryOperator height;
	private DoubleBinaryOperator water;
	/** 0..1 open sky at the next column, for the winds the sun drives. */
	double clear = 1;

	void fill(Column column, Sources sources, Large large, Front front, Drift drift, long dayTime, double x, double z,
				double blown) {
		int low = WindLayer.LOW.ordinal(), mid = WindLayer.MID.ordinal(), high = WindLayer.HIGH.ordinal();
		double roundX, roundZ;
		if (large != null) {
			roundX = large.windX / 2;
			roundZ = large.windZ / 2;
		} else {
			roundX = Pressure.at(sources, drift, x, z + GRADIENT_STEP) - Pressure.at(sources, drift, x, z - GRADIENT_STEP);
			roundZ = Pressure.at(sources, drift, x - GRADIENT_STEP, z) - Pressure.at(sources, drift, x + GRADIENT_STEP, z);
		}
		double lowX = drift.velocityX[low] + 1.5 * roundX, lowZ = drift.velocityZ[low] + 1.5 * roundZ;
		double midX = drift.velocityX[mid] + 3 * roundX, midZ = drift.velocityZ[mid] + 3 * roundZ;
		if (large != null) {
			// The fronts turn the low wind.
			double turn = sources.deciding() ? large.turn : 0;
			double cos = StrictMath.cos(turn), sin = StrictMath.sin(turn);
			// The wind round the low already comes from where the cold air lies, so it is turned less than the drift.
			double less = StrictMath.cos(0.5 * turn), lean = StrictMath.sin(0.5 * turn);
			lowX = drift.velocityX[low] * cos - drift.velocityZ[low] * sin + 1.5 * (roundX * less - roundZ * lean);
			lowZ = drift.velocityX[low] * sin + drift.velocityZ[low] * cos + 1.5 * (roundX * lean + roundZ * less);
		}
		double highX = drift.velocityX[high], highZ = drift.velocityZ[high];
		if (sources.flow() == null) {
			if (land != sources.ground()) {
				land = sources.ground();
				height = land::height;
				water = land::water;
			}
			// The ground slows the wind; what hills add to it is all in MountainWind.
			double groundX = 0.6 * lowX, groundZ = 0.6 * lowZ;
			if (large != null) {
				SurfaceWind.at(drift.velocityX[low], drift.velocityZ[low], sources.deciding() ? large.turn : 0, large.windX,
						large.windZ, large.inwardX, large.inwardZ, surface);
				groundX = surface[0];
				groundZ = surface[1];
			}
			MountainWind.at(height, water, x, z, blown * groundX, blown * groundZ, Math.floorMod(dayTime, 24000L), clear,
					surface);
			set(column, Column.SURFACE, surface[0], surface[1]);
		} else {
			set(column, Column.SURFACE, sources.flow().x(x, z), sources.flow().z(x, z));
		}
		set(column, Column.MIXED, lowX, lowZ);
		set(column, Column.CAP, (lowX + midX) / 2, (lowZ + midZ) / 2);
		set(column, Column.FREE, midX, midZ);
		set(column, Column.UPPER, (midX + highX) / 2, (midZ + highZ) / 2);
		double band = WeatherNoise.value(sources.seed() ^ 0x4A4554L, (x - drift.offsetX[mid]) / 6000,
				(z - drift.offsetZ[mid]) / 1800);
		double jet = 0.7 + 0.8 * band + 0.5 * front.high;
		set(column, Column.JET, highX * jet, highZ * jet);
	}

	private static void set(Column column, int level, double x, double z) {
		column.windX[level] = x;
		column.windZ[level] = z;
	}
}
