package dev.candela.weather.model;

import dev.candela.weather.SkyWind;
import dev.candela.weather.Steering;
import dev.candela.weather.WindLayer;

/**
 * The one ground wind: blocks a second at 2 m over open level ground, on the weather's clock. What land, woods and walls
 * do to it comes after. Any thread may ask; the first answer is slow.
 */
public final class GroundWind {
	private final Steering steering;
	private final Large flow;

	public GroundWind(Steering steering) {
		this.steering = steering;
		flow = new Large(steering);
	}

	/** Blocks a second east and south into {@code out}. */
	public synchronized void at(long time, double x, double z, double[] out) {
		SurfaceWind.at(steering, flow, time, x, z, out);
	}

	/** The part of it known without the highs and lows. */
	public static void calm(SkyWind wind, double time, double[] out) {
		SurfaceWind.at(wind.velocityX(WindLayer.LOW, time), wind.velocityZ(WindLayer.LOW, time), 0, 0, 0, 0, 0, out);
	}

	/** Whether this was made from that same object. */
	public boolean of(SkyWind wind) {
		return steering == wind;
	}
}
