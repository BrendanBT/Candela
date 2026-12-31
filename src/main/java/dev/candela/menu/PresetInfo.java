package dev.candela.menu;

import dev.candela.Feature;
import dev.candela.Upscaling;
import dev.candela.preset.Preset;
import dev.candela.preset.PresetApplier;
import dev.candela.preset.PresetValues;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/** What the preview panel says about a preset. */
final class PresetInfo {
	static List<Component> lines(PresetsModel model, Preset preset) {
		List<Component> lines = new ArrayList<>();
		if (!model.runs(preset)) lines.add(model.reason(preset).copy().withStyle(ChatFormatting.RED));
		lines.add(Component.translatable(preset.nameKey() + ".description"));
		lines.add(Component.translatable("candela.preset.gpus", Component.translatable(preset.nameKey() + ".gpus"))
			.withStyle(ChatFormatting.GRAY));
		lines.add(Component.translatable("candela.preset.target", preset.width() + "x" + preset.height(), preset.fps()));
		int far = PresetApplier.renderDistance(preset);
		boolean cut = far < Integer.parseInt(preset.vanilla().get("renderDistance"));
		lines.add(Component.translatable(cut ? "candela.preset.distance.most" : "candela.preset.distance", far, far * 16));
		lines.add(Component.translatable("candela.preset.estimated").withStyle(ChatFormatting.GOLD));
		lines.add(Component.translatable("candela.preset.turns_on", switchedOn(preset)));
		lines.add(screen(model, preset).copy().withStyle(ChatFormatting.GRAY));
		return lines;
	}

	private static Component switchedOn(Preset p) {
		List<String> on = new ArrayList<>();
		add(on, "path", p, Feature.PATH_TRACING);
		add(on, "rt_shadows", p, Feature.RT_SHADOWS);
		add(on, "rt_bounce", p, Feature.RT_AO, Feature.RT_GI);
		add(on, "rt_lamps", p, Feature.RT_LIGHTS, Feature.PT_LIGHTS);
		add(on, "rt_reflections", p, Feature.RT_REFLECTIONS);
		add(on, "shadows", p, Feature.SHADOWS);
		add(on, "shade", p, Feature.AO);
		add(on, "light", p, Feature.GI, Feature.TORCH_LIGHTS);
		add(on, "water", p, Feature.WATER);
		add(on, "clouds", p, Feature.CLOUDS);
		add(on, "shafts", p, Feature.GOD_RAYS, Feature.VOLUMETRIC_QUALITY);
		add(on, "weather", p, Feature.RAIN, Feature.WEATHER);
		if (p.pbr()) on.add("materials");
		if (p.bloom() > 0) on.add("bloom");
		if (p.particles()) on.add("particles");
		if (p.distant() > 0) on.add("distant");
		MutableComponent all = Component.empty();
		for (String name : on) {
			if (!all.getSiblings().isEmpty()) all.append(", ");
			all.append(Component.translatable("candela.preset.on." + name));
		}
		return all;
	}

	private static void add(List<String> on, String name, Preset preset, Feature... any) {
		for (Feature feature : any) {
			if (preset.features().get(feature).ordinal() > 0) {
				on.add(name);
				return;
			}
		}
	}

	/** Only the upscaling level follows the window size. */
	private static Component screen(PresetsModel model, Preset p) {
		String size = model.hardware().width() + "x" + model.hardware().height();
		Upscaling here = PresetValues.upscaling(p, model.hardware().width(), model.hardware().height());
		if (here == p.upscaling()) {
			return Component.translatable("candela.preset.screen.same", size, level(here));
		}
		return Component.translatable("candela.preset.screen.moved", size, level(here), level(p.upscaling()));
	}

	private static Component level(Upscaling mode) {
		if (mode == Upscaling.OFF) return CommonComponents.OPTION_OFF;
		return Component.translatable("candela.upscaling." + mode.name().toLowerCase(Locale.ROOT), Math.round(mode.scale * 100));
	}
}
