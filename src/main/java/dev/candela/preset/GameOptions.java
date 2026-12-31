package dev.candela.preset;

import dev.candela.SettingsScreen;
import java.util.Locale;
import java.util.Properties;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.client.TextureFilteringMethod;
import net.minecraft.server.level.ParticleStatus;

/**
 * The running game's option objects. Writing one runs the game's own reaction; chunk rebuilds and sampler resets are
 * only flags there, so a whole preset costs one of each. The game's graphics preset is never applied from here: a
 * changed value turns it to Custom by itself.
 */
final class GameOptions implements GameValues {
	@Override
	public Properties read() {
		Options options = Minecraft.getInstance().options;
		Properties values = new Properties();
		DEFAULTS.keySet().forEach(key -> values.setProperty(key, option(options, key).get().toString().toLowerCase(Locale.ROOT)));
		return values;
	}

	@Override
	public void write(Properties values) {
		Minecraft minecraft = Minecraft.getInstance();
		Options options = minecraft.options;
		int mipmaps = options.mipmapLevels().get();
		int anisotropy = options.maxAnisotropyBit().get();
		TextureFilteringMethod filtering = options.textureFiltering().get();
		for (String key : DEFAULTS.keySet()) {
			String value = values.getProperty(key);
			if (value != null) set(option(options, key), value);
		}
		options.save();
		// Our settings screen loads the textures again itself, once, when the player leaves it.
		if (!(minecraft.gui.screen() instanceof SettingsScreen) && (options.mipmapLevels().get() != mipmaps
				|| options.maxAnisotropyBit().get() != anisotropy || options.textureFiltering().get() != filtering)) {
			minecraft.updateMaxMipLevel(options.mipmapLevels().get());
			minecraft.delayTextureReload();
		}
	}

	@Override
	public int maxRenderDistance() {
		return ((OptionInstance.IntRangeBase) Minecraft.getInstance().options.renderDistance().values()).maxInclusive();
	}

	private static OptionInstance<?> option(Options options, String key) {
		return switch (key) {
			case "renderDistance" -> options.renderDistance();
			case "entityDistanceScaling" -> options.entityDistanceScaling();
			case "mipmapLevels" -> options.mipmapLevels();
			case "textureFiltering" -> options.textureFiltering();
			case "maxAnisotropyBit" -> options.maxAnisotropyBit();
			case "biomeBlendRadius" -> options.biomeBlendRadius();
			case "ao" -> options.ambientOcclusion();
			case "entityShadows" -> options.entityShadows();
			case "improvedFog" -> options.improvedFog();
			case "improvedTransparency" -> options.improvedTransparency();
			case "cutoutLeaves" -> options.cutoutLeaves();
			case "particles" -> options.particles();
			case "renderClouds" -> options.cloudStatus();
			case "cloudRange" -> options.cloudRange();
			case "weatherRadius" -> options.weatherRadius();
			default -> throw new IllegalArgumentException(key);
		};
	}

	/** Text to the option's own type, which its current value shows. A value that cannot be read is left alone. */
	@SuppressWarnings("unchecked")
	private static <T> void set(OptionInstance<T> option, String value) {
		Object now = option.get();
		Object next;
		try {
			next = switch (now) {
				case Boolean flag -> Boolean.valueOf(value);
				case Integer number -> Integer.valueOf(value);
				case Double number -> Double.valueOf(value);
				case CloudStatus status -> CloudStatus.valueOf(value.toUpperCase(Locale.ROOT));
				case ParticleStatus status -> ParticleStatus.valueOf(value.toUpperCase(Locale.ROOT));
				case TextureFilteringMethod method -> TextureFilteringMethod.valueOf(value.toUpperCase(Locale.ROOT));
				default -> throw new IllegalStateException(now.getClass().getName());
			};
		} catch (IllegalArgumentException e) {
			return;
		}
		option.set((T) next);
	}
}
