package dev.candela.weather.cloud;

import dev.candela.weather.WeatherMap;
import dev.candela.weather.WindLayer;

/**
 * One deck of the sky as data.
 *
 * @param channel which {@link WeatherMap} channel says how much of the sky it covers
 * @param rise    blocks above the game's cloud height
 */
public record CloudLayer(String name, int channel, WindLayer wind, float rise, long salt) {
	public static final CloudLayer LOW = new CloudLayer("low", WeatherMap.LOW, WindLayer.LOW, 0, 0x4C4F57L);
	public static final CloudLayer MID = new CloudLayer("mid", WeatherMap.MID, WindLayer.MID, 112, 0x4D4944L);
	/** The anvils of the low deck's storms top out here too. */
	public static final CloudLayer HIGH = new CloudLayer("high", WeatherMap.HIGH, WindLayer.HIGH, 224, 0x48494748L);
}
