package dev.candela.weather.rain;

import dev.candela.Settings;
import dev.candela.weather.LocalWeather;
import dev.candela.weather.WeatherMap;
import dev.candela.weather.cloud.SpanSky;
import java.util.function.DoubleBinaryOperator;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * The one place the renderer reads the weather for how hard it rains: a scale from mist (0) to thunderstorm (1).
 * A new weather model only has to feed this. Wind and gusts come from the wind model, snow and shelter are per column.
 */
public final class RainState {
	/** Tests only: a forced point on the scale, and the rain falling at a block column. */
	public static double testStrength = Double.NaN;
	public static @Nullable DoubleBinaryOperator testLocal;

	private RainState() {
	}

	/**
	 * The global rain and thunder levels, then what is overhead: rate of rain, thickness of cloud and how much of a
	 * storm cell it is, all 0 to 1. Continuous in every input.
	 */
	public static float scale(float rain, float thunder, float rate, float thickness, float cell) {
		float steady = (0.1F + 0.5F * rate) * (0.8F + 0.4F * thickness);
		// Only a storm takes the scale to its top.
		float storm = Math.max(thunder, cell * rate) * 0.4F * rate;
		return Math.clamp(rain * (steady + storm), 0, 1);
	}

	/** At the camera. Without Local Weather the game's rain is steady everywhere and its thunder a thunderstorm. */
	static float at(Vec3 eye, double ticks, float rain, float thunder) {
		if (!Double.isNaN(testStrength)) return (float) testStrength;
		float rate = 1, thickness = 0.5F, cell = 0;
		var from = LocalWeather.from();
		var to = LocalWeather.to();
		if (testLocal != null) {
			rate = (float) testLocal.applyAsDouble(eye.x, eye.z);
		} else if (Settings.localWeather && from != null && to != null) {
			rate = WeatherMap.blend(from, to, ticks, WeatherMap.PRECIPITATION, eye.x, eye.z);
			thickness = WeatherMap.blend(from, to, ticks, WeatherMap.DENSITY, eye.x, eye.z);
			// Only the tallest kind of cloud makes a storm of its own.
			cell = Math.clamp(WeatherMap.blend(from, to, ticks, WeatherMap.TYPE, eye.x, eye.z) * 4 - 3, 0, 1);
		}
		var above = SpanSky.overhead(eye.x, eye.z);
		if (above != null && testLocal == null) {
			// The span map's rain already counts the game's rain level.
			rate = above.rate() / Math.max(rain, 0.01F);
			thickness = above.thickness();
			cell = above.storm();
		}
		return scale(rain, thunder, Math.clamp(rate, 0, 1), Math.clamp(thickness, 0, 1), cell);
	}
}
