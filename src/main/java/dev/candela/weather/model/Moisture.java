package dev.candela.weather.model;

/**
 * The local water in the air, 0..1: what the wind has come over, plus trees and water close by, less on high and hot
 * dry ground, more for a while after rain and less under a strong sun. The offsets average about nothing on plain land,
 * so it rains as much as before.
 */
final class Moisture {
	private Moisture() {
	}

	static double local(Terrain terrain, Front front, Drift drift, long time) {
		double dry = 1 - terrain.water;
		double value = terrain.moisture + 0.048
				+ 0.08 * (terrain.forest - 0.2)
				+ 0.08 * (terrain.water - 0.15)
				- 0.06 * Curves.smooth(80, 200, terrain.height)
				- 0.05 * Curves.smooth(1, 2, terrain.temperature) * (1 - terrain.downfall)
				- 0.06 * (drift.sun - 0.32) * dry * (1 - front.mid)
				+ 0.08 * terrain.lush
				- 0.04 * terrain.arid
				+ 0.14 * front.clearing
				+ 0.10 * (front.soaked(time) - 0.4);
		return Math.clamp(value, 0, 1);
	}
}
