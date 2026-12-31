package dev.candela.weather.model;

import java.util.function.DoubleBinaryOperator;

/**
 * What the land round a place does to its column after the air itself is worked out: breeze fronts, islands, stratus
 * against a range, sunned summits, cold pools, sea fog, plateaus, deserts, snow and forest. All of it is nothing on flat dry land. One
 * per builder.
 */
final class LandEffects {
	private static final double[][] CROSS = {{1, 0}, {0, 1}, {-1, 0}, {0, -1}};

	private final double[] toWater = new double[3];
	private final double[] pool = new double[2];
	private final float[] sea = new float[ClimateRows.VALUES];
	private Ground land;
	private DoubleBinaryOperator height;
	private DoubleBinaryOperator water;
	/** The same two, joined between points of a lattice. */
	private DoubleBinaryOperator softHeight;
	private DoubleBinaryOperator softWater;

	/** 0..1 how open a sky of this much {@code cover} is to the sun and the night. */
	static double clear(double cover) {
		return 1 - Curves.smooth(0.35, 0.75, cover);
	}

	/** {@code clear} is {@link #clear}, the same the slope winds were made with. */
	void apply(Column column, Terrain terrain, Ground ground, long time, long dayTime, double hour,
			double clear, double x, double z) {
		if (land != ground) {
			land = ground;
			height = ground::height;
			water = ground::water;
			softHeight = (atX, atZ) -> Soft.at(height, atX, atZ);
			softWater = (atX, atZ) -> Soft.at(water, atX, atZ);
		}
		double ticks = Math.floorMod(dayTime, 24000L);
		double windX = column.windX[Column.SURFACE], windZ = column.windZ[Column.SURFACE];
		double speed = Math.sqrt(windX * windX + windZ * windZ);
		double dirX = speed > 1.0e-6 ? windX / speed : 1, dirZ = speed > 1.0e-6 ? windZ / speed : 0;
		double dry = 1 - Math.min(1, column.rain);
		double damp = Curves.smooth(0.2, 0.5, column.moisture);
		double sun = DayCycle.sun(dayTime);

		column.fogBank = 0;
		column.heapLand = 1;
		Breeze.water(softWater, x, z, ticks, toWater);
		double length = Math.hypot(toWater[0], toWater[1]);
		double nearX = length > 1.0e-9 ? toWater[0] / length : 0, nearZ = length > 1.0e-9 ? toWater[1] / length : 0;
		double share = toWater[2];
		double here = Soft.at(water, x, z);
		breeze(column, ticks, speed, clear * dry, sun, damp, length, nearX, nearZ, share, here, x, z);
		island(column, ground, sun * dry * Curves.smooth(0.2, 1.5, speed) * (1 - Curves.smooth(9, 12, speed)), damp, share, here,
				dirX, dirZ, x, z);

		double block = Relief.blocked(height, x, z, dirX, dirZ, speed, ticks);
		column.lowCover += 0.35 * block * damp * (1 - column.lowCover);
		// Sunned slopes high above the land round them throw up the first and tallest heaps; air coming down a lee none.
		double crest = Curves.smooth(8, 60, terrain.height - terrain.across) * sun;
		column.heating += 0.45 * crest * clear;
		column.heapLand *= (1 + 1.7 * crest * (1 - Curves.smooth(0, 0.3, terrain.shadow)) * dry) * (1 - 0.85 * terrain.shadow * dry);

		coldPool(column, ticks, speed, clear * dry, x, z);
		seaFog(column, ground, time, ticks, hour, windX, windZ, speed, length, nearX, nearZ, here, x, z);
		woods(column, terrain, ground, speed, dirX, dirZ, x, z);
		heights(column, terrain, ground, dayTime, sun, speed, clear * dry, x, z);
	}

	/** A line of cloud inland where the sea air pushes under, and a hole over the water and the shore. */
	private void breeze(Column column, double ticks, double speed, double clear, double sun, double damp, double length,
			double nearX, double nearZ, double share, double here, double x, double z) {
		double strength = Math.min(1, Math.max(0, Breeze.speed(ticks, speed, clear)) / 1.75);
		// Cool water keeps the heaps off by day also under a sky too full for a breeze.
		double cool = Math.min(1, 1.5 * sun) * (1 - Curves.smooth(6, 9, speed));
		if (strength <= 0 && cool <= 0) return;
		double coast = Curves.smooth(0.1, 0.45, length);
		double inland = 100 + 400 * Curves.smooth(4000, 10000, ticks);
		double front = 0, strip = 0;
		if (coast > 0) {
			// Two samples a side, so that the front is soft and passes without a step.
			front = strength * coast * (1 - here) * along(x, z, nearX, nearZ, inland + 90)
					* (1 - along(x, z, nearX, nearZ, Math.max(30, inland - 90)));
			strip = coast * Soft.at(water, x + nearX * inland / 2, z + nearZ * inland / 2);
		}
		double lake = 0;
		if (here > 0.3) {
			// The open sea has no land to breeze onto.
			double wet = 0;
			for (double[] to : CROSS) {
				wet += water.applyAsDouble(x + to[0] * 1100, z + to[1] * 1100)
						+ water.applyAsDouble(x + to[0] * 800, z + to[1] * 800);
			}
			lake = Curves.smooth(0.3, 0.8, here) * Curves.smooth(0.05, 0.4, 1 - wet / 8)
					* Curves.smooth(0.03, 0.14, share);
		}
		double hole = Math.max(cool * lake, strength * strip) * (1 - front);
		column.lift = Math.min(1, column.lift + 0.5 * front) * (1 - 0.5 * hole);
		column.lowCover = (column.lowCover + 0.35 * front * damp * (1 - column.lowCover)) * (1 - 0.7 * hole);
		column.heapShare = Math.max(column.heapShare, 0.7 * front * damp);
		column.heapLand *= (1 + 0.8 * front) * (1 - 0.9 * hole);
	}

