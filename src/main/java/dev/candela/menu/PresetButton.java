package dev.candela.menu;

import dev.candela.Candela;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;

/** A full-width row of the presets page, drawn on the game's button. */
abstract class PresetButton extends AbstractButton {
	private final Runnable press;

	PresetButton(Component message, Runnable press) {
		super(0, 0, 310, 20, message);
		this.press = press;
	}

	/** The pictures are 16 by 16; the caller draws them at a whole multiple of that. */
	static Identifier icon(String path) {
		return Candela.id("textures/gui/preset/" + path + ".png");
	}

	static void draw(GuiGraphicsExtractor graphics, Identifier icon, int x, int y, int size, int color) {
		graphics.blit(GuiPipeline.TEXTURED, icon, x, y, 0.0F, 0.0F, size, size, 16, 16, 16, 16, color);
	}

	static Font font() {
		return Minecraft.getInstance().font;
	}

	@Override
	public void onPress(InputWithModifiers input) {
		press.run();
	}

	@Override
	protected void extractContents(GuiGraphicsExtractor graphics) {
		extractDefaultSprite(graphics);
		row(graphics);
	}

	abstract void row(GuiGraphicsExtractor graphics);

	/** What the narrator says after the name. */
	Component state() {
		return Component.empty();
	}

	@Override
	protected MutableComponent createNarrationMessage() {
		return Component.translatable("gui.narrate.button", getMessage().copy().append(" ").append(state()));
	}

	@Override
	public void updateWidgetNarration(NarrationElementOutput output) {
		defaultButtonNarrationText(output);
	}
}
