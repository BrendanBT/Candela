package dev.candela.menu;

import dev.candela.preset.Preset;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;

/** "Suggested for your card: preset", the whole row applies it. */
final class SuggestionRow extends PresetButton implements PanelContent {
	private final PresetsModel model;
	private final Preset preset;
	private final Component reason;

	SuggestionRow(PresetsModel model, Preset preset, String reasonKey, String gpu, Runnable press) {
		super(Component.translatable("candela.preset.suggested", shortName(gpu), Component.translatable(preset.nameKey())), press);
		this.model = model;
		this.preset = preset;
		this.reason = Component.translatable(reasonKey);
	}

	/** Without the maker and the marks, which say nothing here. */
	static String shortName(String gpu) {
		return gpu.replaceAll("\\((R|TM|C)\\)|\\((RADV|ANV)[^)]*\\)", "").replaceAll("^(NVIDIA|AMD|Intel|Apple) | Graphics$", "")
			.replaceAll("\\s+", " ").trim();
	}

	@Override
	void row(GuiGraphicsExtractor graphics) {
		Component apply = Component.translatable("candela.preset.apply");
		int button = font().width(apply) + 10;
		int left = getRight() - button - 3;
		graphics.fill(left, getY() + 3, getRight() - 3, getBottom() - 3, 0x80000000);
		graphics.text(font(), apply, left + 5, getY() + 6, 0xFFFFFF55);
		// A long card name takes two lines.
		List<FormattedCharSequence> lines = font().split(getMessage(), getWidth() - button - 16);
		int shown = Math.min(2, lines.size());
		for (int i = 0; i < shown; i++) {
			graphics.text(font(), lines.get(i), getX() + 6, getY() + (shown == 1 ? 6 : 1 + 9 * i), 0xFFFFFFFF);
		}
	}

	@Override
	Component state() {
		return Component.translatable("candela.preset.apply");
	}

	@Override
	public Identifier panelIcon() {
		return icon(preset.id());
	}

	@Override
	public Component panelTitle() {
		return Component.translatable(preset.nameKey());
	}

	@Override
	public List<Component> panelLines() {
		List<Component> lines = new ArrayList<>();
		lines.add(reason.copy().withStyle(ChatFormatting.AQUA));
		lines.addAll(PresetInfo.lines(model, preset));
		return lines;
	}
}
