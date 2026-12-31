package dev.candela.weather.span;

import dev.candela.weather.WeatherMap;
import java.util.function.Supplier;

/** The built in weather of the low tiers, read from the two keyframes that are already kept for it. */
public record ClassicSource(Supplier<WeatherMap> from, Supplier<WeatherMap> to) implements WeatherSource {
	@Override
	public float cover(double x, double z, double time) {
		return Math.max(blend(WeatherMap.LOW, x, z, time),
				Math.max(blend(WeatherMap.MID, x, z, time), blend(WeatherMap.HIGH, x, z, time)));
	}

	@Override
	public float rain(double x, double z, double time) {
		return blend(WeatherMap.PRECIPITATION, x, z, time);
	}

	@Override
	public boolean air(double x, double y, double z, double time, AirSample out) {
		return false;
	}

	private float blend(int channel, double x, double z, double time) {
		WeatherMap a = from.get(), b = to.get();
		return a == null || b == null ? 0 : WeatherMap.blend(a, b, time, channel, x, z);
	}
}
