package dev.candela.weather.forecast;

import java.util.List;

/**
 * The next changes of the game's weather switch, soonest first. {@code known} is false where the server does not tell,
 * and an empty known forecast means the weather is not advancing.
 */
public record Forecast(boolean known, List<Step> steps) {
	public static final Forecast UNKNOWN = new Forecast(false, List.of());

	/** From this game time on, these are the server's rain and thunder switches. */
	public record Step(long gameTime, boolean raining, boolean thundering) {
	}

	public Forecast {
		steps = List.copyOf(steps);
	}
}