	/** A cap over an island in a sea wind by day, and a trail of heaps down the wind from it. */
	private void island(Column column, Ground ground, double much, double damp, double share, double here, double dirX,
			double dirZ, double x, double z) {
		much *= Curves.smooth(0.2, 0.35, share);
		if (much <= 0) return;
		double rising = much * islandness(ground, x, z) * (1 - here), cap = rising * damp;
		column.lift = Math.min(1, column.lift + 0.5 * cap);
		column.lowCover += 0.45 * cap * (1 - column.lowCover);
		column.heapShare = Math.max(column.heapShare, 0.8 * rising);
		// The warm island's heaps win over the clear strip its shores would have.
		column.heapLand += Math.max(0, 2.5 - column.heapLand) * rising;
		if (here <= 0) return;
		double trail = Math.max(islandness(ground, x - dirX * 250, z - dirZ * 250),
				Math.max(0.7 * islandness(ground, x - dirX * 500, z - dirZ * 500),
						0.4 * islandness(ground, x - dirX * 900, z - dirZ * 900)));
		trail *= much * damp * here;
		column.lowCover += 0.35 * trail * (1 - column.lowCover);
		column.heapShare = Math.max(column.heapShare, 0.6 * trail);
		column.heapLand *= 1 + 0.7 * trail;
	}

	/** Water a way off in one direction, softened along it. */
	private double along(double x, double z, double dirX, double dirZ, double far) {
		return 0.5 * (Soft.at(water, x + dirX * (far - 30), z + dirZ * (far - 30))
				+ Soft.at(water, x + dirX * (far + 30), z + dirZ * (far + 30)));
	}

	/** 0..1: land of some hundreds of blocks with water all round. */
	private static double islandness(Ground ground, double x, double z) {
		double middle = 1 - ground.water(x, z), around = 0;
		if (middle <= 0) return 0;
		for (double[] to : CROSS) {
			middle += 1 - ground.water(x + to[0] * 96, z + to[1] * 96);
			around += ground.water(x + to[0] * 384, z + to[1] * 384) + ground.water(x + to[0] * 576, z + to[1] * 576);
		}
		return Curves.smooth(0.3, 0.7, middle / 5) * Curves.smooth(0.55, 0.85, around / 8);
	}

	/** Cold air lies in bowls and valleys on clear calm nights, and at dawn is a flat white lake. */
	private void coldPool(Column column, double ticks, double speed, double clear, double x, double z) {
		Basin.at(softHeight, x, z, pool);
		double since = Math.floorMod((long) ticks - 12000, 24000L) + ticks - Math.floor(ticks);
		double night = Curves.smooth(0, 9000, since) * (1 - Curves.smooth(14000, 18000, since));
		// A valley is open at its ends: there the walls near by tell.
		double round = 0;
		for (double[] to : CROSS) round += softHeight.applyAsDouble(x + to[0] * 96, z + to[1] * 96) / 4;
		double much = Math.max(pool[0], Curves.smooth(4, 30, round - softHeight.applyAsDouble(x, z))) * night * clear * (1 - Curves.smooth(2, 6, speed));
		if (much <= 0) return;
		double drop = 6 * much;
		column.temperature[Column.SURFACE] -= drop;
		column.skySurface -= drop * pool[0];
		column.dewPoint[Column.SURFACE] = Math.min(column.dewPoint[Column.SURFACE], column.temperature[Column.SURFACE]);
		column.groundSpread = Math.max(0, column.groundSpread - drop);
		column.windX[Column.SURFACE] *= 1 - 0.7 * much;
		column.windZ[Column.SURFACE] *= 1 - 0.7 * much;
		double fog = much * Curves.smooth(0, 0.2, column.moisture);
		fog(column, fog, 14);
		column.hollow += Math.max(0, pool[0] - column.hollow) * much;
		column.surroundingY += Math.max(0, pool[1] - column.surroundingY) * much;
	}

