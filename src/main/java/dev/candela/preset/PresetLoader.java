package dev.candela.preset;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.candela.Feature;
import dev.candela.FrameMode;
import dev.candela.Quality;
import dev.candela.Upscaling;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** Reads the presets shipped in the mod, weakest first. */
public final class PresetLoader {
	/** In menu order; the category number is the place here plus one. */
	public static final List<String> CATEGORIES = List.of("sparks", "handhelds", "built_in", "mac", "entry",
		"mainstream", "upper_mid", "high_end", "flagship");

	private PresetLoader() {
	}

	public static List<Preset> load() {
		List<Preset> presets = new ArrayList<>();
		for (int i = 0; i < CATEGORIES.size(); i++) {
			String path = "/assets/candela/presets/" + CATEGORIES.get(i) + ".json";
			try (InputStream in = PresetLoader.class.getResourceAsStream(path)) {
				if (in == null) throw new IllegalStateException("Missing " + path);
				try (Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
					JsonObject file = JsonParser.parseReader(reader).getAsJsonObject();
					for (JsonElement element : file.getAsJsonArray("presets")) {
						presets.add(parse(i + 1, element.getAsJsonObject(), file.getAsJsonObject("vanilla")));
					}
				}
			} catch (IOException e) {
				throw new UncheckedIOException(e);
			}
		}
		return List.copyOf(presets);
	}

	/** A missing or misspelled value throws, naming the preset. */
	static Preset parse(int category, JsonObject json, JsonObject categoryVanilla) {
		String id = json.has("id") ? json.get("id").getAsString() : "?";
		try {
			List<String> needs = new ArrayList<>();
			json.getAsJsonArray("needs").forEach(need -> needs.add(need.getAsString()));
			String upscaler = json.get("upscaler").getAsString();
			if (!upscaler.equals("auto") && !upscaler.equals("built_in")) throw new IllegalArgumentException("upscaler " + upscaler);
			return new Preset(id, category, List.copyOf(needs),
				json.get("width").getAsInt(), json.get("height").getAsInt(), json.get("fps").getAsInt(),
				features(json.get("features").getAsString()),
				Upscaling.valueOf(upper(json, "upscaling")), upscaler.equals("built_in"), FrameMode.valueOf(upper(json, "frame_generation")),
				json.get("distant_chunks").getAsInt(), flag(json, "fine_distant"),
				json.get("bloom").getAsInt(), json.get("volumetrics").getAsInt(), json.get("particle_density").getAsInt(),
				flag(json, "pbr"), flag(json, "local_weather"), flag(json, "wind_sway"),
				json.get("shaft_range").getAsInt(), flag(json, "trace_shafts"), vanilla(categoryVanilla, json.getAsJsonObject("vanilla")));
		} catch (RuntimeException e) {
			throw new IllegalStateException("Preset " + id + ": " + e, e);
		}
	}

	/** The category's values of the game's options, with this preset's exceptions. */
	private static Map<String, String> vanilla(JsonObject category, @Nullable JsonObject own) {
		Map<String, String> values = new LinkedHashMap<>();
		category.entrySet().forEach(e -> values.put(e.getKey(), e.getValue().getAsString()));
		if (own != null) own.entrySet().forEach(e -> values.put(e.getKey(), e.getValue().getAsString()));
		return Collections.unmodifiableMap(values);
	}

	/** One digit per Feature in declaration order, 0 off to 4 ultra; spaces only group them. */
	private static Map<Feature, Quality> features(String grouped) {
		String digits = grouped.replace(" ", "");
		Feature[] features = Feature.values();
		if (digits.length() != features.length) throw new IllegalArgumentException(digits.length() + " feature digits");
		Map<Feature, Quality> levels = new EnumMap<>(Feature.class);
		for (int i = 0; i < features.length; i++) {
			levels.put(features[i], Quality.values()[Character.digit(digits.charAt(i), 10)]);
		}
		return Collections.unmodifiableMap(levels);
	}

	private static String upper(JsonObject json, String key) {
		return json.get(key).getAsString().toUpperCase(Locale.ROOT);
	}

	private static boolean flag(JsonObject json, String key) {
		if (!json.getAsJsonPrimitive(key).isBoolean()) throw new IllegalArgumentException(key + " is not true or false");
		return json.get(key).getAsBoolean();
	}
}
