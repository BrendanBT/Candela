package dev.candela.weather.model;

import dev.candela.weather.SkyWind;

/** Everything the air is made from besides the moment. {@code flow} may be null: the steering wind is used then. */
public record Sources(long seed, SkyWind wind, Ground ground, Outlook outlook, LocalFlow flow, boolean deciding,
		Decree decree) {
	public Sources(long seed, SkyWind wind, Ground ground, Outlook outlook, LocalFlow flow, boolean deciding) {
		this(seed, wind, ground, outlook, flow, deciding, Decree.NONE);
	}

	/** A world where the game's rain switches rule when and where it rains. */
	public Sources(long seed, SkyWind wind, Ground ground, Outlook outlook, LocalFlow flow) {
		this(seed, wind, ground, outlook, flow, false);
	}
}
