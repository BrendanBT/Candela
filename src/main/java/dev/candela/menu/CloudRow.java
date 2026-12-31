package dev.candela.menu;

import com.mojang.serialization.Codec;
import dev.candela.Feature;
import dev.candela.Quality;
import dev.candela.Settings;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** The game's Clouds option and Candela's cloud quality as one row. */
public final class CloudRow {
	/** FANCY is the game's fancy clouds. It is only offered while it is what the player has. */
	enum Choice { OFF, FAST, FANCY, LOW, MEDIUM, HIGH, EXTREME }

	static OptionInstance<Choice> create(Options options) {
		Choice current = current(options);
		List<Choice> values = new ArrayList<>(List.of(Choice.values()));
		if (current != Choice.FANCY) values.remove(Choice.FANCY);
		return new OptionInstance<>("candela.options.clouds", Controls.tooltip("clouds"),
			(caption, choice) -> label(choice),
			new OptionInstance.Enum<>(values, Codec.INT.xmap(i -> Choice.values()[i], Choice::ordinal)), current, choice -> apply(options, choice));
	}

	private static Choice current(Options options) {
		CloudStatus status = options.cloudStatus().get();
		if (status == CloudStatus.OFF) return Choice.OFF;
		Quality quality = Feature.CLOUDS.selected();
		if (Settings.localWeather && quality != Quality.OFF) return Choice.values()[Choice.LOW.ordinal() + quality.ordinal() - Quality.LOW.ordinal()];
		return status == CloudStatus.FAST ? Choice.FAST : Choice.FANCY;
	}

	private static void apply(Options options, Choice choice) {
		switch (choice) {
			case OFF -> options.cloudStatus().set(CloudStatus.OFF);
			case FAST, FANCY -> {
				Feature.CLOUDS.set(Quality.OFF);
				options.cloudStatus().set(choice == Choice.FAST ? CloudStatus.FAST : CloudStatus.FANCY);
			}
			default -> {
				Feature.CLOUDS.set(Quality.values()[Quality.LOW.ordinal() + choice.ordinal() - Choice.LOW.ordinal()]);
				Settings.localWeather = true;
				options.cloudStatus().set(CloudStatus.FANCY);
			}
		}
	}

	private static Component label(Choice choice) {
		return choice == Choice.OFF ? CommonComponents.OPTION_OFF : Component.translatable("candela.menu.clouds." + choice.name().toLowerCase(Locale.ROOT));
	}
}
