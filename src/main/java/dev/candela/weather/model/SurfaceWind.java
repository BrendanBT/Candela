package dev.candela.weather.model;

import dev.candela.weather.SkyWind;
import dev.candela.weather.WindLayer;

/** The simulated wind at the ground and on the open sea, before the land changes it. */
final class SurfaceWind {
	/** Of the steering wind less reaches the ground than of the wind round the highs and lows. */
	private static final double STEERED = 0.6 * 0.4;
	private static final double ROUND = 0.6;
	/** At the ground friction lets it blow twenty degrees in towards the low. */
	private static final double INWARD = 0.36;

	private SurfaceWind() {
	}

	/**
	 * From the drift of the low clouds, turned by the fronts {@code turn} radians, the wind round the highs and lows and
	 * the way into the low: x and z in blocks a second into {@code out}.
	 */
	static void at(double lowX, double lowZ, double turn, double roundX, double roundZ, double inX, double inZ,
				double[] out) {
		double cos = StrictMath.cos(turn), sin = StrictMath.sin(turn);
		double x1 = STEERED * lowX, z1 = STEERED * lowZ;
		double groundX = x1 * cos - z1 * sin + ROUND * roundX;
		double groundZ = x1 * sin + z1 * cos + ROUND * roundZ;
		double in = INWARD * Math.sqrt(groundX * groundX + groundZ * groundZ);
		out[0] = groundX + in * inX;
		out[1] = groundZ + in * inZ;
	}

	/** On the water at a tick and place, with the whole wind round the lows; {@code flow} is asked anew. */
	static void at(SkyWind wind, Large flow, long time, double x, double z, double[] out) {
		flow.at(time, x, z);
		at(wind.velocityX(WindLayer.LOW, time), wind.velocityZ(WindLayer.LOW, time), flow.turn, flow.fullX, flow.fullZ,
				flow.inwardX, flow.inwardZ, out);
	}
}