	/** Fog and a grey deck where a cold sea meets milder air. */
	private void seaFog(Column column, Ground ground, long time, double ticks, double hour, double windX, double windZ,
			double speed, double length, double nearX, double nearZ, double here, double x, double z) {
		double coast = Curves.smooth(0.05, 0.3, length);
		if (coast <= 0) return;
		// The sea's climate, from two places out on it.
		double cold = 0;
		for (int out = 1; out <= 2; out++) {
			double offX = x + nearX * 320 * out * (1 - here), offZ = z + nearZ * 320 * out * (1 - here);
			double wet = Curves.smooth(0.2, 1, Soft.at(water, offX, offZ));
			if (wet > 0 && ground.climate(offX, offZ, sea)) {
				cold += 0.5 * wet * coast * Coast.cold(ClimateRows.temperature(sea, time, hour));
			}
		}
		if (cold <= 0) return;
		double reach = Coast.reach(ticks);
		double bank = Math.max(here, along(x, z, nearX, nearZ, reach));
		// Wind out to sea pushes the bank off.
		double light = (1 - Curves.smooth(6, 10, speed)) * (1 - Curves.smooth(0, 3, windX * nearX + windZ * nearZ));
		column.fogBank = cold * bank * light;
		fog(column, column.fogBank, 22);
		double morning = Curves.smooth(12000, 20000, ticks) + 1 - Curves.smooth(3000, 8000, ticks);
		double deck = cold * here * (0.6 + 0.4 * Math.min(1, morning));
		column.lowCover += (1 - column.lowCover) * 0.8 * deck;
		column.heapLand *= 1 - 0.8 * deck;
	}

	/** Air that has come over forest is damper than the bare ground it reaches. */
	private static void woods(Column column, Terrain terrain, Ground ground, double speed, double dirX, double dirZ, double x,
			double z) {
		double woods = 0;
		for (int reach = 256; reach <= 1024; reach *= 2) woods += ground.forest(x - dirX * reach, z - dirZ * reach) / 3;
		column.moisture = Math.min(1, column.moisture
				+ 0.08 * Math.max(0, woods - terrain.forest) * Curves.smooth(0.5, 2, speed));
	}

	/** High flat land heats and cools harder and lies open to the wind; deserts sink the pressure by day; snow drains. */
	private static void heights(Column column, Terrain terrain, Ground ground, long dayTime, double sun, double speed,
			double clear, double x, double z) {
		double plateau = Curves.smooth(100, 170, terrain.height);
		if (plateau > 0) {
			// Flat every way: a ridge's crest is level along it only.
			double uneven = 0;
			for (double[] to : CROSS) {
				uneven = Math.max(uneven, Math.abs(ground.height(x + to[0] * 160, z + to[1] * 160) - terrain.height));
			}
			plateau *= 1 - Curves.smooth(8, 30, uneven);
		}
		column.temperature[Column.SURFACE] += 2.5 * plateau * DayCycle.warmth(dayTime) * clear;
		column.windX[Column.SURFACE] *= 1 + 0.2 * plateau;
		column.windZ[Column.SURFACE] *= 1 + 0.2 * plateau;
		column.pressure = Math.max(-1, column.pressure - 0.2 * Curves.smooth(0.3, 1, terrain.arid) * (1 - terrain.water) * sun * clear);
		// Cold air runs off snow slopes all day: what the sun would draw up is taken back and more.
		double steep = Math.hypot(terrain.slopeX, terrain.slopeZ);
		if (steep <= 1.0e-6) return;
		double run = terrain.snowy * Math.min(4 * steep, 1) * Math.max(0, 2.5 * clear * (1 - Curves.smooth(1, 4.5, speed))
				+ Relief.draft(Math.floorMod(dayTime, 24000L), speed, clear)) / steep;
		column.windX[Column.SURFACE] -= run * terrain.slopeX;
		column.windZ[Column.SURFACE] -= run * terrain.slopeZ;
	}

	/** 0..1: how far a height stands over the land round it in the hours when the sun has warmed it most. */
	static double summit(Terrain terrain, double hour) {
		return Curves.smooth(8, 60, terrain.height - terrain.across) * Curves.smooth(11, 14, hour)
				* (1 - Curves.smooth(17, 20, hour));
	}

	/** Loose snow lifts from 7 blocks a second and whitens the air. */
	static void blowingSnow(Column column, Terrain terrain) {
		double speed = Math.hypot(column.windX[Column.SURFACE], column.windZ[Column.SURFACE]);
		column.haze += 0.006 * terrain.snowy * (1 - terrain.water) * Curves.smooth(7, 11, speed);
	}

	/** Adds a fog to what is there, its depth weighed in by its thickness: no leap when one overtakes another. */
	private static void fog(Column column, double amount, double depth) {
		column.fog = Math.max(column.fog, amount);
		double there = column.fogAmount + 0.3;
		column.fogHeight = (column.fogHeight * there + depth * amount) / (there + amount);
		column.fogAmount = 1 - (1 - column.fogAmount) * (1 - amount);
		column.fogWater = Math.max(column.fogWater, Water.FOG * amount);
	}
}
