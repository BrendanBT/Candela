package dev.candela.preset;

import dev.candela.Feature;
import dev.candela.Upscaling;
import java.util.List;
import java.util.Locale;
import java.util.Properties;

/** A preset written as the config keys it owns, and what a window size does to it. Needs no game. */
public final class PresetValues {
	/** Upscaling from most to fewest rendered pixels. Off renders as many as native. */
	private static final List<Upscaling> STEPS = List.of(Upscaling.NATIVE, Upscaling.ULTRA_QUALITY, Upscaling.QUALITY,
		Upscaling.BALANCED, Upscaling.PERFORMANCE, Upscaling.ULTRA_PERFORMANCE);

	private PresetValues() {
	}

	/** For the window the preset was made for. */
	public static Properties of(Preset p) {
		return of(p, p.width(), p.height());
	}

	public static Properties of(Preset p, int windowWidth, int windowHeight) {
		Properties values = new Properties();
		for (Feature feature : Feature.values()) {
			values.setProperty(feature.key(), lower(p.features().get(feature)));
		}
		values.setProperty("upscaling", lower(upscaling(p, windowWidth, windowHeight)));
		values.setProperty("upscaler", p.builtInUpscaler() ? "built_in" : "auto");
		values.setProperty("frame_generation", lower(p.frameGeneration()));
		values.setProperty("ray_reconstruction", Boolean.toString(p.rayReconstruction()));
		values.setProperty("sharpness", p.sharpness() == null ? "auto" : p.sharpness().toString());
		values.setProperty("distant_chunks", Integer.toString(p.distant()));
		values.setProperty("distant_detail", p.fineDistant() ? "high" : "low");
		values.setProperty("bloom", Integer.toString(p.bloom()));
		values.setProperty("volumetrics", Integer.toString(p.volumetrics()));
		values.setProperty("particle_density", Integer.toString(p.particleDensity()));
		for (String particle : List.of("bubbles", "sediment", "dust", "sparks", "precipitation", "particle_light")) {
			values.setProperty(particle, Boolean.toString(p.particles()));
		}
		values.setProperty("pbr", Boolean.toString(p.pbr()));
		values.setProperty("local_weather", Boolean.toString(p.localWeather()));
		values.setProperty("wind_sway", Boolean.toString(p.windSway()));
		values.setProperty("shaft_range", Integer.toString(p.shaftRange()));
		values.setProperty("trace_shafts", Boolean.toString(p.traceShafts()));
		values.setProperty("background_generation", Boolean.toString(p.backgroundGeneration()));
		return values;
	}

	/**
	 * A window with over 1.3 or under 0.7 times the preset's pixels moves the upscaling level, by at most two steps, to where
	 * the rendered pixels come closest to the preset's. Nothing else moves.
	 */
	public static Upscaling upscaling(Preset p, int windowWidth, int windowHeight) {
		Upscaling made = p.upscaling();
		double ratio = (double) windowWidth * windowHeight / ((double) p.width() * p.height());
		if (ratio >= 0.7 && ratio <= 1.3) return made;
		int from = Math.max(0, STEPS.indexOf(made));
		int best = from;
		for (int i = Math.max(0, from - 2); i <= Math.min(STEPS.size() - 1, from + 2); i++) {
			if (distance(STEPS.get(i), made, ratio) < distance(STEPS.get(best), made, ratio)) best = i;
		}
		return best == from ? made : STEPS.get(best);
	}

	private static double distance(Upscaling level, Upscaling made, double ratio) {
		return Math.abs(Math.log(ratio * level.scale * level.scale / (made.scale * made.scale)));
	}

	private static String lower(Enum<?> value) {
		return value.name().toLowerCase(Locale.ROOT);
	}
}
