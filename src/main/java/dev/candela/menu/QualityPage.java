package dev.candela.menu;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

/** The list of effects, or the rows of the one picked from it. */
final class QualityPage {
	static void add(Menu menu) {
		Effect open = menu.screen.effect();
		if (open == null) {
			for (MainSteps.Control control : MainSteps.Control.values()) menu.big(MainControls.create(menu.options, control));
			List<AbstractWidget> buttons = new ArrayList<>();
			for (Effect effect : Effect.values()) {
				if (effect.available()) buttons.add(button(menu, effect.title(), effect, 150));
			}
			menu.list.addSmall(buttons);
			return;
		}
		List<Effect> all = Arrays.stream(Effect.values()).filter(Effect::available).toList();
		Effect next = all.get((all.indexOf(open) + 1) % all.size());
		menu.list.addSmall(button(menu, Component.translatable("candela.menu.effect.all"), null, 150),
			button(menu, Component.translatable("candela.menu.effect.next"), next, 150));
		menu.list.addHeader(open.title().copy().withStyle(net.minecraft.ChatFormatting.BOLD));
		open.add(menu);
	}

	private static Button button(Menu menu, Component label, Effect to, int width) {
		return Button.builder(label, pressed -> menu.screen.show(to)).width(width).build();
	}
}
