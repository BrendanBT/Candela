package dev.candela.menu;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.OptionsList;
import net.minecraft.client.gui.components.events.ContainerEventHandler;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.options.OptionsSubScreen;
import org.jspecify.annotations.Nullable;

/** The game's option list, which can be emptied for the next tab and asked what is pointed at. */
public final class TabList extends OptionsList {
	public TabList(Minecraft minecraft, int width, OptionsSubScreen screen) {
		super(minecraft, width, screen);
	}

	public void reset() {
		clearEntries();
	}

	/** The control under the mouse, or else the one the keyboard is on. */
	@Nullable AbstractWidget pointed() {
		AbstractWidget focused = null;
		for (GuiEventListener entry : ((ContainerEventHandler) this).children()) {
			if (!(entry instanceof ContainerEventHandler row)) continue;
			for (GuiEventListener child : row.children()) {
				if (!(child instanceof AbstractWidget widget)) continue;
				if (widget.isHovered()) return widget;
				if (widget.isFocused()) focused = widget;
			}
		}
		return focused;
	}
}
