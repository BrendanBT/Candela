package dev.candela.menu;

import com.mojang.serialization.Codec;
import dev.candela.Feature;
import dev.candela.Settings;
import dev.candela.render.VendorUpscaler;
import java.util.List;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** Light, shadow, surfaces and lens. */
final class LightRows {
	static void shadows(Menu menu) {
		menu.big(menu.quality(Feature.SHADOWS));
		menu.small(menu.quality(Feature.PLANT_SHADOWS), menu.quality(Feature.BLOCK_SHADOWS), menu.quality(Feature.MOB_SHADOWS),
			menu.quality(Feature.PLAYER_SHADOWS), menu.quality(Feature.OBJECT_SHADOWS), menu.options.entityShadows());
		menu.note(menu.options.entityShadows(), "entity_shadows.tooltip");
	}

	static void shade(Menu menu) {
		menu.big(menu.quality(Feature.AO));
		menu.big(menu.options.ambientOcclusion());
	}

	static void light(Menu menu) {
		menu.big(menu.quality(Feature.GI));
		menu.big(menu.quality(Feature.TORCH_LIGHTS));
		menu.big(Controls.percent("held_strength", 30, 5, Settings.heldStrength, value -> Settings.heldStrength = value));
	}

	static void rays(Menu menu) {
		menu.big(menu.quality(Feature.PATH_TRACING));
		menu.big(menu.quality(Feature.PT_LIGHTS));
		if ((VendorUpscaler.available() & VendorUpscaler.RAY_RECONSTRUCTION) != 0) {
			menu.big(Controls.choice("ray_reconstruction", List.of(true, false), Settings.rayReconstruction, Codec.BOOL,
				on -> on ? CommonComponents.OPTION_ON : CommonComponents.OPTION_OFF, on -> Settings.rayReconstruction = on));
		}
		menu.small(menu.quality(Feature.RT_SHADOWS), menu.quality(Feature.RT_AO), menu.quality(Feature.RT_GI), menu.quality(Feature.RT_LIGHTS),
			menu.quality(Feature.RT_REFLECTIONS));
	}

	static void materials(Menu menu) {
		menu.big(Controls.toggle("pbr", Settings.pbr(), value -> Settings.pbr = value));
		menu.big(menu.quality(Feature.PARALLAX));
	}

	static void lens(Menu menu) {
		menu.big(Controls.toggle("eye_adaptation", Settings.eyeAdaptation, value -> Settings.eyeAdaptation = value));
		menu.big(Controls.slider("exposure", 1, 40, Settings.exposure / 5,
			value -> Component.literal(value * 5 + "%"), value -> Settings.exposure = value * 5));
		menu.big(Controls.percent("bloom", 20, 10, Settings.bloom(), value -> Settings.bloom = value));
		menu.big(menu.quality(Feature.BLOOM_QUALITY));
		menu.big(Controls.percent("vignette", 20, 5, Settings.vignette, value -> Settings.vignette = value));
		menu.big(Controls.percent("grain", 20, 5, Settings.grain, value -> Settings.grain = value));
		menu.big(Controls.percent("aberration", 20, 5, Settings.aberration, value -> Settings.aberration = value));
	}
}
