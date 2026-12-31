package dev.candela.weather.light;

/** Follows the sun angle against game time, to say where it will be and when it has jumped. */
public final class SunClock {
	/** Radians away from the expected angle that count as a jump. */
	private static final double JUMP = 0.05;
	/** The game's own pace: one turn in a day. */
	private static final double PACE = 2 * Math.PI / 24000;

	private double time = Double.NaN, angle, rate = PACE;

	/** Once a frame. True when the sun is not where its pace would have brought it. */
	public boolean observe(double now, double seen) {
		boolean jumped = false;
		if (!Double.isNaN(time)) {
			double passed = now - time, turned = wrap(seen - angle);
			jumped = Math.abs(turned - rate * passed) > JUMP;
			// Measured over a tick or more, so a stopped daylight cycle is seen as stopped.
			if (!jumped && passed < 1) return false;
			if (!jumped) rate = turned / passed;
		}
		time = now;
		angle = seen;
		return jumped;
	}

	/** The expected angle at a time. */
	public double at(double when) {
		return angle + rate * (when - time);
	}

	private static double wrap(double turn) {
		return Math.IEEEremainder(turn, 2 * Math.PI);
	}
}
