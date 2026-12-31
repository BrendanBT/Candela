package dev.candela.menu;

import dev.candela.Feature;
import dev.candela.Settings;

/** Water, sky, weather and what floats in the air. */
final class SkyRows {
	static void water(Menu menu) {
		menu.big(menu.quality(Feature.WATER));
		menu.big(menu.quality(Feature.UNDERWATER_PARTICLES));
		menu.big(menu.options.improvedTransparency());
	}

	static void clouds(Menu menu) {
		menu.big(CloudRow.create(menu.options));
		menu.big(menu.options.cloudRange());
	}

	static void weather(Menu menu) {
		menu.big(Controls.toggle("local_weather", Settings.localWeather, value -> Settings.localWeather = value));
		menu.big(menu.quality(Feature.WEATHER));
		menu.big(menu.quality(Feature.RAIN));
		menu.big(menu.options.weatherRadius());
		menu.physicalSky = Controls.toggle("physical_sky", Settings.physicalSky, value -> Settings.physicalSky = value);
		menu.big(menu.physicalSky);
		menu.big(Controls.toggle("wind_sway", Settings.windSway, value -> Settings.windSway = value));
	}

	static void mist(Menu menu) {
		menu.big(menu.quality(Feature.VOLUMETRIC_QUALITY));
		menu.big(menu.quality(Feature.GOD_RAYS));
		menu.big(Controls.percent("volumetrics", 15, 10, Settings.volumetrics, value -> Settings.volumetrics = value));
		menu.big(menu.options.improvedFog());
	}

	static void particles(Menu menu) {
		menu.big(menu.options.particles());
		menu.big(menu.quality(Feature.PARTICLES));
	}
}
