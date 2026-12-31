package dev.candela.preset;

import dev.candela.Feature;
import dev.candela.FrameMode;
import dev.candela.Quality;
import dev.candela.Upscaling;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * One ready-made set of the settings a preset owns, made for a window size and a frame rate. {@code vanilla} holds the
 * game's own video options it owns, by their options.txt names.
 */
public record Preset(String id, int category, List<String> needs, int width, int height, int fps,
		Map<Feature, Quality> features, Upscaling upscaling, boolean builtInUpscaler, FrameMode frameGeneration,
		int distant, boolean fineDistant, int bloom, int volumetrics, int particleDensity,
		boolean pbr, boolean localWeather, boolean windSway, int shaftRange, boolean traceShafts,
		Map<String, String> vanilla) {

	public static final String RAY_QUERY = "ray_query";
	public static final String PATH_TRACING_MEMORY = "path_tracing_memory";

	/** Bubbles, sediment, dust, sparks, precipitation and particle light all follow this. */
	public boolean particles() {
		return this.particleDensity > 0;
	}

	public boolean rayReconstruction() {
		return true;
	}

	/** Null is automatic. */
	public @Nullable Integer sharpness() {
		return null;
	}

	/** The weakest built-in graphics and the handhelds cannot spare it. */
	public boolean backgroundGeneration() {
		return this.category > 2;
	}

	public String nameKey() {
		return "candela.preset." + this.id;
	}
}
