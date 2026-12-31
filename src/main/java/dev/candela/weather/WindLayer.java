package dev.candela.weather;

/** The heights at which wind differs. Higher wind is turned and faster. */
public enum WindLayer {
	LOW(0, 1.0),
	MID(20, 1.5),
	HIGH(45, 3.0);

	final double cos;
	final double sin;
	final double scale;

	WindLayer(double turnDegrees, double scale) {
		this.cos = Math.cos(Math.toRadians(turnDegrees));
		this.sin = Math.sin(Math.toRadians(turnDegrees));
		this.scale = scale;
	}
}
