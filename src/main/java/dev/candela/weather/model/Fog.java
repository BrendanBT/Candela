package dev.candela.weather.model;

/**
 * Fog at one place, from the air the column already holds: cloud base down on the ground, calm clear damp nights,
 * warm air over cold water and steam after rain, thinned by wind and sun. All [A] numbers are for the look.
 */
final class Fog {
	/** {@link Terrain#softHollow} of level ground. */
	private static final double LEVEL = Curves.smooth(-4, 22, 0);

	private Fog() {
	}

	/** {@code damped} is the rank of the air's dampness, 0..1; {@code warmAir} is how many degrees the air mass is warmer than usual; {@code calm} 0..1 the large scale calm. */
	static void fill(Column column, Terrain terrain, Front front, Drift drift, long dayTime, float rain, double warmAir,
						double calm, double nightSpread,
						double damped) {
		double humidity = column.relativeHumidity();
		double windX = column.windX[Column.SURFACE], windZ = column.windZ[Column.SURFACE];
		double windy = Curves.smooth(3.5, 9, Math.sqrt(windX * windX + windZ * windZ));
		double sun = drift.sun;
		// Night: from 16000, fullest about sunrise, burnt off by 4000.
		double since = Math.floorMod(dayTime - 16000, 24000L);
		double night = Curves.smooth(1000, 7500, since) * (1 - Curves.smooth(8500, 12000, since));
		double clear = (1 - front.mid) * (1 - rain);
		double damp = Curves.smooth(0.30, 0.65, column.moisture);
		// Cooled air collects in hollows and by water; open ground gets little of it.
		// Hollows have their fog from the cold pool alone: here they count as level ground.
		double pool = 1 - (1 - LEVEL) * (1 - terrain.softWater);
		double favour = (1 - Curves.smooth(-4, 5, nightSpread - 3 * pool)) * (0.3 + 0.7 * calm);
		double radiation = night * clear * (0.35 + 0.65 * calm) * damp * Curves.smooth(0, 1, favour * (0.45 + 0.55 * pool));
		double sea = Curves.smooth(0.4, 0.9, terrain.water) * Curves.smooth(0.8, 2.6, warmAir)
				* Curves.smooth(0.72, 0.95, humidity) * (1 - 0.4 * sun);
		double steam = front.clearing * (1 - terrain.water) * (0.35 + 0.65 * sun) * Curves.smooth(0.7, 0.95, humidity);
		// By the wind before the slope speeds it up: that changes within a few blocks, and fog edges must not.
		double open = Math.sqrt(windX * windX + windZ * windZ) / (0.6 + 0.5 * column.lift);
		radiation *= 1 - Curves.smooth(4.5, 11, open);
		sea *= 0.85 * (1 - windy);
		steam *= 0.7 * (1 - windy);
		// Air that has come over no water makes no fog, and hot dry land none at all.
		double arid = terrain.measured ? terrain.arid
				: Curves.smooth(1.2, 1.7, terrain.temperature) * (1 - Curves.smooth(0.05, 0.3, terrain.downfall));
		double wetLand = Curves.smooth(0.1, 0.35, column.moisture) * (1 - arid);
		if (terrain.measured) {
			// Fog is as common as measured: in the dampest air of that share of the time, hollows and shores sooner.
			double often = ClimateRows.fog(terrain.climate, ClimateRows.hour(dayTime)) * (1 + pool) * (1 - rain);
			radiation = often > 0.002 ? Curves.smooth(1 - often - 0.02, 1 - often + 0.02, damped) : 0;
			sea = 0;
			wetLand = 1;
		}
		// Ground lifted above the free air's base, with the pressure low or falling, is in cloud.
		double low = Math.max(Curves.smooth(0.1, -0.6, column.pressure), front.low);
		double above = column.altitude[Column.SURFACE] - column.airBase;
		double onGround = Water.inCloud(column.temperatureAt(column.airBase), above) * low
				* Curves.smooth(0.14, 0.46, column.lift) * wetLand * Curves.smooth(0.3, 0.6, column.moisture);
		column.hillCloud = Math.min(1, onGround / Water.FOG);
		column.fogAmount = wetLand * (1 - (1 - radiation) * (1 - sea) * (1 - steam));
		column.fogWater = Math.max(Water.FOG * column.fogAmount, onGround);
		double deep = Math.clamp(column.surroundingY - column.groundY, 0, 40);
		double sum = radiation + sea + steam + 0.001;
		column.fogHeight = (radiation * (5 + 10 * radiation + deep) + sea * (16 + 24 * sea) + steam * 6 + 0.001 * 6) / sum;
		column.fogHeight = Curves.lerp(column.fogHeight, 30, column.hillCloud);
		// It goes with the ground wind, and at night drains downhill.
		double drain = 12 * (1 - sun) * (1 - windy);
		column.fogDriftX = windX - drain * terrain.slopeX;
		column.fogDriftZ = windZ - drain * terrain.slopeZ;
	}
}
