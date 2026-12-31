package dev.candela.menu;

import dev.candela.Settings;
import net.minecraft.client.OptionInstance;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** Tuning, motion and the game's screen extras. */
final class AdvancedPage {
	private static OptionInstance<Boolean> element(int i) {
		return Controls.toggle("particle_" + Settings.ELEMENTS.get(i), Settings.elements[i], value -> Settings.elements[i] = value);
	}

	static void add(Menu menu) {
		var options = menu.options;
		menu.header("chunks");
		menu.big(options.prioritizeChunkUpdates());
		menu.small(Controls.toggle("background", Settings.backgroundGeneration, value -> Settings.backgroundGeneration = value),
			Controls.slider("new_world", 0, 15, Settings.newWorldSeconds / 60,
				value -> value == 0 ? CommonComponents.OPTION_OFF : Component.translatable("candela.options.minutes", value),
				value -> Settings.newWorldSeconds = value * 60));

		menu.header("light_tuning");
		menu.big(Controls.percent("bounce_color", 20, 10, Settings.bounceColor, value -> Settings.bounceColor = value));
		menu.big(Controls.percent("shaft_strength", 40, 5, Settings.shaftStrength, value -> Settings.shaftStrength = value));
		menu.big(Controls.slider("shaft_range", 0, 24, Settings.shaftRange / 4,
			value -> value == 0 ? CommonComponents.OPTION_OFF : Component.literal(value * 4 + " m"), value -> Settings.shaftRange = value * 4));
		menu.big(Controls.toggle("trace_shafts", Settings.traceShafts, value -> Settings.traceShafts = value));

		menu.header("particle_tuning");
		menu.big(Controls.percent("particle_density", 40, 5, Settings.particleDensity, value -> Settings.particleDensity = value));
		menu.small(
			Controls.toggle("sediment", Settings.sediment, value -> Settings.sediment = value),
			Controls.toggle("bubbles", Settings.bubbles, value -> Settings.bubbles = value),
			Controls.toggle("dust", Settings.dust, value -> Settings.dust = value),
			Controls.toggle("sparks", Settings.sparks, value -> Settings.sparks = value),
			Controls.toggle("precipitation", Settings.precipitation, value -> Settings.precipitation = value),
			Controls.toggle("particle_light", Settings.particleLight, value -> Settings.particleLight = value),
			element(0),
			element(1),
			element(2),
			element(3),
			element(4),
			element(5));

		menu.header("motion");
		menu.small(options.bobView(), options.screenEffectScale(), options.fovEffectScale(), options.darknessEffectScale(),
			options.damageTiltStrength(), options.hideLightningFlash(), options.glintSpeed(), options.glintStrength());
		// Their names do not fit half a row.
		menu.big(options.highContrast());
		menu.big(options.highContrastBlockOutline());

		menu.header("extras");
		menu.small(options.menuBackgroundBlurriness(), options.attackIndicator(), options.showAutosaveIndicator(), options.panoramaSpeed());
		menu.big(options.darkMojangStudiosBackground());
		// Candela removes the game's vignette and has its own; with Candela off the game's is back.
		if (!Settings.enabled) menu.big(options.vignette());
	}
}
