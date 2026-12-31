package dev.candela.weather.local;

/** How far a changing wind has carried the air, wrapped to a pattern's size. For the client thread only. */
public final class WindTravel {
	/** A longer gap between two frames moves nothing. */
	private static final double LONGEST = 20;

	private final double size;
	public double x, z;
	/** The ticks of the last call. */
	public double last = Double.NaN;

	public WindTravel(double size) {
		this.size = size;
	}

	/** {@code ticks} is the raw game time with the partial tick, so a slept night does not move it; blocks a second. */
	public void add(double ticks, double vx, double vz) {
		double d = ticks - last;
		last = ticks;
		if (d > 0 && d <= LONGEST) {
			x = wrap(x + vx * d / 20);
			z = wrap(z + vz * d / 20);
		}
	}

	private double wrap(double value) {
		return value - Math.floor(value / size) * size;
	}
}
