package dev.candela.weather;

/**
 * The wind that carries the weather: velocities in blocks per second, offsets their exact integral in blocks, times in
 * ticks. {@link WindModel} below High quality, {@link Steering} with the simulated weather.
 */
public interface SkyWind {
	double velocityX(WindLayer layer, double ticks);

	double velocityZ(WindLayer layer, double ticks);

	/** How far the air has travelled since tick zero. */
	double offsetX(WindLayer layer, double ticks);

	double offsetZ(WindLayer layer, double ticks);

	/** 0..1. */
	double gustiness(WindLayer layer, double ticks, double storm);

	default double speed(WindLayer layer, double ticks) {
		return Math.hypot(velocityX(layer, ticks), velocityZ(layer, ticks));
	}

	/** Where the wind blows towards, in radians from +X towards +Z. */
	default double direction(WindLayer layer, double ticks) {
		return Math.atan2(velocityZ(layer, ticks), velocityX(layer, ticks));
	}
}
