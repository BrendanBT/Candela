package dev.candela.menu;

import dev.candela.preset.Preset;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/** One preset: picture, name, aim. Greyed, but still reachable, when this hardware cannot run it. */
final class PresetRow extends PresetButton implements PanelContent {
	final Preset preset;
	private final PresetsModel model;
	private final boolean current;

	PresetRow(PresetsModel model, Preset preset, Runnable press) {
		super(Component.translatable(preset.nameKey()), press);
		this.model = model;
		this.preset = preset;
		this.current = model.state() != null && model.state().picked().id().equals(preset.id());
	}

	Component aim() {
		return Component.translatable(preset.nameKey() + ".aim");
	}

	Component target() {
		String size = preset.height() >= 2160 ? "4K" : preset.height() + "p";
		return Component.literal(size + " " + preset.fps());
	}

	@Override
	void row(GuiGraphicsExtractor graphics) {
		boolean runs = model.runs(preset);
		int y = getY() + 6;
		draw(graphics, panelIcon(), getX() + 12, getY() + 2, 16, runs ? -1 : 0x60FFFFFF);
		if (current) graphics.text(font(), "*", getX() + 4, y, 0xFFFFFF55);
		graphics.text(font(), getMessage(), getX() + 32, y, !runs ? 0xFF808080 : current ? 0xFFFFFF55 : 0xFFFFFFFF);
		int grey = runs ? 0xFFD0D0D0 : 0xFF808080;
		int target = getRight() - 6 - font().width(target());
		graphics.text(font(), target(), target, y, grey);
		graphics.text(font(), aim(), target - 8 - font().width(aim()), y, grey);
	}

	/** False when the texts would run into each other. */
	boolean fits() {
		return 32 + font().width(getMessage()) + 4 <= getWidth() - 6 - font().width(target()) - 8 - font().width(aim());
	}

	@Override
	Component state() {
		Component about = Component.empty().append(aim()).append(", ").append(target());
		if (current) return Component.translatable("candela.preset.current").append(", ").append(about);
		return model.runs(preset) ? about : Component.translatable("candela.preset.unavailable").append(", ").append(model.reason(preset));
	}

	@Override
	public Identifier panelIcon() {
		return icon(preset.id());
	}

	@Override
	public Component panelTitle() {
		return getMessage();
	}

	@Override
	public List<Component> panelLines() {
		return PresetInfo.lines(model, preset);
	}
}
