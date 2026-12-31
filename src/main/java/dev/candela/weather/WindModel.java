package dev.candela.weather;

/**
 * Wind as a pure function of seed and game time: a steady flow plus a few slow sines. Velocities are in blocks per
 * second, offsets in blocks and times in ticks. Offsets are the exact integral of the velocity, so nothing is
 * accumulated and every player gets the same answer.
 */
public final class WindModel implements SkyWind {
	private static final double TICKS_PER_SECOND = 20;
	// Whole ticks, so the phase can be wrapped exactly however old the world is.
	private static final int[] PERIODS = {50021, 23003, 9001};
	private static final int[] GUST_PERIODS = {3001, 1109};

	private final double baseX;
	private final double baseZ;
	private final double[] amplitudeX = new double[PERIODS.length];
	private final double[] amplitudeZ = new double[PERIODS.length];
	private final double[] phaseX = new double[PERIODS.length];
	private final double[] phaseZ = new double[PERIODS.length];
	private final double[] gustPhase = new double[GUST_PERIODS.length];

	/** The seed's steady speed, blocks a second. */
	public final double usual;

	public WindModel(long seed) {
		double angle = random(seed, 0) * Math.PI * 2;
		double speed = 3 + 3 * random(seed, 1);
		usual = speed;
		baseX = Math.cos(angle) * speed;
		baseZ = Math.sin(angle) * speed;
		for (int i = 0; i < PERIODS.length; i++) {
			amplitudeX[i] = speed * (0.1 + 0.15 * random(seed, 2 + i * 4));
			amplitudeZ[i] = speed * (0.1 + 0.15 * random(seed, 3 + i * 4));
			phaseX[i] = random(seed, 4 + i * 4) * Math.PI * 2;
			phaseZ[i] = random(seed, 5 + i * 4) * Math.PI * 2;
		}
		for (int i = 0; i < GUST_PERIODS.length; i++) {
			gustPhase[i] = random(seed, 100 + i) * Math.PI * 2;
		}
	}

	public double velocityX(WindLayer layer, double ticks) {
		return (rawVelocity(baseX, amplitudeX, phaseX, ticks) * layer.cos - rawVelocity(baseZ, amplitudeZ, phaseZ, ticks) * layer.sin) * layer.scale;
	}

	public double velocityZ(WindLayer layer, double ticks) {
		return (rawVelocity(baseX, amplitudeX, phaseX, ticks) * layer.sin + rawVelocity(baseZ, amplitudeZ, phaseZ, ticks) * layer.cos) * layer.scale;
	}

	/** How far the air has travelled since tick zero. Large in old worlds: keep it in doubles until wrapped. */
	public double offsetX(WindLayer layer, double ticks) {
		return (rawOffset(baseX, amplitudeX, phaseX, ticks) * layer.cos - rawOffset(baseZ, amplitudeZ, phaseZ, ticks) * layer.sin) * layer.scale;
	}

	public double offsetZ(WindLayer layer, double ticks) {
		return (rawOffset(baseX, amplitudeX, phaseX, ticks) * layer.sin + rawOffset(baseZ, amplitudeZ, phaseZ, ticks) * layer.cos) * layer.scale;
	}

	/** 0..1. Storms only strengthen gusts: they never move anything that {@link #offsetX} carries. */
	public double gustiness(WindLayer layer, double ticks, double storm) {
		double swell = 0;
		for (int i = 0; i < GUST_PERIODS.length; i++) {
			swell += Math.sin(angle(ticks, GUST_PERIODS[i]) + gustPhase[i] + layer.ordinal());
		}
		double calm = 0.25 + 0.1 * swell;
		return Math.clamp(calm * (1 + 1.8 * Math.clamp(storm, 0, 1)), 0, 1);
	}

	private static double rawVelocity(double base, double[] amplitude, double[] phase, double ticks) {
		double velocity = base;
		for (int i = 0; i < PERIODS.length; i++) {
			velocity += amplitude[i] * Math.sin(angle(ticks, PERIODS[i]) + phase[i]);
		}
		return velocity;
	}

	private static double rawOffset(double base, double[] amplitude, double[] phase, double ticks) {
		double offset = base * ticks;
		for (int i = 0; i < PERIODS.length; i++) {
			double perTick = Math.PI * 2 / PERIODS[i];
			offset += amplitude[i] / perTick * (Math.cos(phase[i]) - Math.cos(angle(ticks, PERIODS[i]) + phase[i]));
		}
		return offset / TICKS_PER_SECOND;
	}

	private static double angle(double ticks, int period) {
		return ticks % period * (Math.PI * 2 / period);
	}

	private static double random(long seed, int index) {
		return (WeatherNoise.hash(seed, index, 0x57494E44) >>> 11) * 0x1.0p-53;
	}
}
