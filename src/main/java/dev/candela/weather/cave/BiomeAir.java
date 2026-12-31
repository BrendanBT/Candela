package dev.candela.weather.cave;

/** What a biome means for the air of a cave in it. {@code special}: a cave biome or tag with its own humidity. */
public record BiomeAir(String name, float humidity, float celsius, boolean special, boolean drips, boolean spores) {
	static final BiomeAir PLAIN = new BiomeAir("unknown", 0.56F, 13, false, false, false);
}
