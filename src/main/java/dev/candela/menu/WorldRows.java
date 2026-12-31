package dev.candela.menu;

import com.mojang.serialization.Codec;
import dev.candela.Settings;
import dev.candela.UpscaleMethod;
import dev.candela.Upscaling;
import dev.candela.render.VendorUpscaler;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** How far and how finely the world is drawn. */
final class WorldRows {
	static void distance(Menu menu) {
		var options = menu.options;
		menu.big(options.renderDistance());
		menu.big(options.simulationDistance());
		menu.big(options.entityDistanceScaling());
		menu.big(Controls.choice("distance", List.of(0, 32, 64, 128), nearestDistance(), Codec.INT,
			value -> value == 0 ? CommonComponents.OPTION_OFF : Component.translatable("options.chunks", value), value -> Settings.distant = value));
		menu.big(Controls.choice("detail", List.of(false, true), Settings.fineDistant(), Codec.BOOL,
			value -> Component.translatable(value ? "candela.options.detail.high" : "candela.options.detail.low"), value -> Settings.fineDistant = value));
		menu.big(Controls.percent("horizon", 10, 10, Settings.horizon, value -> Settings.horizon = value));
		menu.big(options.chunkSectionFadeInTime());
	}

	static void textures(Menu menu) {
		var options = menu.options;
		menu.big(options.mipmapLevels());
		menu.big(options.textureFiltering());
		menu.big(options.maxAnisotropyBit());
		menu.big(options.biomeBlendRadius());
		menu.big(options.cutoutLeaves());
	}

	static void upscaling(Menu menu) {
		menu.big(Controls.choice("upscaling", List.of(Upscaling.values()), Settings.upscaling(), Codec.INT.xmap(i -> Upscaling.values()[i], Upscaling::ordinal),
			mode -> mode == Upscaling.OFF ? CommonComponents.OPTION_OFF : Component.translatable("candela.upscaling." + mode.name().toLowerCase(Locale.ROOT), Math.round(mode.scale * 100.0F)),
			mode -> Settings.upscaling = mode));
		List<UpscaleMethod> methods = Arrays.stream(UpscaleMethod.values()).filter(VendorUpscaler::has).toList();
		if (methods.size() > 1) {
			menu.big(Controls.choice("upscaler", methods, Settings.upscaleMethod(), Codec.INT.xmap(i -> UpscaleMethod.values()[i], UpscaleMethod::ordinal),
				method -> Component.translatable("candela.upscaler." + method.name().toLowerCase(Locale.ROOT)), method -> Settings.upscaleMethod = method));
		}
		menu.big(Controls.percent("sharpness", 20, 5, Settings.sharpness(), value -> Settings.sharpness = value));
	}

	private static int nearestDistance() {
		int chunks = Settings.distantChunks();
		return chunks == 0 ? 0 : chunks <= 32 ? 32 : chunks <= 64 ? 64 : 128;
	}
}
