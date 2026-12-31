package dev.candela.menu;

import dev.candela.preset.PresetLoader;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/** A category's header: a click folds or unfolds it. */
final class CategoryButton extends PresetButton {
	/** Numbered from one, as presets have it. */
	final int category;
	private final boolean open;

	CategoryButton(int category, boolean open, Runnable press) {
		super(name(category), press);
		this.category = category;
		this.open = open;
	}

	static Component name(int category) {
		return Component.translatable("candela.preset.category." + PresetLoader.CATEGORIES.get(category - 1));
	}

	@Override
	void row(GuiGraphicsExtractor graphics) {
		draw(graphics, icon("category/" + PresetLoader.CATEGORIES.get(category - 1)), getX() + 3, getY() + 2, 16, -1);
		graphics.text(font(), getMessage(), getX() + 24, getY() + 6, 0xFFFFFFFF);
		graphics.text(font(), open ? "v" : ">", getRight() - 12, getY() + 6, 0xFFFFFFFF);
	}

	@Override
	Component state() {
		return Component.translatable(open ? "candela.preset.expanded" : "candela.preset.folded");
	}
}
