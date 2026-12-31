package dev.candela.menu;

import dev.candela.Settings;
import dev.candela.SettingsScreen;
import dev.candela.preset.Preset;
import dev.candela.preset.PresetApplier;
import dev.candela.preset.PresetLoader;
import java.lang.ref.WeakReference;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.events.ContainerEventHandler;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.network.chat.Component;

/** What is in use, what is suggested, and every preset by category. */
final class PresetsPage {
	/** Unfolded categories, kept while the same screen is open. */
	private static final Set<Integer> OPEN = new HashSet<>();
	private static WeakReference<SettingsScreen> openFor = new WeakReference<>(null);

	static void add(Menu menu) {
		PresetsModel model = PresetsModel.read();
		Preset suggested = model.suggestion() == null ? null : model.find(model.suggestion().preset());
		if (openFor.get() != menu.screen) {
			openFor = new WeakReference<>(menu.screen);
			OPEN.clear();
			if (suggested != null) OPEN.add(suggested.category());
			else if (model.state() != null) OPEN.add(model.state().picked().category());
		}
		menu.list.addSmall(List.of(
			Controls.toggle("enabled", Settings.enabled, value -> Settings.enabled = value).createButton(menu.options, 0, 0, 150),
			// Only Candela's own settings; the game's video options are left alone.
			button("candela.options.reset", true, () -> {
				PresetApplier.automatic(model.all(), model.hardware());
				menu.screen.refill();
			})));
		menu.list.addHeader(model.using());
		Component reset = model.state() == null ? Component.translatable("candela.preset.reset")
			: Component.translatable("candela.preset.reset_to", Component.translatable(model.state().picked().nameKey()));
		menu.list.addSmall(List.of(
			button(reset, model.canReset(), () -> apply(menu, model, model.state().picked(), w -> false)),
			button("candela.preset.undo", model.canUndo(), () -> {
				PresetApplier.undo();
				menu.screen.refill();
			})));
		if (suggested != null) {
			menu.big(new SuggestionRow(model, suggested, model.suggestion().reason(), model.gpu(),
				() -> apply(menu, model, suggested, w -> w instanceof SuggestionRow)));
		}
		for (int i = 1; i <= PresetLoader.CATEGORIES.size(); i++) {
			int category = i;
			menu.big(new CategoryButton(category, OPEN.contains(category), () -> {
				if (!OPEN.remove(category)) OPEN.add(category);
				refill(menu, w -> w instanceof CategoryButton header && header.category == category);
			}));
			if (!OPEN.contains(category)) continue;
			for (Preset preset : model.all()) {
				if (preset.category() != category) continue;
				menu.big(new PresetRow(model, preset, () -> {
					if (model.runs(preset)) apply(menu, model, preset, w -> w instanceof PresetRow row && row.preset == preset);
				}));
			}
		}
	}

	private static Button button(String key, boolean active, Runnable press) {
		return button(Component.translatable(key), active, press);
	}

	private static Button button(Component text, boolean active, Runnable press) {
		Button button = Button.builder(text, pressed -> press.run()).width(150).build();
		button.active = active;
		return button;
	}

	private static void apply(Menu menu, PresetsModel model, Preset preset, Predicate<AbstractWidget> focus) {
		PresetApplier.apply(preset, model.all(), model.hardware());
		refill(menu, focus);
	}

	/** The rows are made again; the keyboard stays on the one it was on. */
	private static void refill(Menu menu, Predicate<AbstractWidget> focus) {
		boolean keyboard = Minecraft.getInstance().getLastInputType().isKeyboard();
		menu.screen.refill();
		if (!keyboard) return;
		for (GuiEventListener entry : ((ContainerEventHandler) menu.list).children()) {
			if (!(entry instanceof ContainerEventHandler row)) continue;
			for (GuiEventListener child : row.children()) {
				if (child instanceof AbstractWidget widget && focus.test(widget)) {
					menu.screen.setFocused(menu.list);
					((ContainerEventHandler) menu.list).setFocused(entry);
					row.setFocused(widget);
					return;
				}
			}
		}
	}
}
