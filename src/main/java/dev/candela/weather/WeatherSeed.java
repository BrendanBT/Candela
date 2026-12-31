package dev.candela.weather;

import dev.candela.weather.forecast.ClientForecast;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.GlobalPos;

/** A number every player in a world agrees on, to drive the weather. */
public final class WeatherSeed {
	private static final long FALLBACK = 0x9E3779B97F4A7C15L;

	private WeatherSeed() {
	}

	/** The server's weather seed, or a stand-in where the server has no Candela. */
	public static long of(ClientLevel level) {
		return ClientForecast.seed(level).orElseGet(() -> fallback(level));
	}

	/**
	 * 26.4 sends clients neither the world seed nor a hash of it, so this comes from the dimension and world spawn,
	 * which the server does send. Moving the world spawn therefore changes the weather.
	 */
	private static long fallback(ClientLevel level) {
		GlobalPos spawn = level.getRespawnData().globalPos();
		long seed = WeatherNoise.mix(level.dimension().identifier().toString().hashCode());
		seed = WeatherNoise.mix(seed ^ spawn.pos().asLong());
		return seed == 0L ? FALLBACK : seed;
	}
}
