package dev.candela.weather.model;

/** What has been ordered over the simulated weather: a command, a night slept through, a stopped weather clock. */
public interface Decree {
	Decree NONE = new Decree() {
	};

	/** The weather's time at a game time. */
	default long clock(long time) {
		return time;
	}

	/** The rain at a game time where the weather itself would have {@code computed}. */
	default double rain(long time, double computed) {
		return computed;
	}

	default double thunder(long time, double computed) {
		return computed;
	}
}
