package dev.candela.weather.model;

/** How far a climate leans to a character, 0..1: continuous, and nothing on plains. */
final class Biomes {
	private Biomes() {
	}

	/** Deserts: high thin cloud bases. */
	static double arid(double temperature, double downfall) {
		return Curves.smooth(1, 2, temperature) * Curves.smooth(0.45, 0, downfall);
	}

	/** Jungle and swamp: deep moist cloud. */
	static double lush(double temperature, double downfall) {
		return Curves.smooth(0.6, 0.95, downfall) * Curves.smooth(0.6, 0.95, temperature);
	}

	/** Snow land: low grey stratus. */
	static double snowy(double temperature) {
		return Curves.smooth(0.35, 0, temperature);
	}
}
