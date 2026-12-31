package dev.candela.menu;

import dev.candela.mixin.AbstractWidgetAccessor;
import dev.candela.mixin.TooltipAccessor;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Util;

/**
 * The room beside the list, or under it in a narrow window, that tells about the option pointed at.
 * It shows its name and tooltip for now; pictures of what it does come here.
 */
public final class PreviewPanel extends AbstractWidget {
	private final TabList list;
	private final Font font;
	private AbstractWidget shown;
	private long since;

	public PreviewPanel(TabList list, Font font) {
		super(0, 0, 0, 0, Component.translatable("candela.menu.preview"));
		this.list = list;
		this.font = font;
		this.active = false;
	}

	@Override
	protected void extractWidgetRenderState(GuiGraphicsExtractor graphics) {
		graphics.fill(getX(), getY(), getRight(), getBottom(), 0x66000000);
		graphics.enableScissor(getX(), getY(), getRight(), getBottom());
		AbstractWidget pointed = list.pointed();
		int y = getY() + 3;
		if (pointed == null) {
			write(graphics, font.split(Component.translatable("candela.menu.preview"), getWidth() - 8), y, 0xFFB0B0B0);
		} else {
			if (pointed != shown) {
				shown = pointed;
				since = Util.getMillis();
			}
			if (pointed instanceof PanelContent content) {
				rich(graphics, content);
			} else {
				y = write(graphics, font.split(pointed.getMessage(), getWidth() - 8), y, 0xFFFFFF55) + 2;
				scroll(graphics, font.split(about(pointed), getWidth() - 8), getX(), y);
			}
		}
		graphics.disableScissor();
	}

	/** A large picture: over the text where the panel is tall, beside it in the low one under the list. */
	private void rich(GuiGraphicsExtractor graphics, PanelContent content) {
		boolean low = getHeight() < 100;
		int size = low ? 32 : 48;
		PresetButton.draw(graphics, content.panelIcon(), getX() + 4, getY() + 4, size, -1);
		int left = low ? getX() + size + 4 : getX();
		int width = getRight() - left - 8;
		int y = write(graphics, font.split(content.panelTitle(), width), left, low ? getY() + 3 : getY() + size + 8, 0xFFFFFF55) + 2;
		List<FormattedCharSequence> lines = new ArrayList<>();
		content.panelLines().forEach(line -> lines.addAll(font.split(line, width)));
		scroll(graphics, lines, left, y);
	}

	/** Text longer than the room moves up through it under the name, rests, and starts again. */
	private void scroll(GuiGraphicsExtractor graphics, List<FormattedCharSequence> lines, int x, int y) {
		int over = y + lines.size() * 10 - getBottom();
		if (over <= 0) {
			write(graphics, lines, x, y, 0xFFFFFFFF);
			return;
		}
		graphics.enableScissor(x, y, getRight(), getBottom());
		long at = (Util.getMillis() - since) % (over * 100L + 4000L);
		write(graphics, lines, x, y - (int) Math.clamp((at - 2000L) / 100L, 0L, over), 0xFFFFFFFF);
		graphics.disableScissor();
	}

	private static Component about(AbstractWidget widget) {
		Tooltip tooltip = ((AbstractWidgetAccessor) widget).candela$tooltip().get();
		if (tooltip == null) return Component.empty();
		List<Component> parts = new ArrayList<>();
		TooltipAccessor text = (TooltipAccessor) tooltip;
		if (text.candela$title() != null) parts.add(text.candela$title());
		parts.addAll(text.candela$messages());
		var all = Component.empty();
		for (Component part : parts) {
			if (!all.getSiblings().isEmpty()) all.append(" ");
			all.append(part);
		}
		return all;
	}

	private int write(GuiGraphicsExtractor graphics, List<FormattedCharSequence> lines, int y, int color) {
		return write(graphics, lines, getX(), y, color);
	}

	private int write(GuiGraphicsExtractor graphics, List<FormattedCharSequence> lines, int x, int y, int color) {
		for (FormattedCharSequence line : lines) {
			graphics.text(font, line, x + 4, y, color);
			y += 10;
		}
		return y;
	}

	@Override
	protected void updateWidgetNarration(NarrationElementOutput output) {
	}
}
