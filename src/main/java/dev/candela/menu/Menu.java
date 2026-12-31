package dev.candela.menu;

import com.mojang.serialization.Codec;
import dev.candela.Feature;
import dev.candela.Quality;
import dev.candela.Settings;
import dev.candela.SettingsScreen;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.client.TextureFilteringMethod;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

/** What the pages of one tab fill: the list, and the controls whose state depends on other settings. */
public final class Menu {
	final SettingsScreen screen;
	final TabList list;
	final Options options = Minecraft.getInstance().options;
	private final Map<Feature, OptionInstance<Quality>> features = new EnumMap<>(Feature.class);
	private final Map<AbstractWidget, Component> greyed = new IdentityHashMap<>();
	private final Map<OptionInstance<?>, Tooltip> notes = new IdentityHashMap<>();
	private final List<Runnable> ticks = new ArrayList<>();
	/** Set by the weather rows; greyed unless the sky can be read. */
	OptionInstance<Boolean> physicalSky;

	public Menu(SettingsScreen screen, TabList list) {
		this.screen = screen;
		this.list = list;
	}

	/** Called once the rows are in, and again every tick. */
	public void refresh() {
		features.forEach((feature, option) -> {
			Feature owner = feature.overriddenBy();
			Component mode = null;
			if (owner != null) {
				boolean path = owner == Feature.PATH_TRACING || owner == Feature.PT_LIGHTS;
				mode = Component.translatable(path ? "candela.options.off_pt" : "candela.options.off_rt");
			}
			grey(option, Component.translatable("candela.options." + feature.key()), mode,
				owner == null ? null : Component.translatable("candela.options.overridden", Component.translatable("candela.options." + owner.key())),
				Component.translatable("candela.options." + feature.key() + ".tooltip"));
		});
		// The game's rain is not drawn while ours is, so its radius does nothing then.
		boolean rain = Settings.enabled && Settings.precipitation && Feature.RAIN.on();
		grey(options.weatherRadius(), Component.translatable("options.weatherRadius"),
			rain ? Component.translatable("candela.menu.candela_rain") : null,
			Component.translatable("candela.menu.candela_rain.tooltip"), null);
		// Our High and Extreme skies reach as far as they need; only the game's clouds and our lower levels use this.
		boolean sky = Settings.enabled && Settings.localWeather && Feature.CLOUDS.on() && Feature.CLOUDS.get().compareTo(Quality.HIGH) >= 0;
		grey(options.cloudRange(), Component.translatable("options.renderCloudsDistance"),
			sky ? Component.translatable("candela.menu.candela_clouds") : null,
			Component.translatable("candela.menu.candela_clouds.tooltip"), null);
		AbstractWidget anisotropy = list.findOption(options.maxAnisotropyBit());
		if (anisotropy != null) anisotropy.active = options.textureFiltering().get() == TextureFilteringMethod.ANISOTROPIC;
		if (physicalSky != null) {
			boolean extreme = Feature.WEATHER.get() == Quality.ULTRA && Feature.CLOUDS.get() == Quality.ULTRA;
			grey(physicalSky, Component.translatable("candela.options.physical_sky"),
				extreme ? null : Component.translatable("candela.menu.physical_sky"),
				Component.translatable("candela.menu.physical_sky.tooltip"), Component.translatable("candela.options.physical_sky.tooltip"));
		}
		// F11 and the game's own listeners change these behind our back.
		sync(options.fullscreen());
		sync(options.exclusiveFullscreen());
		notes.forEach((option, note) -> {
			AbstractWidget widget = list.findOption(option);
			if (widget != null) widget.setTooltip(note);
		});
		ticks.forEach(Runnable::run);
	}

	@SuppressWarnings("unchecked")
	private void sync(OptionInstance<Boolean> option) {
		if (list.findOption(option) instanceof CycleButton<?> button && !button.getValue().equals(option.get())) {
			((CycleButton<Boolean>) button).setValue(option.get());
		}
	}

	private void grey(OptionInstance<?> option, Component name, Component value, Component reason, Component usual) {
		AbstractWidget widget = list.findOption(option);
		if (widget == null) return;
		if (value == null) {
			Component original = greyed.remove(widget);
			if (original == null) return;
			widget.active = true;
			widget.setMessage(original);
			widget.setTooltip(usual == null ? null : Tooltip.create(usual));
		} else if (!greyed.containsKey(widget) || widget.active) {
			greyed.putIfAbsent(widget, widget.getMessage());
			widget.active = false;
			widget.setMessage(Options.genericValueLabel(name, value.copy().withStyle(ChatFormatting.GOLD)));
			widget.setTooltip(Tooltip.create(reason));
		}
	}

	/** Our own tooltip on one of the game's controls. */
	void note(OptionInstance<?> option, String key) {
		notes.put(option, Tooltip.create(Component.translatable("candela.menu." + key)));
	}

	void onTick(Runnable runnable) {
		ticks.add(runnable);
	}

	void header(String name) {
		list.addHeader(Controls.header(name));
	}

	void big(OptionInstance<?> option) {
		list.addBig(option);
	}

	void big(AbstractWidget widget) {
		list.addBig(widget);
	}

	void small(OptionInstance<?>... row) {
		list.addSmall(row);
	}

	OptionInstance<Quality> quality(Feature feature) {
		var option = Controls.choice(feature.key(), feature.levels(), feature.selected(),
			Codec.INT.xmap(i -> Quality.values()[i], Quality::ordinal),
			// The top level of these costs far more than other top levels, and is named for it.
			level -> (feature == Feature.RAIN || feature == Feature.WATER) && level == Quality.ULTRA
				? Component.translatable("candela.quality.extreme") : SettingsScreen.name(level),
			value -> {
				feature.set(value);
				refresh();
			});
		features.put(feature, option);
		return option;
	}
}
