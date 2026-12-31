package dev.candela.preset;

import dev.candela.Feature;
import dev.candela.FrameMode;
import dev.candela.Quality;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

/** What must hold for any set of presets. Needs no game. */
public final class PresetCheck {
	private static final List<Feature> RAYS = List.of(Feature.RT_SHADOWS, Feature.RT_AO, Feature.RT_GI,
		Feature.RT_LIGHTS, Feature.RT_REFLECTIONS, Feature.PT_LIGHTS);

	private PresetCheck() {
	}

	/** Empty means all is well. */
	public static List<String> problems(List<Preset> presets) {
		List<String> problems = new ArrayList<>();
		Set<String> ids = new HashSet<>();
		Map<Properties, String> contents = new HashMap<>();
		for (Preset p : presets) {
			if (!ids.add(p.id())) problems.add(p.id() + ": id used twice");
			// What a player would see: target size, frame rate and category do not make two presets different.
			Properties content = PresetValues.of(p);
			String twin = contents.putIfAbsent(content, p.id());
			if (twin != null) problems.add(p.id() + ": same settings as " + twin);
			check(p, problems);
		}
		return problems;
	}

	private static void check(Preset p, List<String> problems) {
		for (Feature feature : Feature.values()) {
			Quality level = p.features().get(feature);
			if (level == null || !feature.levels().contains(level)) problems.add(p.id() + ": " + feature.key() + " " + level);
		}
		boolean path = on(p, Feature.PATH_TRACING);
		boolean rays = RAYS.stream().anyMatch(feature -> on(p, feature));
		if (path && rays) problems.add(p.id() + ": path tracing with ray traced effects");
		if (on(p, Feature.PT_LIGHTS) && on(p, Feature.RT_LIGHTS)) problems.add(p.id() + ": two kinds of traced lights");
		if (on(p, Feature.PARALLAX) && !p.pbr()) problems.add(p.id() + ": parallax without pbr");
		if ((path || rays || p.traceShafts()) != p.needs().contains(Preset.RAY_QUERY)) problems.add(p.id() + ": ray_query need is wrong");
		if (path != p.needs().contains(Preset.PATH_TRACING_MEMORY)) problems.add(p.id() + ": path tracing memory need is wrong");
		if (p.frameGeneration() != FrameMode.AUTO && p.frameGeneration() != FrameMode.OFF) problems.add(p.id() + ": frame generation on");
		vanilla(p, problems);
		range(p, "width", p.width(), 640, 7680, problems);
		range(p, "height", p.height(), 480, 4320, problems);
		range(p, "fps", p.fps(), 30, 240, problems);
		range(p, "distant_chunks", p.distant(), 0, 128, problems);
		range(p, "bloom", p.bloom(), 0, 200, problems);
		range(p, "volumetrics", p.volumetrics(), 0, 150, problems);
		range(p, "particle_density", p.particleDensity(), 0, 200, problems);
		range(p, "shaft_range", p.shaftRange(), 0, 128, problems);
	}

	/** The game's options: exactly the owned ones, each a value the game accepts. */
	private static void vanilla(Preset p, List<String> problems) {
		if (!p.vanilla().keySet().equals(GameValues.DEFAULTS.keySet())) problems.add(p.id() + ": game options " + p.vanilla().keySet());
		p.vanilla().forEach((key, value) -> {
			boolean ok = switch (key) {
				case "renderDistance" -> whole(value, 2, 32);
				case "entityDistanceScaling" -> value.matches("[0-9]\\.(0|25|5|75)") && Double.parseDouble(value) >= 0.5 && Double.parseDouble(value) <= 5;
				case "mipmapLevels" -> whole(value, 0, 4);
				case "maxAnisotropyBit" -> whole(value, 1, 3);
				case "biomeBlendRadius" -> whole(value, 0, 7);
				case "cloudRange" -> whole(value, 2, 128);
				case "weatherRadius" -> whole(value, 3, 10);
				case "textureFiltering" -> List.of("none", "rgss", "anisotropic").contains(value);
				case "particles" -> List.of("all", "decreased", "minimal").contains(value);
				case "renderClouds" -> List.of("off", "fast", "fancy").contains(value);
				case "ao", "entityShadows", "cutoutLeaves", "improvedFog", "improvedTransparency" -> value.equals("true") || value.equals("false");
				default -> false;
			};
			if (!ok) problems.add(p.id() + ": " + key + " " + value);
		});
	}

	private static boolean whole(String value, int low, int high) {
		return value.matches("[0-9]{1,4}") && Integer.parseInt(value) >= low && Integer.parseInt(value) <= high;
	}

	private static boolean on(Preset p, Feature feature) {
		return p.features().get(feature) != Quality.OFF;
	}

	private static void range(Preset p, String name, int value, int low, int high, List<String> problems) {
		if (value < low || value > high) problems.add(p.id() + ": " + name + " " + value);
	}
}
