package dev.candela.menu;

import dev.candela.Settings;
import dev.candela.gpu.GpuCapabilities;
import dev.candela.preset.Preset;
import dev.candela.preset.PresetAdvisor;
import dev.candela.preset.PresetApplier;
import dev.candela.preset.PresetLoader;
import dev.candela.preset.PresetValues;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import org.jspecify.annotations.Nullable;
import net.minecraft.network.chat.Component;

/** What the presets page shows, read once each time it is filled. */
record PresetsModel(List<Preset> all, PresetApplier.Hardware hardware, PresetApplier.@Nullable State state,
		PresetAdvisor.@Nullable Suggestion suggestion) {
	private static final List<Preset> ALL = PresetLoader.load();
	/** Settings whose untouched value is neither "auto" nor "true". */
	private static final Map<String, String> UNTOUCHED = Map.of("shaft_range", "64", "particle_density", "100",
		"volumetrics", "100", "trace_shafts", "false");

	static PresetsModel read() {
		PresetApplier.Hardware hardware = PresetApplier.Hardware.current();
		return new PresetsModel(ALL, hardware, PresetApplier.state(ALL, hardware), PresetAdvisor.suggest());
	}

	@Nullable Preset find(@Nullable String id) {
		return all.stream().filter(p -> p.id().equals(id)).findFirst().orElse(null);
	}

	String gpu() {
		return GpuCapabilities.detect().name();
	}

	boolean runs(Preset preset) {
		return PresetApplier.usable(preset, all, hardware) == preset;
	}

	Component reason(Preset preset) {
		boolean rays = preset.needs().contains(Preset.RAY_QUERY) && !hardware.rayQuery();
		return Component.translatable(rays ? "candela.preset.needs_rays" : "candela.preset.needs_memory");
	}

	Component using() {
		Component name;
		if (state == null) {
			Properties now = Settings.values();
			boolean automatic = PresetValues.of(all.getFirst()).stringPropertyNames().stream()
				.allMatch(key -> now.getProperty(key, "auto").equals("auto") || now.getProperty(key).equals(UNTOUCHED.getOrDefault(key, "true")));
			name = Component.translatable(automatic ? "candela.preset.automatic" : "candela.preset.custom");
		} else {
			name = Component.translatable(state.picked().nameKey());
			if (state.custom()) name = Component.translatable("candela.preset.custom_from", name);
		}
		return Component.translatable("candela.preset.using", name);
	}

	boolean canReset() {
		return state != null && state.custom();
	}

	boolean canUndo() {
		return Files.exists(PresetApplier.snapshotFile());
	}
}
