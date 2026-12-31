package dev.candela.menu;

import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/** A row that fills the preview panel with more than its name and tooltip. */
interface PanelContent {
	Identifier panelIcon();

	Component panelTitle();

	List<Component> panelLines();
}
