package dev.candela.weather.server;

/** One answer of {@link SkyField}. The caller keeps and reuses it, so asking allocates nothing. */
public final class SkySample {
	/** 0..1. Below {@link SkyField#WET} it is drizzle: seen, but nothing is wet for play. */
	public float rain;
	/** 0..1, the game's thunder level at this place; above {@link SkyField#THUNDERING} it thunders here. */
	public float thunder;
	/** 0..1, how far inside a storm cell this place is: the heavy core, where lightning belongs. */
	public float core;

	public boolean wet() {
		return rain >= SkyField.WET;
	}

	public boolean thundering() {
		return thunder > SkyField.THUNDERING;
	}
}
