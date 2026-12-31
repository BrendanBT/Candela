package dev.candela.menu;

import com.mojang.serialization.Codec;
import dev.candela.Feature;
import dev.candela.Settings;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.network.chat.Component;

/** The Weather and Volumetrics rows at the top of the Quality tab: {@link MainSteps} as the game's kind of control. */
public final class MainControls {
	/** The player's own mix of quality options, offered only while that is what they have. */
	private static final int ADJUSTED = -1;

	static OptionInstance<Integer> create(Options options, MainSteps.Control control) {
		int step = control.step(key -> read(options, key));
		// Where the player begins. Choosing it again, after cycling round, gives their own values back.
		int current = control.adjusted(key -> read(options, key)) ? ADJUSTED : step;
		Map<String, String> own = new LinkedHashMap<>();
		for (String key : control.keys()) own.put(key, read(options, key));
		List<Integer> values = new ArrayList<>();
		for (int i = 0; i < control.steps().size(); i++) values.add(i);
		if (current == ADJUSTED) values.add(ADJUSTED);
		String name = "main_" + control.name().toLowerCase(Locale.ROOT);
		return new OptionInstance<>("candela.options." + name, Controls.tooltip(name), (caption, value) -> {
			Component label = Component.translatable("candela.menu.step." + control.steps().get(value == ADJUSTED ? step : value));
			return value == ADJUSTED ? Component.translatable("candela.menu.step.adjusted", label) : label;
		}, new OptionInstance.Enum<>(values, Codec.INT), current,
			value -> write(options, value == current ? own : control.changes(value, key -> read(options, key))));
	}

	/** An option of the table as it stands. */
	public static String read(Options options, String key) {
		if (key.equals("renderClouds")) return options.cloudStatus().get().name().toLowerCase(Locale.ROOT);
		for (Feature feature : Feature.values()) {
			if (feature.key().equals(key)) return feature.selected().name().toLowerCase(Locale.ROOT);
		}
		return Settings.values().getProperty(key);
	}

	private static void write(Options options, Map<String, String> changes) {
		Properties settings = Settings.values();
		changes.forEach((key, value) -> {
			if (key.equals("renderClouds")) options.cloudStatus().set(CloudStatus.valueOf(value.toUpperCase(Locale.ROOT)));
			else settings.setProperty(key, value);
		});
		Settings.readOwned(settings);
	}
}
